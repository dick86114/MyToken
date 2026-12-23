#!/usr/bin/env node
// Zero-dependency validation for the shared TransferPackageV1 schema and its
// fixtures. Run from anywhere: `node shared/transfer-schema/validate.mjs`.
// Pass JSON file paths as arguments to validate extra packages.

import { readdirSync, readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..')
const schemaPath = resolve(root, 'shared/transfer-schema/transfer-schema-v1.json')
const capabilitiesPath = resolve(root, 'shared/provider-contracts/provider-capabilities.json')
const samplePackagePath = resolve(root, 'shared/transfer-schema/sample-transfer-package.json')
const credentialDir = resolve(root, 'shared/fixtures/credentials')

const errors = []

function readJson(path) {
  return JSON.parse(readFileSync(path, 'utf8'))
}

function deepEqual(left, right) {
  return JSON.stringify(left) === JSON.stringify(right)
}

function matchesType(value, type) {
  switch (type) {
    case 'object':
      return value !== null && typeof value === 'object' && !Array.isArray(value)
    case 'array':
      return Array.isArray(value)
    case 'integer':
      return Number.isInteger(value)
    case 'number':
      return typeof value === 'number' && Number.isFinite(value)
    case 'string':
      return typeof value === 'string'
    case 'boolean':
      return typeof value === 'boolean'
    case 'null':
      return value === null
    default:
      return true
  }
}

function checkFormat(format, value) {
  if (typeof value !== 'string') return true
  switch (format) {
    case 'uuid':
      return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value)
    case 'uri':
      return /^[a-z][a-z0-9+.-]*:\S+$/i.test(value)
    case 'date-time':
      return /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/.test(value)
    default:
      return true
  }
}

function resolveRef(ref, rootSchema) {
  if (!ref.startsWith('#/')) throw new Error(`unsupported $ref: ${ref}`)
  return ref
    .slice(2)
    .split('/')
    .reduce((current, part) => current?.[part], rootSchema)
}

function validateNode(value, schema, rootSchema, path, target) {
  if (!schema) return
  if (schema.$ref) {
    validateNode(value, resolveRef(schema.$ref, rootSchema), rootSchema, path, target)
    return
  }
  if (schema.type && !matchesType(value, schema.type)) {
    target.push(`${path}: expected ${schema.type}, got ${JSON.stringify(value)}`)
    return
  }
  if (Object.prototype.hasOwnProperty.call(schema, 'const') && !deepEqual(value, schema.const)) {
    target.push(`${path}: expected const ${JSON.stringify(schema.const)}`)
  }
  if (schema.enum && !schema.enum.some((entry) => deepEqual(entry, value))) {
    target.push(`${path}: ${JSON.stringify(value)} is not one of ${JSON.stringify(schema.enum)}`)
  }
  if (typeof value === 'number') {
    if (schema.minimum !== undefined && value < schema.minimum) target.push(`${path}: < minimum ${schema.minimum}`)
    if (schema.maximum !== undefined && value > schema.maximum) target.push(`${path}: > maximum ${schema.maximum}`)
  }
  if (typeof value === 'string') {
    if (schema.pattern && !new RegExp(schema.pattern).test(value)) {
      target.push(`${path}: does not match pattern ${schema.pattern}`)
    }
    if (schema.format && !checkFormat(schema.format, value)) {
      target.push(`${path}: invalid ${schema.format} format`)
    }
  }
  if (Array.isArray(value) && schema.items) {
    value.forEach((item, index) => validateNode(item, schema.items, rootSchema, `${path}[${index}]`, target))
  }
  if (value !== null && typeof value === 'object' && !Array.isArray(value)) {
    for (const key of schema.required ?? []) {
      if (!Object.prototype.hasOwnProperty.call(value, key)) {
        target.push(`${path}: missing required property ${key}`)
      }
    }
    if (schema.properties) {
      for (const [key, propertySchema] of Object.entries(schema.properties)) {
        if (Object.prototype.hasOwnProperty.call(value, key)) {
          validateNode(value[key], propertySchema, rootSchema, `${path}.${key}`, target)
        }
      }
    }
    if (schema.additionalProperties === false) {
      for (const key of Object.keys(value)) {
        if (!schema.properties || !Object.prototype.hasOwnProperty.call(schema.properties, key)) {
          target.push(`${path}: unexpected property ${key}`)
        }
      }
    }
  }
  if (schema.allOf) {
    for (const branch of schema.allOf) validateNode(value, branch, rootSchema, path, target)
  }
  if (schema.anyOf) {
    const matched = schema.anyOf.some((branch) => {
      const branchErrors = []
      validateNode(value, branch, rootSchema, path, branchErrors)
      return branchErrors.length === 0
    })
    if (!matched) target.push(`${path}: does not match any allowed shape`)
  }
  if (schema.if) {
    const ifErrors = []
    validateNode(value, schema.if, rootSchema, path, ifErrors)
    if (ifErrors.length === 0 && schema.then) {
      validateNode(value, schema.then, rootSchema, path, target)
    }
  }
}

