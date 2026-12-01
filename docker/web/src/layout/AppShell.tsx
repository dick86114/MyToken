import { MobileNav } from '../components/MobileNav'
import { Sidebar } from '../components/Sidebar'
import { StatusBar } from '../components/StatusBar'
import { useMediaQuery } from '../hooks/useMediaQuery'
import type { Route } from '../hooks/useHashRoute'
import { AlertsPage } from '../pages/alerts/AlertsPage'
import { CredentialsPage } from '../pages/credentials/CredentialsPage'
import { DashboardPage } from '../pages/DashboardPage'
import { EmbedPage } from '../pages/embed/EmbedPage'
import { McpPage } from '../pages/mcp/McpPage'
import { MigrationPage } from '../pages/MigrationPage'
import { SettingsPage } from '../pages/SettingsPage'
import { TrendsPage } from '../pages/TrendsPage'
import { useTheme } from '../theme/ThemeProvider'

export function AppShell({ route }: { route: Route }) {
  const { palette } = useTheme()
  const isDesktop = useMediaQuery('(min-width: 1024px)')

  return (
    <div
      className="app-shell flex h-[100dvh] min-h-0 flex-col overflow-hidden"
      style={{
        background: `linear-gradient(180deg, ${palette.washTop} 0%, ${palette.bg} 28%, ${palette.washBot} 100%)`,
        color: palette.ink,
      }}
    >
      <div className="flex min-h-0 flex-1">
        {isDesktop ? <Sidebar /> : null}
        <main className="flex min-h-0 min-w-0 flex-1 flex-col">
          <div className="min-h-0 flex-1">
            {route === 'credentials' ? (
              <CredentialsPage />
            ) : route === 'trends' ? (
              <TrendsPage />
            ) : route === 'mcp' ? (
              <McpPage />
            ) : route === 'alerts' ? (
              <AlertsPage />
            ) : route === 'embed' ? (
              <EmbedPage />
            ) : route === 'migration' ? (
              <MigrationPage />
            ) : route === 'settings' ? (
              <SettingsPage />
            ) : (
              <DashboardPage />
            )}
          </div>
        </main>
      </div>
      <StatusBar />
      {isDesktop ? null : <MobileNav />}
    </div>
  )
}
