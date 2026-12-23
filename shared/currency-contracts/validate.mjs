#!/usr/bin/env node
// Zero-dependency validator for shared/currency-contracts/currency-format-v1.json.
// Run: node shared/currency-contracts/validate.mjs
import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
const contractPath = resolve(root, 'shared/currency-contracts/currency-format-v1.json')
const contract = JSON.parse(readFileSync(contractPath, 'utf8'))

const errors = []
const fail = (message) => errors.push(message)

// --- Reference compact formatter implementing the contract -----------------
function compact(value) {
  const text = String(value).trim()
  const match = /^([+-]?)(\d+)(?:\.(\d+))?$/.exec(text)
  if (!match) return text
  const negative = match[1] === '-'
  const digits = (match[2] + (match[3] ?? '')).replace(/^0+/, '') || '0'
  const scale = (match[3] ?? '').length
  if (digits === '0') return '0'
  const big = BigInt(digits)
  const pow10 = (n) => 10n ** BigInt(n)
  const roundHalfUp = (coeff, shift) => {
    if (shift <= 0) return coeff * pow10(-shift)
    const divisor = pow10(shift)
    const quotient = coeff / divisor
    const remainder = coeff % divisor
    return remainder * 2n >= divisor ? quotient + 1n : quotient
  }
  const formatScaled = (scaled, decimals) => {
    if (decimals <= 0) return scaled.toString()
    const divisor = pow10(decimals)
    const whole = scaled / divisor
    const fraction = (scaled % divisor).toString().padStart(decimals, '0').replace(/0+$/, '')
    return fraction ? `${whole}.${fraction}` : whole.toString()
  }
  const sign = negative ? '-' : ''
  const magnitude = { digits: big, scale }
  const atLeast = (power) => big >= pow10(power + scale)
  if (!atLeast(3)) {
    const tenths = roundHalfUp(big, scale - 1)
    if (tenths >= 10000n) return `${sign}1k`
    const hundredths = roundHalfUp(big, scale - 2)
    if (hundredths === 0n) return '0'
    return `${sign}${formatScaled(hundredths, 2)}`
  }
  const units = [
    [12, 'T'],
    [9, 'B'],
    [6, 'M'],
    [3, 'k'],
  ]
  let index = units.findIndex(([power]) => atLeast(power))
  for (;;) {
    const [power, suffix] = units[index]
    const tenths = roundHalfUp(big, magnitude.scale + power - 1)
    if (tenths >= 10000n && index > 0) {
      index -= 1
      continue
    }
    return `${sign}${formatScaled(tenths, 1)}${suffix}`
  }
}

// --- Canon self-validation --------------------------------------------------
const canonSymbols = contract.symbols ?? {}
const unsymbolized = new Set(contract.knownCurrencies?.unsymbolizedCodes ?? [])
const isoPattern = new RegExp(contract.knownCurrencies?.iso4217Pattern ?? '^$')

for (const [code, symbol] of Object.entries(canonSymbols)) {
  const normalized = code.trim().toUpperCase()
  if (code !== normalized) fail(`symbols key not normalized: ${code}`)
  if (typeof symbol !== 'string' || symbol.length === 0) fail(`symbols[${code}] must be a non-empty string`)
}
for (const code of unsymbolized) {
  if (code !== code.trim().toUpperCase()) fail(`unsymbolized code not normalized: ${code}`)
  if (code in canonSymbols) fail(`unsymbolized code ${code} also appears in symbols`)
}
for (const code of contract.knownCurrencies?.documentedCodes ?? []) {
  if (code !== code.trim().toUpperCase()) fail(`documented code not normalized: ${code}`)
  if (!isoPattern.test(code)) fail(`documented code ${code} does not match iso4217Pattern`)
}

for (const vector of contract.currencyVectors ?? []) {
  const raw = vector.input
  const trimmed = raw === null || raw === undefined ? '' : String(raw).trim()
  const normalized = trimmed.toUpperCase()
  if (vector.trimmed !== trimmed) fail(`vector ${JSON.stringify(raw)} trimmed=${vector.trimmed} expected ${trimmed}`)
  if (vector.normalized !== normalized) {
    fail(`vector ${JSON.stringify(raw)} normalized=${vector.normalized} expected ${normalized}`)
  }
  const isEmpty = normalized === ''
  const expectedSymbol = isEmpty ? null : (canonSymbols[normalized] ?? null)
  const expectedKnown =
    isEmpty || expectedSymbol !== null || unsymbolized.has(normalized) || isoPattern.test(normalized)
  const expectedUnknown = !isEmpty && !expectedKnown
  if (vector.unknown !== expectedUnknown) fail(`vector ${JSON.stringify(raw)} unknown=${vector.unknown} expected ${expectedUnknown}`)
  if ((vector.symbol ?? null) !== expectedSymbol) {
    fail(`vector ${JSON.stringify(raw)} symbol=${vector.symbol} expected ${expectedSymbol}`)
  }
  const expectedKind = isEmpty
    ? 'empty-legacy'
    : expectedUnknown
      ? 'unknown-compact'
      : expectedSymbol !== null
        ? 'known-symbol'
        : 'known-code-prefix'
  if (vector.kind !== expectedKind) fail(`vector ${JSON.stringify(raw)} kind=${vector.kind} expected ${expectedKind}`)
}