function validateAgainst(schema, value, label) {
  const target = []
  validateNode(value, schema, schema, label, target)
  return target
}

function expectEqual(actual, expected, label) {
  if (!deepEqual(actual, expected)) {
    errors.push(`${label}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`)
  }
}

function checkSchemaInvariants(schema) {
  const capabilities = readJson(capabilitiesPath)
  const providerIds = capabilities.providers.map((provider) => provider.providerId)
  const credential = schema.$defs?.credential
  const metadata = credential?.properties?.metadata

  expectEqual(schema.required, ['schemaVersion', 'credentials', 'preferences', 'secretEnvelope', 'exportedAt'], 'root.required')
  expectEqual(credential?.properties?.providerId?.enum, providerIds, 'providerId enum')
  expectEqual(
    credential?.properties?.credentialKind?.enum,
    ['bearerAPIKey', 'apiKey', 'accessKeyPair'],
    'credentialKind enum',
  )
  expectEqual(metadata?.properties?.planType?.enum, ['agent', 'coding'], 'metadata.planType enum')
  expectEqual(
    metadata?.properties?.usageKind?.enum,
    ['periodic', 'tokenPack', 'api', 'plan'],
    'metadata.usageKind enum',
  )
  expectEqual(
    Object.keys(metadata?.properties ?? {}).sort(),
    [
      'balanceWarningThreshold',
      'baseURL',
      'planType',
      'region',
      'usageKind',
      'userID',
      'websiteURL',
      'workspaceId',
    ],
    'metadata keys',
  )
  expectEqual(metadata?.additionalProperties, false, 'metadata additionalProperties')
  expectEqual(
    schema.$defs?.preferences?.properties?.refreshIntervalMinutes?.enum,
    [1, 5, 15, 30],
    'refreshIntervalMinutes enum',
  )
  expectEqual(
    schema.$defs?.secretEnvelope?.properties?.algorithm?.enum,
    ['AES-256-GCM', 'ChaCha20-Poly1305'],
    'secretEnvelope.algorithm enum',
  )

  // base64url lexical rules must accept valid samples and reject malformed ones.
  for (const sample of ['AA', 'AAA', 'AAAA', 'abcd', 'abcd-_09']) {
    const sampleErrors = validateAgainst(schema.$defs?.base64url, sample, `base64url(${sample})`)
    if (sampleErrors.length) errors.push(`base64url should accept ${sample}: ${sampleErrors.join('; ')}`)
  }
  for (const sample of ['', 'A', 'ab+d', 'ab/c', 'ab==']) {
    const sampleErrors = validateAgainst(schema.$defs?.base64url, sample, `base64url(${sample})`)
    if (!sampleErrors.length) errors.push(`base64url should reject ${sample}`)
  }

  // secretEntry keeps the one-of / access-key pairing constraints.
  const entryId = '44444444-4444-4444-8444-444444444444'
  const entryChecks = [
    [{ credentialId: entryId, bearerToken: 'AA' }, true],
    [{ credentialId: entryId, apiKey: 'AA' }, true],
    [{ credentialId: entryId, accessKeyID: 'AA', secretAccessKey: 'AA' }, true],
    [{ credentialId: entryId, accessKeyID: 'AA' }, false],
    [{ credentialId: entryId, secretAccessKey: 'AA' }, false],
    [{ credentialId: entryId }, false],
  ]
  for (const [sample, shouldPass] of entryChecks) {
    const sampleErrors = validateAgainst(schema.$defs?.secretEntry, sample, 'secretEntry')
    if (shouldPass && sampleErrors.length) {
      errors.push(`secretEntry should accept ${JSON.stringify(sample)}: ${sampleErrors.join('; ')}`)
    }
    if (!shouldPass && !sampleErrors.length) {
      errors.push(`secretEntry should reject ${JSON.stringify(sample)}`)
    }
  }

  // Schema behaviour self-test: Volcengine agent planType is valid, personal is not.
  const packageWithPlanType = (planType) => ({
    schemaVersion: 1,
    credentials: [
      {
        schemaVersion: 1,
        credentialId: entryId,
        providerId: 'volcengine',
        credentialKind: 'accessKeyPair',
        name: 'example',
        isEnabled: true,
        sortOrder: 0,
        metadata: { region: 'cn-beijing', planType },
      },
    ],
    preferences: {
      refreshIntervalMinutes: 15,
      wifiOnly: false,
      openAppRefresh: true,
      notificationsEnabled: true,
      alertThresholds: [50, 80],
      pinnedCredentialIds: [],
    },
    secretEnvelope: {
      algorithm: 'AES-256-GCM',
      keyAgreement: 'X25519-HKDF-SHA256',
      nonce: 'AA',
      ciphertext: 'AA',
      tag: 'AA',
      ephemeralPublicKey: 'AA',
      entries: [],
    },
    exportedAt: '2023-11-14T22:13:20Z',
  })
  if (validateAgainst(schema, packageWithPlanType('agent'), 'selfTest(agent)').length) {
    errors.push('self-test: schema should accept planType=agent')
  }
  if (validateAgainst(schema, packageWithPlanType('coding'), 'selfTest(coding)').length) {
    errors.push('self-test: schema should accept planType=coding')
  }
  if (!validateAgainst(schema, packageWithPlanType('personal'), 'selfTest(personal)').length) {
    errors.push('self-test: schema must reject planType=personal')
  }
}

