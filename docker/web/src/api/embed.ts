import {
  isDensity,
  isThemeId,
  type CardDensity,
  type ThemeId,
} from '../theme/palettes'
import type { AccountSummary, EmbedMode, EmbedOptions, SummaryResponse, UsageMetric } from './types'

const MODES: EmbedMode[] = ['light', 'dark', 'auto']

export const DEFAULT_EMBED_OPTIONS: EmbedOptions = {
  theme: 'default',
  mode: 'auto',
  density: 'full',
  cols: 2,
  transparent: false,
  hideBalance: false,
  ids: [],
}

function asMode(value: unknown): EmbedMode | null {
  if (value === 'system') return 'auto'
  return typeof value === 'string' && (MODES as string[]).includes(value)
    ? (value as EmbedMode)
    : null
}

function asBoolean(value: unknown): boolean | null {
  if (typeof value === 'boolean') return value
  if (value === 1 || value === '1' || value === 'true' || value === 'yes' || value === 'on') {
    return true
  }
  if (value === 0 || value === '0' || value === 'false' || value === 'no' || value === 'off') {
    return false
  }
  return null
}

function asCols(value: unknown): 1 | 2 | 3 | null {
  const parsed = typeof value === 'number' ? value : Number(value)
  return parsed === 1 || parsed === 2 || parsed === 3 ? parsed : null
}

function asIds(value: unknown): string[] | null {
  const raw = typeof value === 'string' ? value.split(',') : Array.isArray(value) ? value : null
  if (!raw) return null
  const ids: string[] = []
  const seen = new Set<string>()
  for (const entry of raw) {
    if (typeof entry !== 'string') continue
    const id = entry.trim()
    if (!id || id.length > 128 || seen.has(id)) continue
    seen.add(id)
    ids.push(id)
    if (ids.length >= 100) break
  }
  return ids
}

/** Normalizes a server-injected, URL-derived or form-derived options object. */
export function normalizeEmbedOptions(
  raw: unknown,
  fallback: EmbedOptions = DEFAULT_EMBED_OPTIONS,
): EmbedOptions {
  const source = typeof raw === 'object' && raw !== null ? (raw as Record<string, unknown>) : {}
  const theme = isThemeId(source.theme) ? (source.theme as ThemeId) : fallback.theme
  const mode = asMode(source.mode) ?? fallback.mode
  const density: CardDensity = isDensity(source.density) ? source.density : fallback.density
  return {
    theme,
    mode,
    density,
    cols: asCols(source.cols) ?? fallback.cols,
    transparent: asBoolean(source.transparent) ?? fallback.transparent,
    hideBalance: asBoolean(source.hideBalance) ?? fallback.hideBalance,
    ids: asIds(source.ids) ?? fallback.ids,
  }
}

/** Parses ?theme=&mode=&... for the Vite dev server and as a fallback when the
 * server did not inject the config. */
export function parseEmbedSearch(
  search: string,
  fallback: EmbedOptions = DEFAULT_EMBED_OPTIONS,
): EmbedOptions {
  const params = new URLSearchParams(search)
  return normalizeEmbedOptions(
    {
      theme: params.get('theme') ?? undefined,
      mode: params.get('mode') ?? undefined,
      density: params.get('density') ?? undefined,
      cols: params.get('cols') ?? undefined,
      transparent: params.get('transparent') ?? undefined,
      hideBalance: params.get('hideBalance') ?? undefined,
      ids: params.get('ids') ?? undefined,
    },
    fallback,
  )
}

/** Reads the embed token from an /embed?token=... query string. It is forwarded
 * to the summary API as an Authorization header and never appended to data
 * request URLs, so it stays out of Referer and cache keys. */
export function readEmbedToken(search: string): string {
  const params = new URLSearchParams(search)
  return (params.get('token') ?? '').trim()
}

