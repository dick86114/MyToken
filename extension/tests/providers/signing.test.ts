import { describe, expect, it } from 'vitest'
import { canonicalQueryString, percentEncode, sha256Hex, signVolcengineRequest } from '../../src/providers/signing'

const ACCESS_KEY_ID = 'AKLTtestaccesskey0001'
const SECRET = 'test-secret-access-key-0001'
const REGION = 'cn-beijing'
const BODY = '{"Plan":"CodingPlan"}'
const PAYLOAD_HASH = '9562118cea674b7aa3155c6d0d765248691367e6878eb1a81db873a574c5dbcf'
const SIGNATURE = 'd566440615302edd642ecb0098c047e3612a3da29fcfa3ab93de02db11a502fe'

describe('Volcengine signing', () => {
  it('matches the fixed Go vector byte-for-byte', async () => {
    const target = new URL(
      'https://ark.cn-beijing.volcengineapi.com/?Action=GetPersonalPlan&Version=2024-01-01',
    )
    const signed = await signVolcengineRequest({
      method: 'POST',
      target,
      headers: { 'Content-Type': 'application/json', Host: target.host },
      body: BODY,
      credential: { accessKeyID: ACCESS_KEY_ID, secretAccessKey: SECRET, region: REGION },
      date: new Date('2026-12-01T08:09:10Z'),
      service: 'ark',
      requestType: 'request',
    })

    expect(await sha256Hex(BODY)).toBe(PAYLOAD_HASH)
    expect(signed.headers['X-Date']).toBe('20261201T080910Z')
    expect(signed.headers['X-Content-Sha256']).toBe(PAYLOAD_HASH)
    expect(signed.headers.Authorization).toBe(
      `HMAC-SHA256 Credential=${ACCESS_KEY_ID}/20261201/${REGION}/ark/request, ` +
        `SignedHeaders=content-type;host;x-content-sha256;x-date, Signature=${SIGNATURE}`,
    )
    expect(signed.host).toBe('ark.cn-beijing.volcengineapi.com')
  })

  it('never sends a Host header with fetch', async () => {
    const target = new URL('https://ark.cn-beijing.volcengineapi.com/?Action=GetPersonalPlan&Version=2024-01-01')
    const signed = await signVolcengineRequest({
      method: 'POST',
      target,
      headers: { 'Content-Type': 'application/json', Host: target.host },
      body: BODY,
      credential: { accessKeyID: ACCESS_KEY_ID, secretAccessKey: SECRET, region: REGION },
      date: new Date('2026-12-01T08:09:10Z'),
    })
    expect(Object.keys(signed.headers).map((key) => key.toLowerCase())).not.toContain('host')
  })

  it('canonical query is sorted and percent-encoded like Go', () => {
    const target = new URL(
      'https://ark.cn-beijing.volcengineapi.com/?Version=2024-01-01&Action=GetPersonalPlan&Name=a%20b~c',
    )
    expect(canonicalQueryString(target)).toBe(
      'Action=GetPersonalPlan&Name=a%20b~c&Version=2024-01-01',
    )
    expect(percentEncode('a b~c/中文')).toBe('a%20b~c%2F%E4%B8%AD%E6%96%87')
  })

  it('is independent of query insertion order', async () => {
    const date = new Date('2026-12-01T08:09:10Z')
    const credential = { accessKeyID: ACCESS_KEY_ID, secretAccessKey: SECRET, region: REGION }
    const first = new URL('https://ark.cn-beijing.volcengineapi.com/?Action=GetPersonalPlan&Version=2024-01-01')
    const second = new URL('https://ark.cn-beijing.volcengineapi.com/?Version=2024-01-01&Action=GetPersonalPlan')
    const sign = (target: URL) =>
      signVolcengineRequest({
        method: 'POST',
        target,
        headers: { 'Content-Type': 'application/json' },
        body: BODY,
        credential,
        date,
      })
    expect((await sign(first)).headers.Authorization).toBe((await sign(second)).headers.Authorization)
  })
})
