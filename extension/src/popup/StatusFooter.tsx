import type { RuntimeState } from '../domain/types'
import { dockerHostLabel } from '../docker/client'
import { openOptions } from './openOptions'

export function StatusFooter({ state, inUseCount, cooldownSeconds }: { state: RuntimeState; inUseCount: number; cooldownSeconds: number }) {
  if (state.mode === 'docker') {
    const cooldown = cooldownSeconds
    return (
      <div className="mt-popup-footer">
        <span className="mt-tnum">
          Docker · {dockerHostLabel(state.docker.baseUrl)}
          {cooldown > 0 ? ` · 冷却 ${cooldown}s` : ''}
        </span>
        <button
          type="button"
          className="mt-footer-link"
          onClick={() => {
            if (typeof chrome !== 'undefined' && state.docker.baseUrl) {
              void chrome.tabs.create({ url: state.docker.baseUrl })
            }
          }}
        >
          打开完整看板
          <ExternalIcon />
        </button>
      </div>
    )
  }
  return (
    <div className="mt-popup-footer">
      <span className="mt-tnum">单机本地 · {inUseCount} 个在用</span>
      <button type="button" className="mt-footer-link" onClick={() => openOptions('datasource')}>
        切换模式
      </button>
    </div>
  )
}

function ExternalIcon() {
  return (
    <svg width="10" height="10" viewBox="0 0 12 12" fill="none" aria-hidden="true">
      <path d="M5 2.5H2.5v7h7V7M7 2.5h2.5V5M9.5 2.5 5.6 6.4" stroke="currentColor" strokeWidth="1.2" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  )
}
