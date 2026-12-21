export interface ProviderMeta {
  id: string
  name: string
  short: string
  color: string
  /** Official product site; credential help links point here when known. */
  website?: string
}

/** Display metadata mirrors the macOS provider list and the locked UI design. */
export const PROVIDERS: Record<string, ProviderMeta> = {
  glm: { id: 'glm', name: 'GLM', short: 'GLM', color: '#4F46E5' },
  deepseek: { id: 'deepseek', name: 'DeepSeek', short: 'DS', color: '#0284C7' },
  volcengine: { id: 'volcengine', name: '火山方舟', short: 'VE', color: '#EA580C' },
  newAPI: { id: 'newAPI', name: 'New API', short: 'NA', color: '#0D9488' },
  routin: { id: 'routin', name: 'Routin', short: 'RT', color: '#7C3AED' },
  xiaomi: { id: 'xiaomi', name: '小米 MiMo', short: 'XM', color: '#F97316' },
  opencode: { id: 'opencode', name: 'OpenCode', short: 'OC', color: '#334155' },
  commandCode: { id: 'commandCode', name: 'CommandCode', short: 'CC', color: '#2563EB' },
  stepfun: { id: 'stepfun', name: '阶跃星辰', short: 'STEP', color: '#0F3DB8' },
  minimax: { id: 'minimax', name: 'MiniMax', short: 'MM', color: '#E2167E' },
  // 官方品牌色 #26251E（取自 docs/brand/opendesign.png 主导色）。
  opendesign: { id: 'opendesign', name: 'OpenDesign', short: 'OD', color: '#26251E' },
  // 官方标志为黑色（https://grsai.com/images/logo.png）。
  grsai: { id: 'grsai', name: 'Grsai', short: 'GR', color: '#111111', website: 'https://grsai.com' },
}

export const PROVIDER_ORDER = [
  'glm',
  'deepseek',
  'volcengine',
  'newAPI',
  'routin',
  'xiaomi',
  'opencode',
  'commandCode',
  'stepfun',
  'minimax',
  'opendesign',
  'grsai',
] as const

export function providerMeta(providerId: string): ProviderMeta {
  const known = PROVIDERS[providerId]
  if (known) return known
  const short = providerId.replace(/[^a-zA-Z0-9]/g, '').slice(0, 2).toUpperCase() || 'MT'
  return { id: providerId, name: providerId, short, color: '#64748B' }
}

export function providerLabel(providerId: string): string {
  return providerMeta(providerId).name
}
