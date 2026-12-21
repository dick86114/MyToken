import type { AccountSummary, UsageMetric } from '../api/types'

/**
 * Metrics hidden on compact cards only. GLM's zcode-mcp window (label
 * 「MCP 调用量」) still appears in full density.
 */
export function isCompactHiddenMetric(metric: UsageMetric, providerId: string): boolean {
  if (metric.id.trim().toLowerCase() === 'zcode-mcp') return true
  return providerId === 'glm' && /mcp/i.test(metric.label)
}

/** All metrics an account should render in compact density. */
export function compactVisibleMetrics(
  account: Pick<AccountSummary, 'metrics' | 'providerId'>,
): UsageMetric[] {
  return account.metrics.filter((metric) => !isCompactHiddenMetric(metric, account.providerId))
}
