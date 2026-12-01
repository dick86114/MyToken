import { useEffect, type CSSProperties } from 'react'
import { sanitizeSummaryForHideBalance } from '../../api/embed'
import type { EmbedOptions, SummaryResponse } from '../../api/types'
import { AccountCard } from '../../components/AccountCard'
import { useTheme } from '../../theme/ThemeProvider'

export interface PublicBoardProps {
  options: EmbedOptions
  summary: SummaryResponse | null
  error: string | null
}

/**
 * The chrome-less board shared by /embed and /share. It never renders a
 * sidebar, navigation, settings entry or refresh control.
 */
export function PublicBoard({ options, summary, error }: PublicBoardProps) {
  const { palette, mode } = useTheme()
  const safeSummary =
    options.hideBalance && summary ? sanitizeSummaryForHideBalance(summary) : summary
  const accounts = safeSummary?.accounts ?? []
  const allowed = new Set(options.ids)
  const visible = allowed.size > 0 ? accounts.filter((account) => allowed.has(account.id)) : accounts

  useEffect(() => {
    if (typeof document === 'undefined') return
    const html = document.documentElement
    const body = document.body
    const previousHtml = html.style.background
    const previousBody = body.style.background
    const background = options.transparent ? 'transparent' : palette.bg
    html.style.background = background
    body.style.background = background
    return () => {
      html.style.background = previousHtml
      body.style.background = previousBody
    }
  }, [options.transparent, palette.bg])

  const background = options.transparent
    ? 'transparent'
    : `linear-gradient(180deg, ${palette.washTop} 0%, ${palette.bg} 32%, ${palette.washBot} 100%)`

  return (
    <div
      className="embed-root min-h-[100dvh] w-full p-3"
      style={{ background, color: palette.ink }}
      data-hide-balance={options.hideBalance ? 'true' : 'false'}
      data-embed-theme={options.theme}
    >
      {error && !summary ? (
        <div className="text-xs" style={{ color: palette.sub }}>
          加载失败
        </div>
      ) : !summary ? (
        <div
          className="embed-grid"
          style={{ '--embed-cols': options.cols } as CSSProperties}
          aria-hidden="true"
        >
          {Array.from({ length: options.cols * 2 }, (_, index) => (
            <div
              key={index}
              className="h-36 animate-pulse rounded-2xl border border-line"
              style={{ background: palette.card }}
            />
          ))}
        </div>
      ) : visible.length === 0 ? (
        <div className="text-xs" style={{ color: palette.sub }}>
          暂无凭证
        </div>
      ) : (
        <div className="embed-grid" style={{ '--embed-cols': options.cols } as CSSProperties}>
          {visible.map((account) => (
            <AccountCard
              key={account.id}
              account={account}
              palette={palette}
              mode={mode}
              density={options.density}
              interactive={false}
              onSelect={() => undefined}
            />
          ))}
        </div>
      )}
    </div>
  )
}
