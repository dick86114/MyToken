import type { Config } from 'tailwindcss'

export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  darkMode: ['selector', '[data-mode="dark"]'],
  theme: {
    extend: {
      colors: {
        bg: 'var(--mt-bg)',
        sidebar: 'var(--mt-sidebar)',
        card: 'var(--mt-card)',
        tile: 'var(--mt-tile)',
        popover: 'var(--mt-popover)',
        line: 'var(--mt-border)',
        'line-strong': 'var(--mt-border-strong)',
        ink: 'var(--mt-ink)',
        sub: 'var(--mt-sub)',
        muted: 'var(--mt-muted)',
        accent: 'var(--mt-accent)',
        'accent-soft': 'var(--mt-accent-soft)',
        'accent-fg': 'var(--mt-accent-fg)',
        'badge-bg': 'var(--mt-badgeBg)',
        'badge-fg': 'var(--mt-badgeFg)',
      },
      fontFamily: {
        sans: [
          '-apple-system',
          'BlinkMacSystemFont',
          '"SF Pro Text"',
          '"SF Pro Display"',
          '"PingFang SC"',
          '"Hiragino Sans GB"',
          '"Segoe UI"',
          'system-ui',
          'sans-serif',
        ],
        mono: ['ui-monospace', 'SFMono-Regular', '"SF Mono"', 'Menlo', 'Monaco', 'Consolas', 'monospace'],
      },
      minWidth: {
        card: '260px',
      },
    },
  },
  plugins: [],
} satisfies Config
