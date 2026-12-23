#!/usr/bin/env node
// Zero-dependency validator for shared/backup-schema/configuration-backup-v1.json
// and the full/masked/metadata samples under shared/fixtures/backup/.
// Run: node shared/backup-schema/validate.mjs
import { readdirSync, readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
const schema = JSON.parse(readFileSync(resolve(root, 'shared/backup-schema/configuration-backup-v1.json'), 'utf8'))
const transferSchema = JSON.parse(readFileSync(resolve(root, 'shared/transfer-schema/transfer-schema-v1.json'), 'utf8'))
const sampleDir = resolve(root, 'shared/fixtures/backup')
const errors = []

function readJson(path) {
  return JSON.parse(readFileSync(path, 'utf8'))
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

function resolveRef(ref) {
  if (!ref.startsWith('#/')) throw new Error(`unsupported $ref: ${ref}`)
  return ref
    .slice(2)
    .split('/')
    .reduce((current, part) => current?.[part], schema)
}

function validateNode(value, node, path, target) {
  if (!node) return
  if (node.$ref) {
    validateNode(value, resolveRef(node.$ref), path, target)
    return
  }
  if (node.anyOf) {
    const passed = node.anyOf.some((candidate) => {
      const nested = []
      validateNode(value, candidate, path, nested)
      return nested.length === 0
    })
    if (!passed) target.push(`${path}: does not match anyOf`)
    return
  }
  if (node.type) {
    const allowed = Array.isArray(node.type) ? node.type : [node.type]
    if (!allowed.some((type) => matchesType(value, type))) {
      target.push(`${path}: expected ${allowed.join('|')}, got ${JSON.stringify(value)}`)
      return
    }
  }
  if (Object.prototype.hasOwnProperty.call(node, 'const') && value !== node.const) {
    target.push(`${path}: expected const ${JSON.stringify(node.const)}`)
  }
  if (Array.isArray(node.enum) && !node.enum.includes(value)) {
    target.push(`${path}: ${JSON.stringify(value)} not in ${JSON.stringify(node.enum)}`)
  }
  if (node.format && !checkFormat(node.format, value)) {
    target.push(`${path}: invalid ${node.format}`)
  }
  if (typeof value === 'string') {
    if (node.minLength !== undefined && value.length < node.minLength) {
      target.push(`${path}: shorter than ${node.minLength}`)
    }
    if (node.pattern && !new RegExp(node.pattern).test(value)) {
      target.push(`${path}: ${JSON.stringify(value)} does not match ${node.pattern}`)
    }
  }
  if (typeof value === 'number') {
    if (node.minimum !== undefined && value < node.minimum) target.push(`${path}: < ${node.minimum}`)
    if (node.maximum !== undefined && value > node.maximum) target.push(`${path}: > ${node.maximum}`)
  }
  if (Array.isArray(value)) {
    if (node.maxItems !== undefined && value.length > node.maxItems) {
      target.push(`${path}: more than ${node.maxItems} items`)
    }
    if (node.items) {
      value.forEach((item, index) => validateNode(item, node.items, `${path}[${index}]`, target))
    }
  }
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    for (const key of node.required ?? []) {
      if (!Object.prototype.hasOwnProperty.call(value, key)) {
        target.push(`${path}: missing required ${key}`)
      }
    }
    const properties = node.properties ?? {}
    for (const [key, propertyValue] of Object.entries(value)) {
      if (Object.prototype.hasOwnProperty.call(properties, key)) {
        validateNode(propertyValue, properties[key], `${path}.${key}`, target)
      } else if (node.additionalProperties === false) {
        target.push(`${path}: unexpected property ${key}`)
      } else if (node.additionalProperties && typeof node.additionalProperties === 'object') {
        validateNode(propertyValue, node.additionalProperties, `${path}.${key}`, target)
      }
    }
  }
}

// Schema self-check against the transfer schema contract.
const credentialDef = schema.$defs.credential
const transferCredential = transferSchema.$defs.credential
if (JSON.stringify(credentialDef.properties.providerID.enum) !== JSON.stringify(transferCredential.properties.providerId.enum)) {
  errors.push('schema providerID enum drifted from transfer-schema-v1.json')
}
if (JSON.stringify(credentialDef.properties.credentialKind.enum) !== JSON.stringify(transferCredential.properties.credentialKind.enum)) {
  errors.push('schema credentialKind enum drifted from transfer-schema-v1.json')
}
const backupMetadataKeys = Object.keys(credentialDef.properties.metadata.properties).sort()
const transferMetadataKeys = Object.keys(transferCredential.properties.metadata.properties).sort()
if (JSON.stringify(backupMetadataKeys) !== JSON.stringify([...transferMetadataKeys, 'accessKeyID'].sort())) {
  errors.push(`schema metadata keys drifted: ${backupMetadataKeys.join(',')}`)
}
if (JSON.stringify(credentialDef.properties.metadata.additionalProperties) !== 'false') {
  errors.push('credential metadata must reject unknown keys')
}

// Sample validation.
const sampleNames = readdirSync(sampleDir).filter((file) => file.endsWith('.json')).sort()
for (const file of sampleNames) {
  const value = readJson(resolve(sampleDir, file))
  const label = `shared/fixtures/backup/${file}`
  validateNode(value, schema, label, errors)
  if (!Array.isArray(value.credentials) || value.credentials.length === 0) {
    errors.push(`${label}: credentials must not be empty`)
  }
}

const full = readJson(resolve(sampleDir, 'full.json'))
if (full.credentials.some((credential) => credential.secret.trim() === '')) {
  errors.push('full.json: every credential must carry a non-empty secret')
}
const masked = readJson(resolve(sampleDir, 'masked.json'))
if (masked.credentials.some((credential) => credential.secret !== '')) {
  errors.push('masked.json: every secret must be empty')
}
const metadata = readJson(resolve(sampleDir, 'metadata.json'))
const coveredMetadataKeys = new Set(metadata.credentials.flatMap((credential) => Object.keys(credential.metadata)))
for (const key of backupMetadataKeys) {
  if (!coveredMetadataKeys.has(key)) errors.push(`metadata.json: missing metadata key ${key}`)
}

if (errors.length > 0) {
  console.error('configuration-backup validation failed:')
  for (const error of errors) console.error(` - ${error}`)
  process.exit(1)
}
console.log(
  `configuration-backup ok · ${sampleNames.length} samples, ${coveredMetadataKeys.size} metadata keys, schema self-check passed`,
)