for (const [input, expected] of Object.entries(contract.unknownCurrency?.examples ?? {})) {
  const actual = compact(input)
  if (actual !== expected) fail(`compact example ${input}: reference=${actual} canon=${expected}`)
}

// --- Platform table parity --------------------------------------------------
const targets = [
  ['macOS', 'RoutinUsage/WidgetShared/CurrencyFormatting.swift'],
  ['Android feature-home', 'android/feature-home/src/main/kotlin/ai/routin/mytoken/feature/home/UsageMetricGrid.kt'],
  ['Android widget', 'android/app/src/main/kotlin/ai/routin/mytoken/widget/WidgetPresentationBuilder.kt'],
  ['Extension', 'extension/src/domain/health.ts'],
  ['Docker Web', 'docker/web/src/utils/format.ts'],
  ['Docker badge', 'docker/backend/internal/api/handlers_badge.go'],
]

function block(source, name) {
  const begin = `CURRENCY_CONTRACT_${name}_BEGIN`
  const end = `CURRENCY_CONTRACT_${name}_END`
  const start = source.indexOf(begin)
  if (start < 0) return null
  const finish = source.indexOf(end, start)
  if (finish < 0) return null
  return source.slice(start + begin.length, finish)
}

function parseSymbolBlock(text, label) {
  const entries = {}
  for (const line of text.split(/\r?\n/)) {
    const trimmed = line.trim()
    if (!trimmed || trimmed.startsWith('//') || trimmed.startsWith('*')) continue
    const match = /^"([^"]+)"\s*(?::|to)\s*"([^"]+)"/.exec(trimmed)
    if (!match) continue
    entries[match[1]] = match[2]
  }
  const expectedKeys = Object.keys(canonSymbols).sort()
  const actualKeys = Object.keys(entries).sort()
  if (JSON.stringify(expectedKeys) !== JSON.stringify(actualKeys)) {
    fail(`${label} symbol table keys drifted from canon`)
  }
  for (const key of expectedKeys) {
    if (entries[key] !== canonSymbols[key]) {
      fail(`${label} symbol ${key}=${entries[key]} expected ${canonSymbols[key]}`)
    }
  }
}

function parseUnsymbolizedBlock(text) {
  const values = new Set()
  for (const line of text.split(/\r?\n/)) {
    const trimmed = line.trim()
    if (!trimmed || trimmed.startsWith('//')) continue
    const match = /^"([^"]+)"/.exec(trimmed)
    if (match) values.add(match[1])
  }
  return values
}

for (const [label, relativePath] of targets) {
  const source = readFileSync(resolve(root, relativePath), 'utf8')
  const symbolBlock = block(source, 'TABLE')
  if (symbolBlock === null) {
    fail(`${label} (${relativePath}) missing CURRENCY_CONTRACT_TABLE block`)
    continue
  }
  parseSymbolBlock(symbolBlock, label)
  const unsymbolizedBlock = block(source, 'UNSYMBOLIZED')
  if (unsymbolizedBlock === null) {
    fail(`${label} (${relativePath}) missing CURRENCY_CONTRACT_UNSYMBOLIZED block`)
    continue
  }
  const values = parseUnsymbolizedBlock(unsymbolizedBlock)
  for (const code of unsymbolized) {
    if (!values.has(code)) fail(`${label} missing unsymbolized known code ${code}`)
  }
  for (const code of values) {
    if (!unsymbolized.has(code)) fail(`${label} has unexpected unsymbolized code ${code}`)
  }
}

if (errors.length > 0) {
  console.error('currency-format contract validation failed:')
  for (const error of errors) console.error(` - ${error}`)
  process.exit(1)
}
console.log(
  `currency-format ok · ${Object.keys(canonSymbols).length} symbols, ` +
    `${(contract.currencyVectors ?? []).length} vectors, ` +
    `${Object.keys(contract.unknownCurrency?.examples ?? {}).length} compact examples, ` +
    `${targets.length} platform tables aligned`,
)
