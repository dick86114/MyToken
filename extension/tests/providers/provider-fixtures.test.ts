import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Credential, ProviderID } from '../../src/domain/types'
import { fetchCredentialSnapshot } from '../../src/providers/registry'
import { ProviderRequestError } from '../../src/providers/http'

const fixtureDir = resolve(process.cwd(), '../docker/backend/testdata/provider-responses')
interface FixtureResponse {
  method: string
  path: string
  status: number
  matchQuery?: Record<string, string>
  expectHeaders?: Record<string, string>
  expectHeaderPrefixes?: Record<string, string>
  timeoutSeconds?: number
  body: unknown
}

interface FixtureCase {
  name: string
  credential: {
    credentialKind: Credential['credentialKind']
    secret: string
    metadata: Record<string, string>
  }
  responses: FixtureResponse[]
  expected?: {
    kind: string
    planName: string
    statusText: string
    billingMode: string
    subscriptionEndAt?: number
    allowedModels: string[]
    healthStatus: string
    metrics: Array<Record<string, unknown>>
  }
  expectedError?: {
    kind: string
    messageContains?: string
  }
}

interface Fixture {
  schemaVersion: number
  providerId: ProviderID
  cases: FixtureCase[]
}

const FIXTURES = [
  'routin',
  'deepseek',
  'glm',
  'volcengine',
  'newapi',
  'commandcode',
  'xiaomi',
  'opencode',
  'stepfun',
  'minimax',
  'opendesign',
  'grsai',
] as const

function loadFixture(dir: string, name: string): Fixture {
  return JSON.parse(readFileSync(resolve(dir, `${name}.json`), 'utf8')) as Fixture
}

function makeCredential(providerId: ProviderID, testCase: FixtureCase): Credential {
  return {
    id: '11111111-1111-4111-8111-111111111111',
    name: `fixture ${testCase.name}`,
    providerId,
    credentialKind: testCase.credential.credentialKind,
    isEnabled: true,
    sortOrder: 0,
    metadata: { ...testCase.credential.metadata },
    keySuffix: testCase.credential.secret.slice(-4),
  }
}

function installFetchMock(responses: FixtureResponse[]): void {
  const calls: string[] = []
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url)
    const method = (init?.method ?? 'GET').toUpperCase()
    calls.push(`${method} ${url.pathname}${url.search}`)
    const match = responses.find((candidate) => {
      if (candidate.method.toUpperCase() !== method) return false
      if (url.pathname !== candidate.path && !url.pathname.endsWith(candidate.path)) return false
      if (candidate.matchQuery) {
        for (const [key, value] of Object.entries(candidate.matchQuery)) {
          if (url.searchParams.get(key) !== value) return false
        }
      }
      return true
    })
    if (!match) {
      return new Response(JSON.stringify({ error: 'not found' }), { status: 404 })
    }
    const headers = new Headers({ 'content-type': 'application/json' })
    const actualHeaders = new Headers(init?.headers as HeadersInit | undefined)
    for (const [key, value] of Object.entries(match.expectHeaders ?? {})) {
      const actual = actualHeaders.get(key)
      if (actual !== value) {
        return new Response(JSON.stringify({ error: `header ${key} was ${actual}` }), { status: 500 })
      }
    }
    for (const [key, prefix] of Object.entries(match.expectHeaderPrefixes ?? {})) {
      const actual = actualHeaders.get(key) ?? ''
      if (!actual.startsWith(prefix)) {
        return new Response(JSON.stringify({ error: `header ${key} was ${actual}` }), { status: 500 })
      }
    }
    return new Response(JSON.stringify(match.body), { status: match.status, headers })
  }) as typeof fetch
}

