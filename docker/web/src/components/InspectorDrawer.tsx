import { useEffect, type ReactNode } from 'react'

export function InspectorDrawer({
  open,
  onClose,
  floating = false,
  children,
}: {
  open: boolean
  onClose: () => void
  floating?: boolean
  children: ReactNode
}) {
  useEffect(() => {
    if (!open) return
    const previousOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => {
      document.body.style.overflow = previousOverflow
      window.removeEventListener('keydown', onKeyDown)
    }
  }, [open, onClose])

  if (!open) return null

  return (
    <>
      <div
        className="fixed inset-0 z-40 bg-[var(--mt-scrim)] transition-opacity"
        onClick={onClose}
        aria-hidden="true"
      />
      <aside
        role="dialog"
        aria-modal="true"
        className={`inspector-drawer fixed z-50 flex w-[min(380px,calc(100vw-1.5rem))] flex-col overflow-hidden border-[var(--mt-border-strong)] transition-transform duration-300 ${
          floating
            ? 'bottom-3 right-3 top-3 rounded-[18px] border'
            : 'inset-y-0 right-0 rounded-none border-l'
        }`}
      >
        {children}
      </aside>
    </>
  )
}