export function buildEmbedQuery(options: EmbedOptions): string {
  const search = new URLSearchParams()
  search.set('theme', options.theme)
  search.set('mode', options.mode)
  search.set('density', options.density)
  search.set('cols', String(options.cols))
  search.set('transparent', String(options.transparent))
  search.set('hideBalance', String(options.hideBalance))
  if (options.ids.length > 0) search.set('ids', options.ids.join(','))
  return search.toString()
}

function stripTrailingSlash(value: string): string {
  return value.replace(/\/+$/, '')
}

export function buildEmbedUrl(baseUrl: string, options: EmbedOptions): string {
  return `${stripTrailingSlash(baseUrl)}/embed?${buildEmbedQuery(options)}`
}

export function buildIframeCode(url: string, height = 260): string {
  return `<iframe src="${url}" width="100%" height="${height}" frameborder="0" style="border-radius:16px;"></iframe>`
}

export function buildBadgeUrl(baseUrl: string, target: string, hideBalance: boolean): string {
  const path = `${stripTrailingSlash(baseUrl)}/badge/${encodeURIComponent(target)}.svg`
  return hideBalance ? `${path}?hideBalance=true` : path
}

export function buildHomepageYaml(
  baseUrl: string,
  options: EmbedOptions,
  requireToken: boolean,
): string {
  const origin = stripTrailingSlash(baseUrl) || 'https://mytoken.example'
  const query = buildEmbedQuery(options)
  const tokenLine = requireToken ? '        headers:\n          Authorization: Bearer mt_YOUR_EMBED_TOKEN\n' : ''
  return `- MyToken:
    - 配额看板:
        icon: mdi-gauge
        href: ${origin}/
        widget:
          type: customapi
          url: ${origin}/api/v1/embed/summary?${query}
${tokenLine}          mappings:
            - field: kpis.enabled
              label: 启用凭证
            - field: kpis.warning
              label: 警告
            - field: kpis.critical
              label: 紧急`
}

export function buildScriptableJs(
  baseUrl: string,
  options: EmbedOptions,
  requireToken: boolean,
): string {
  const origin = stripTrailingSlash(baseUrl) || 'https://mytoken.example'
  const url = `${origin}/api/v1/embed/summary?${buildEmbedQuery(options)}`
  const authLine = requireToken ? 'req.headers = { Authorization: "Bearer mt_YOUR_EMBED_TOKEN" };\n' : ''
  return `const req = new Request("${url}");
${authLine}const data = await req.loadJSON();
const w = new ListWidget();
w.addText("MyToken").font = Font.boldSystemFont(14);
for (const acc of (data.accounts || []).slice(0, 4)) {
  const m = (acc.metrics || []).find((x) => x.usedPercent != null);
  const val = m ? \`\${Math.round(m.usedPercent)}%\` : (acc.healthStatus || "ok");
  w.addText(\`\${acc.name}: \${val}\`).font = Font.systemFont(12);
}
Script.setWidget(w);
Script.complete();`
}

function metricRevealsBalance(metric: UsageMetric): boolean {
  if (metric.semantic === 'balance') return true
  if (metric.semantic === 'value' && typeof metric.currency === 'string' && metric.currency.trim() !== '') {
    return true
  }
  return metric.balance !== null && metric.balance !== undefined
}

/**
 * Defense in depth for hideBalance: the server already strips monetary metrics,
 * but the board removes any that survive so a stale/older API build cannot leak
 * a number into the DOM.
 */
export function sanitizeAccountsForHideBalance(accounts: AccountSummary[]): AccountSummary[] {
  return accounts.map((account) => ({
    ...account,
    balance: null,
    statusText: null,
    subtitle: null,
    metrics: account.metrics.filter((metric) => !metricRevealsBalance(metric)),
  }))
}

export function sanitizeSummaryForHideBalance(summary: SummaryResponse): SummaryResponse {
  return {
    ...summary,
    kpis: { ...summary.kpis, balances: [] },
    accounts: sanitizeAccountsForHideBalance(summary.accounts),
  }
}
