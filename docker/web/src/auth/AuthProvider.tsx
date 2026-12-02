import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react'
import { api, MOCK_ENABLED, UNAUTHORIZED_EVENT } from '../api/client'
import { ApiError } from '../api/errors'
import { describeApiError } from '../utils/errors'

export type AuthState = 'checking' | 'authenticated' | 'unauthenticated' | 'setup' | 'error'

export interface AuthContextValue {
  state: AuthState
  mock: boolean
  version: string | null
  error: string | null
  login: (password: string) => Promise<void>
  setup: (password: string) => Promise<void>
  retry: () => void
}

const AuthContext = createContext<AuthContextValue | null>(null)

function forceMockLoginScreen(): boolean {
  if (!MOCK_ENABLED || typeof window === 'undefined') return false
  return new URLSearchParams(window.location.search).get('login') === '1'
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>('checking')
  const [mock, setMock] = useState<boolean>(MOCK_ENABLED)
  const [version, setVersion] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [bootToken, setBootToken] = useState(0)

  const retry = useCallback(() => setBootToken((token) => token + 1), [])

  useEffect(() => {
    let cancelled = false

    if (forceMockLoginScreen()) {
      setState('unauthenticated')
      setMock(true)
      setVersion('dev')
      return () => {
        cancelled = true
      }
    }

    setState('checking')
    setError(null)
    void api
      .getSession()
      .then((session) => {
        if (cancelled) return
        setMock(Boolean(session.mock) || MOCK_ENABLED)
        if (session.version) setVersion(session.version)
        if (session.authenticated) {
          setState('authenticated')
        } else if (session.setupRequired === true || session.initialized === false) {
          setState('setup')
        } else {
          setState('unauthenticated')
        }
      })
      .catch((cause: unknown) => {
        if (cancelled) return
        setError(describeApiError(cause))
        setState('error')
      })

    return () => {
      cancelled = true
    }
  }, [bootToken])

  useEffect(() => {
    const onUnauthorized = () => {
      setState((current) => (current === 'checking' ? current : 'unauthenticated'))
    }
    window.addEventListener(UNAUTHORIZED_EVENT, onUnauthorized)
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, onUnauthorized)
  }, [])

  const login = useCallback(async (password: string) => {
    setError(null)
    try {
      const session = await api.login(password)
      if (session.version) setVersion(session.version)
      setState('authenticated')
    } catch (cause) {
      if (cause instanceof ApiError && cause.code === 'setup_required') {
        setState('setup')
      } else if (cause instanceof ApiError && cause.code === 'already_initialized') {
        setState('unauthenticated')
        setError('管理密码已初始化，请登录')
      } else {
        setError(describeApiError(cause))
      }
      throw cause
    }
  }, [])

  const setup = useCallback(async (password: string) => {
    setError(null)
    try {
      const session = await api.setup(password)
      if (session.version) setVersion(session.version)
      setState('authenticated')
    } catch (cause) {
      if (cause instanceof ApiError && cause.code === 'already_initialized') {
        setState('unauthenticated')
        setError('管理密码已初始化，请登录')
      } else {
        setError(describeApiError(cause))
      }
      throw cause
    }
  }, [])

  const value = useMemo<AuthContextValue>(
    () => ({ state, mock, version, error, login, setup, retry }),
    [state, mock, version, error, login, setup, retry],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext)
  if (!context) throw new Error('useAuth must be used inside AuthProvider')
  return context
}
