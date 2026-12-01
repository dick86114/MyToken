import { AuthProvider, useAuth } from './auth/AuthProvider'
import { SummaryProvider } from './data/SummaryProvider'
import { useHashRoute } from './hooks/useHashRoute'
import { AppShell } from './layout/AppShell'
import { ConnectionErrorPage } from './pages/ConnectionErrorPage'
import { LoginPage, SplashScreen } from './pages/LoginPage'
import { ThemeProvider } from './theme/ThemeProvider'

function AuthedApp() {
  const route = useHashRoute()

  return (
    <SummaryProvider>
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

export default function App() {
  return (
    <ThemeProvider>
      <AuthProvider>
        <Root />
      </AuthProvider>
    </ThemeProvider>
  )
}
