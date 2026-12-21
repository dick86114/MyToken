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
import type { SessionInfo, SessionUser, WorkspaceSummary } from '../api/types'
import { describeApiError } from '../utils/errors'
import { saveLastUsername } from './lastUsername'

export type AuthState = 'checking' | 'authenticated' | 'unauthenticated' | 'setup' | 'error'

export interface AuthContextValue {
  state: AuthState
  mock: boolean
  version: string | null
  error: string | null
  user: SessionUser | null
  workspace: WorkspaceSummary | null
  workspaces: WorkspaceSummary[]
  login: (password: string, username?: string) => Promise<void>
  setup: (password: string, username?: string) => Promise<void>
  logout: () => Promise<void>
  switchWorkspace: (workspaceId: string) => Promise<void>
  retry: () => void
}

const AuthContext = createContext<AuthContextValue | null>(null)

function forceMockLoginScreen(): boolean {
  if (!MOCK_ENABLED || typeof window === 'undefined') return false
  return new URLSearchParams(window.location.search).get('login') === '1'
}

function workspacesFor(session: SessionInfo): WorkspaceSummary[] {
  const list = session.workspaces ?? []
  if (list.length > 0) return list
  return session.workspace ? [session.workspace] : []
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>('checking')
  const [mock, setMock] = useState<boolean>(MOCK_ENABLED)
  const [version, setVersion] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [user, setUser] = useState<SessionUser | null>(null)
  const [workspace, setWorkspace] = useState<WorkspaceSummary | null>(null)
  const [workspaces, setWorkspaces] = useState<WorkspaceSummary[]>([])
  const [bootToken, setBootToken] = useState(0)

  const retry = useCallback(() => setBootToken((token) => token + 1), [])

  const applySession = useCallback((session: SessionInfo) => {
    if (session.version) setVersion(session.version)
    setUser(session.user ?? null)
    setWorkspace(session.workspace ?? null)
    setWorkspaces(workspacesFor(session))
  }, [])

  const clearSession = useCallback(() => {
    setUser(null)
    setWorkspace(null)
    setWorkspaces([])
  }, [])

  useEffect(() => {
    let cancelled = false

    if (forceMockLoginScreen()) {
      clearSession()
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
          applySession(session)
          setState('authenticated')
        } else {
          clearSession()
          if (session.setupRequired === true || session.initialized === false) {
            setState('setup')
          } else {
            setState('unauthenticated')
          }
        }
      })
      .catch((cause: unknown) => {
        if (cancelled) return
        clearSession()
        setError(describeApiError(cause))
        setState('error')
      })

    return () => {
      cancelled = true
    }
  }, [bootToken, applySession, clearSession])

  useEffect(() => {
    const onUnauthorized = () => {
      clearSession()
      setState((current) => (current === 'checking' ? current : 'unauthenticated'))
    }
    window.addEventListener(UNAUTHORIZED_EVENT, onUnauthorized)
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, onUnauthorized)
  }, [clearSession])

  const login = useCallback(
    async (password: string, username?: string) => {
      setError(null)
      try {
        const session = await api.login(password, username)
        applySession(session)
        saveLastUsername(username?.trim() || session.user?.username || '')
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
    },
    [applySession],
  )

  const setup = useCallback(
    async (password: string, username?: string) => {
      setError(null)
      try {
        const session = await api.setup(password, username)
        applySession(session)
        saveLastUsername(username?.trim() || session.user?.username || '')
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
    },
    [applySession],
  )

  const logout = useCallback(async () => {
    setError(null)
    try {
      await api.logout()
    } catch {
      // Even if the request fails (expired cookie, offline), drop local state.
    } finally {
      clearSession()
      setState('unauthenticated')
    }
  }, [clearSession])

  const switchWorkspace = useCallback(
    async (workspaceId: string) => {
      setError(null)
      try {
        const session = await api.switchWorkspace(workspaceId)
        if (session.version) setVersion(session.version)
        if (session.user) setUser(session.user)
        const nextWorkspaces = session.workspaces?.length
          ? session.workspaces
          : workspaces
        const nextWorkspace =
          session.workspace ??
          nextWorkspaces.find((entry) => entry.id === workspaceId) ??
          null
        if (nextWorkspaces.length > 0) setWorkspaces(nextWorkspaces)
        setWorkspace(nextWorkspace)
      } catch (cause) {
        if (
          cause instanceof ApiError &&
          (cause.status === 404 || cause.code === 'not_found' || cause.code === 'workspace_not_found')
        ) {
          setError('无法切换到该空间：你不是该空间的成员')
        } else if (
          cause instanceof ApiError &&
          (cause.status === 403 || cause.code === 'forbidden')
        ) {
          setError('当前角色无权访问该空间')
        } else {
          setError(describeApiError(cause))
        }
        throw cause
      }
    },
    [workspaces],
  )

  const value = useMemo<AuthContextValue>(
    () => ({
      state,
      mock,
      version,
      error,
      user,
      workspace,
      workspaces,
      login,
      setup,
      logout,
      switchWorkspace,
      retry,
    }),
    [
      state,
      mock,
      version,
      error,
      user,
      workspace,
      workspaces,
      login,
      setup,
      logout,
      switchWorkspace,
      retry,
    ],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext)
  if (!context) throw new Error('useAuth must be used inside AuthProvider')
  return context
}

/** For components that may render without AuthProvider (isolated tests, public shells). */
export function useOptionalAuth(): AuthContextValue | null {
  return useContext(AuthContext)
}
