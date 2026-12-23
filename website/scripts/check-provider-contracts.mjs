#!/usr/bin/env node
// Keeps the marketing provider matrix in sync with the shared provider
// contract used by every client. No third-party dependencies.

import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const contractPath = resolve(root, '..', 'shared', 'provider-contracts', 'provider-capabilities.json')
const mockDataPath = resolve(root, 'src', 'data', 'mockData.ts')

function fail(message) {
  console.error(`check-provider-contracts failed: ${message}`)
  process.exit(1)
}

const contract = JSON.parse(readFileSync(contractPath, 'utf8'))
if (!Array.isArray(contract.providers)) {
  fail('shared provider contract has no providers array')
}
const expected = contract.providers.map((provider) => provider.providerId)
if (expected.length === 0 || new Set(expected).size !== expected.length) {
  fail('shared provider contract provider ids are empty or duplicated')
}

const source = readFileSync(mockDataPath, 'utf8')
const start = source.indexOf('export const MATRIX_DATA')
const end = source.indexOf('export const FAQS', start)
if (start < 0 || end < 0) fail('could not locate MATRIX_DATA in mockData.ts')
const block = source.slice(start, end)
const actual = [...block.matchAll(/providerId:\s*'([^']+)'/g)].map((match) => match[1])
const codes = [...block.matchAll(/code:\s*'([^']+)'/g)].map((match) => match[1])

if (JSON.stringify(actual) !== JSON.stringify(expected)) {
  fail(
    `provider matrix ids ${JSON.stringify(actual)} do not match shared contract ${JSON.stringify(expected)}`,
  )
}
if (new Set(codes).size !== codes.length) {
  fail(`provider matrix codes are duplicated: ${JSON.stringify(codes)}`)
}
for (const field of ['provider', 'credential', 'credentialFormat', 'officialDocUrl', 'sampleEndpoint']) {
  const count = [...block.matchAll(new RegExp(`\\b${field}:\\s*`, 'g'))].length
  if (count !== expected.length) {
    fail(`provider matrix has ${count} ${field} entries, expected ${expected.length}`)
  }
}

console.log(`website provider matrix matches shared contract (${expected.length} providers)`)
