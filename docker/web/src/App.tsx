import { AuthProvider, useAuth } from './auth/AuthProvider'
import { SummaryProvider } from './data/SummaryProvider'
import { useHashRoute } from './hooks/useHashRoute'
import { AppShell } from './layout/AppShell'
import { ConnectionErrorPage } from './pages/ConnectionErrorPage'
import { EmbedStandalone, ShareStandalone } from './pages/embed/EmbedStandalone'
import { LoginPage, SplashScreen } from './pages/LoginPage'
import { ThemeProvider } from './theme/ThemeProvider'

function AuthedApp() {
  const route = useHashRoute()
  const { workspace } = useAuth()

  // Keying the data provider by workspace remounts it on a workspace switch,
  // reloading summary/settings and reconnecting the scoped SSE stream.
  return (
    <SummaryProvider key={workspace?.id ?? 'default'}>
      <AppShell route={route} />
    </SummaryProvider>
  )
}

function Root() {
  const { state, error, retry } = useAuth()

  if (state === 'checking') return <SplashScreen />
  if (state === 'error') return <ConnectionErrorPage message={error} onRetry={retry} />
  if (state === 'unauthenticated' || state === 'setup') return <LoginPage />
  return <AuthedApp />
}

/**
 * /embed and /share are anonymous server-rendered shells of this SPA. They must
 * never mount AuthProvider: that would call /api/auth/session, redirect a
 * visitor to the login screen and add admin chrome inside the iframe.
 */
function standaloneRoot() {
  if (typeof window === 'undefined') return null
  const path = window.location.pathname
  if (path === '/embed' || path.startsWith('/embed/')) return <EmbedStandalone />
  if (path.startsWith('/share/')) return <ShareStandalone />
  return null
}

export default function App() {
  const standalone = standaloneRoot()
  if (standalone) return standalone
  return (
    <ThemeProvider>
      <AuthProvider>
        <Root />
      </AuthProvider>
    </ThemeProvider>
  )
}
