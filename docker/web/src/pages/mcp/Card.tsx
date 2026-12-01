import type { ReactNode } from 'react'
import { useTheme } from '../../theme/ThemeProvider'

export function SectionCard({
  title,
  action,
  children,
}: {
  title: string
  action?: ReactNode
  children: ReactNode
}) {
  const { palette } = useTheme()
  return (
    <section
      className="surface-card min-w-0 space-y-3 rounded-2xl border border-line p-4"
      style={{ background: palette.card }}
    >
      <div className="flex items-center justify-between gap-2">
        <h3 className="text-sm font-semibold" style={{ color: palette.ink }}>
          {title}
        </h3>
        {action}
      </div>
      {children}
    </section>
  )
}