async function expectFixtureCase(fixture: Fixture, testCase: FixtureCase): Promise<void> {
  installFetchMock(testCase.responses)
  const credential = makeCredential(fixture.providerId, testCase)
  for (const [key, value] of Object.entries(credential.metadata)) {
    if (value === '${BASE_URL}') credential.metadata[key] = 'https://newapi.example.com'
  }
  if (testCase.expectedError) {
    let error: unknown = null
    try {
      await fetchCredentialSnapshot(credential, testCase.credential.secret, {
        now: new Date('2026-12-01T08:09:10Z'),
      })
    } catch (caught) {
      error = caught
    }
    expect(error).toBeInstanceOf(Error)
    const caughtError = error as Error
    const requestError = error instanceof ProviderRequestError ? error : null
    switch (testCase.expectedError.kind) {
      case 'unauthorized':
        expect(requestError?.kind).toBe('unauthorized')
        break
      case 'rate_limited':
        expect(requestError?.kind).toBe('rate_limited')
        break
      case 'provider_unavailable':
        expect(requestError?.kind).toBe('unavailable')
        break
      case 'invalid_response':
        expect(requestError?.kind).toBe('invalid')
        break
      case 'provider_message':
        expect(error).not.toBeInstanceOf(ProviderRequestError)
        break
      default:
        throw new Error(`unknown expectedError kind: ${testCase.expectedError.kind}`)
    }
    if (testCase.expectedError.messageContains) {
      expect(caughtError.message).toContain(testCase.expectedError.messageContains)
    }
    expect(caughtError.message).not.toContain(testCase.credential.secret)
    return
  }
  const snapshot = await fetchCredentialSnapshot(credential, testCase.credential.secret, {
    now: new Date('2026-12-01T08:09:10Z'),
  })
  const expectedSnapshot = testCase.expected
  if (!expectedSnapshot) throw new Error(`fixture case ${testCase.name} has neither expected nor expectedError`)

  expect(snapshot.providerId).toBe(fixture.providerId)
  expect(snapshot.kind).toBe(expectedSnapshot.kind)
  expect(snapshot.planName).toBe(expectedSnapshot.planName)
  expect(snapshot.statusText).toBe(expectedSnapshot.statusText)
  expect(snapshot.billingMode).toBe(expectedSnapshot.billingMode)
  expect(snapshot.healthStatus).toBe(expectedSnapshot.healthStatus)
  expect(snapshot.allowedModels).toEqual(expectedSnapshot.allowedModels)
  if (expectedSnapshot.subscriptionEndAt !== undefined) {
    expect(snapshot.subscriptionEndAt).toBe(expectedSnapshot.subscriptionEndAt)
  }
  expect(snapshot.metrics.map((metric) => metric.id)).toEqual(
    expectedSnapshot.metrics.map((metric) => metric.id),
  )

  for (const [index, expected] of expectedSnapshot.metrics.entries()) {
    const actual = snapshot.metrics[index]
    expect(actual.label).toBe(expected.label)
    expect(actual.semantic).toBe(expected.semantic)
    if (expected.usedPercent !== undefined) {
      expect(actual.usedPercent).toBeCloseTo(Number(expected.usedPercent), 6)
    }
    if (expected.balanceValue !== undefined) {
      expect(actual.balanceValue).toBeCloseTo(Number(expected.balanceValue), 6)
    }
    if (expected.value !== undefined) {
      expect(actual.value).toBeCloseTo(Number(expected.value), 6)
    }
    if (expected.currency !== undefined) {
      expect(actual.currency).toBe(expected.currency)
    }
    if (expected.resetAt !== undefined) {
      expect(actual.resetAt).toBe(expected.resetAt)
    }
  }
}

beforeEach(() => {
  vi.restoreAllMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe.each(FIXTURES)('%s adapter contract', (fixtureName) => {
  const fixture = loadFixture(fixtureDir, fixtureName)

  it.each(fixture.cases.map((testCase) => [testCase.name, testCase] as const))(
    'matches the Docker fixture: %s',
    async (_name, testCase) => {
      await expectFixtureCase(fixture, testCase)
    },
  )
})
