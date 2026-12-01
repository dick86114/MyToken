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
        line: 'var(--mt-border)',
        ink: 'var(--mt-ink)',
        sub: 'var(--mt-sub)',
        accent: 'var(--mt-accent)',
        'badge-bg': 'var(--mt-badgeBg)',
        'badge-fg': 'var(--mt-badgeFg)',
      },
      fontFamily: {
        sans: [
          '-apple-system',
          'BlinkMacSystemFont',
          '"SF Pro Text"',
          '"PingFang SC"',
          '"Segoe UI"',
          'sans-serif',
        ],
        mono: ['ui-monospace', 'SFMono-Regular', '"SF Mono"', 'Menlo', 'monospace'],
      },
      minWidth: {
        card: '260px',
      },
    },
  },
  plugins: [],
} satisfies Config