function checkPackageSemantics(packageValue, label) {
  const credentialIds = new Set()
  for (const [index, credential] of (packageValue.credentials ?? []).entries()) {
    const id = String(credential?.credentialId ?? '').toLowerCase()
    if (credentialIds.has(id)) errors.push(`${label}.credentials[${index}]: duplicate credentialId ${id}`)
    credentialIds.add(id)
  }
  const entryIds = new Set()
  for (const [index, entry] of (packageValue.secretEnvelope?.entries ?? []).entries()) {
    const id = String(entry?.credentialId ?? '').toLowerCase()
    if (entryIds.has(id)) errors.push(`${label}.secretEnvelope.entries[${index}]: duplicate credentialId ${id}`)
    entryIds.add(id)
    if (!credentialIds.has(id)) {
      errors.push(`${label}.secretEnvelope.entries[${index}]: credentialId ${id} is not in credentials[]`)
    }
  }
}

const schema = readJson(schemaPath)
checkSchemaInvariants(schema)

let packageCount = 0
let credentialCount = 0

const samplePackage = readJson(samplePackagePath)
errors.push(...validateAgainst(schema, samplePackage, 'shared/transfer-schema/sample-transfer-package.json'))
checkPackageSemantics(samplePackage, 'shared/transfer-schema/sample-transfer-package.json')
packageCount += 1

for (const file of readdirSync(credentialDir).sort()) {
  const label = `shared/fixtures/credentials/${file}`
  const value = readJson(resolve(credentialDir, file))
  errors.push(...validateAgainst(schema.$defs?.credential, value, label))
  credentialCount += 1
}

for (const argument of process.argv.slice(2)) {
  const filePath = resolve(process.cwd(), argument)
  const label = argument
  const value = readJson(filePath)
  errors.push(...validateAgainst(schema, value, label))
  checkPackageSemantics(value, label)
  packageCount += 1
}

if (errors.length) {
  console.error('transfer-schema validation failed:')
  for (const error of errors) console.error(` - ${error}`)
  process.exit(1)
}

console.log(
  `transfer-schema ok · ${packageCount} packages, ${credentialCount} credentials, schema self-check passed`,
)
