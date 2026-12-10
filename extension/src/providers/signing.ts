/**
 * Volcengine Ark request signer, ported byte-for-byte from
 * `docker/backend/internal/providers/signing.go`. `host` participates in the
 * canonical headers and HMAC derivation, but is NOT placed in the headers
 * object handed to `fetch()`: Host is a forbidden header name in the Fetch
 * standard and Chrome would drop it. The browser nevertheless sends the same
 * host derived from the request URL.
 */

export interface VolcengineCredential {
  accessKeyID: string
  secretAccessKey: string
  region: string
}

export interface VolcengineSignOptions {
  method: string
  target: URL
  headers: Record<string, string>
  body: string
  credential: VolcengineCredential
  date: Date
  service?: string
  requestType?: string
}

export interface VolcengineSignedRequest {
  /** Headers to send with fetch (never includes Host). */
  headers: Record<string, string>
  /** Host used inside the signature, for reference/tests. */
  host: string
  signature: string
}

function textEncoder(): TextEncoder {
  return new TextEncoder()
}

export async function sha256Hex(data: string | Uint8Array): Promise<string> {
  const bytes = typeof data === 'string' ? textEncoder().encode(data) : data
  const digest = await crypto.subtle.digest('SHA-256', bytes)
  return toHex(new Uint8Array(digest))
}

function toHex(bytes: Uint8Array): string {
  let output = ''
  for (const byte of bytes) output += byte.toString(16).padStart(2, '0')
  return output
}

async function hmacSHA256(key: Uint8Array, message: string): Promise<Uint8Array> {
  const cryptoKey = await crypto.subtle.importKey(
    'raw',
    key,
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['sign'],
  )
  const signature = await crypto.subtle.sign('HMAC', cryptoKey, textEncoder().encode(message))
  return new Uint8Array(signature)
}

/** Percent-encoding exactly like Go's `percentEncode` (unreserved + ~). */
export function percentEncode(value: string): string {
  const hexDigits = '0123456789ABCDEF'
  let output = ''
  const bytes = textEncoder().encode(value)
  for (const byte of bytes) {
    const isUnreserved =
      (byte >= 0x61 && byte <= 0x7a) || // a-z
      (byte >= 0x41 && byte <= 0x5a) || // A-Z
      (byte >= 0x30 && byte <= 0x39) || // 0-9
      byte === 0x2d || // -
      byte === 0x5f || // _
      byte === 0x2e || // .
      byte === 0x7e // ~
    if (isUnreserved) {
      output += String.fromCharCode(byte)
    } else {
      output += `%${hexDigits[byte >> 4]}${hexDigits[byte & 0x0f]}`
    }
  }
  return output
}

export function canonicalQueryString(target: URL): string {
  if (!target.search || target.search === '?') return ''
  const pairs: Array<[string, string]> = []
  for (const [name, value] of target.searchParams.entries()) {
    pairs.push([percentEncode(name), percentEncode(value)])
  }
  pairs.sort((left, right) => {
    if (left[0] === right[0]) return left[1] < right[1] ? -1 : left[1] > right[1] ? 1 : 0
    return left[0] < right[0] ? -1 : 1
  })
  return pairs.map(([name, value]) => `${name}=${value}`).join('&')
}

export async function signVolcengineRequest(
  options: VolcengineSignOptions,
): Promise<VolcengineSignedRequest> {
  const service = options.service ?? 'ark'
  const requestType = options.requestType ?? 'request'
  const timestamp = formatDate(options.date)
  const dateStamp = timestamp.slice(0, 8)
  const payloadHash = await sha256Hex(options.body)
  const host = options.target.host

  const signedHeaders: Record<string, string> = { ...options.headers }
  delete signedHeaders.Host
  delete signedHeaders.host
  signedHeaders['Host'] = host
  signedHeaders['X-Date'] = timestamp
  signedHeaders['X-Content-Sha256'] = payloadHash

  const pairs = Object.entries(signedHeaders).map(([name, value]) => ({
    name: name.toLowerCase(),
    value: value.trim(),
  }))
  pairs.sort((left, right) => {
    if (left.name === right.name) return left.value < right.value ? -1 : left.value > right.value ? 1 : 0
    return left.name < right.name ? -1 : 1
  })

  const canonicalHeaders = pairs.map((pair) => `${pair.name}:${pair.value}\n`).join('')
  const signedHeaderNames = pairs.map((pair) => pair.name).join(';')
  const path = options.target.pathname || '/'
  const canonicalRequest = [
    options.method.toUpperCase(),
    path,
    canonicalQueryString(options.target),
    canonicalHeaders,
    signedHeaderNames,
    payloadHash,
  ].join('\n')

  const scope = `${dateStamp}/${options.credential.region}/${service}/${requestType}`
  const stringToSign = [
    'HMAC-SHA256',
    timestamp,
    scope,
    await sha256Hex(canonicalRequest),
  ].join('\n')

  const encoder = textEncoder()
  const dateKey = await hmacSHA256(encoder.encode(options.credential.secretAccessKey), dateStamp)
  const regionKey = await hmacSHA256(dateKey, options.credential.region)
  const serviceKey = await hmacSHA256(regionKey, service)
  const signingKey = await hmacSHA256(serviceKey, requestType)
  const signature = toHex(await hmacSHA256(signingKey, stringToSign))

  const authorization =
    `HMAC-SHA256 Credential=${options.credential.accessKeyID}/${scope}, ` +
    `SignedHeaders=${signedHeaderNames}, Signature=${signature}`

  // Host stays out of the fetch headers; everything else is sent verbatim.
  const fetchHeaders: Record<string, string> = { ...options.headers }
  delete fetchHeaders.Host
  delete fetchHeaders.host
  fetchHeaders['X-Date'] = timestamp
  fetchHeaders['X-Content-Sha256'] = payloadHash
  fetchHeaders.Authorization = authorization

  return { headers: fetchHeaders, host, signature }
}

function formatDate(date: Date): string {
  const year = date.getUTCFullYear()
  const month = String(date.getUTCMonth() + 1).padStart(2, '0')
  const day = String(date.getUTCDate()).padStart(2, '0')
  const hours = String(date.getUTCHours()).padStart(2, '0')
  const minutes = String(date.getUTCMinutes()).padStart(2, '0')
  const seconds = String(date.getUTCSeconds()).padStart(2, '0')
  return `${year}${month}${day}T${hours}${minutes}${seconds}Z`
}
