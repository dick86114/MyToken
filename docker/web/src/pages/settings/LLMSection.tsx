import { useEffect, useRef, useState } from 'react'
import { api } from '../../api/client'
import type { LLMProvider, LLMSettings, LLMSettingsInput, LLMTestResult } from '../../api/types'
import { useOptionalAuth } from '../../auth/AuthProvider'
import { clearInsightsLocalCache } from '../../components/InsightsPanel'
import { Icon } from '../../components/Icons'
import { useTheme } from '../../theme/ThemeProvider'
import { describeApiError } from '../../utils/errors'

interface Preset {
  label: string
  baseUrl: string
  model: string
  /** Placeholder for providers whose preset has no default model. */
  modelPlaceholder?: string
  /** Optional provider-specific hint shown under the model field. */
  note?: string
  needsKey: boolean
}

export const LLM_PRESETS: Record<LLMProvider, Preset> = {
  deepseek: {
    label: 'DeepSeek',
    baseUrl: 'https://api.deepseek.com/v1',
    model: 'deepseek-chat',
    needsKey: true,
  },
  glm: {
    label: '智谱 GLM',
    baseUrl: 'https://open.bigmodel.cn/api/paas/v4',
    // Plans differ: a GLM Coding Plan may not include general-purpose models
    // and would bill them separately, so never prefill a model here.
    model: '',
    modelPlaceholder: '点击获取可用模型，或手动填写套餐内模型',
    note: 'glm-5.3 系列为思考模型，输出上限已自动提高。套餐内可用模型请点击「获取可用模型」用当前 Key 确认，或手动填写套餐内模型。',
    needsKey: true,
  },
  xiaomi: {
    label: '小米 MiMo',
    baseUrl: 'https://api.xiaomimimo.com/v1',
    // Model names depend on the plan, so the list is fetched or typed.
    model: '',
    modelPlaceholder: '获取可用模型或手动填写（如 mimo-v2.5-pro）',
    note: 'Token 套餐请把 Base URL 改为 https://token-plan-cn.xiaomimimo.com/v1；模型以「获取可用模型」返回为准。',
    needsKey: true,
  },
  volcengine: {
    label: '火山方舟',
    baseUrl: 'https://ark.cn-beijing.volces.com/api/v3',
    // Ark commonly addresses a deployment by its endpoint id (ep-...), which
    // only the account knows.
    model: '',
    modelPlaceholder: '获取可用模型或手动填写 Ark endpoint id',
    note: '方舟常用 endpoint id（如 ep-...）作为模型名；请点击「获取可用模型」或手动填写。',
    needsKey: true,
  },
  newapi: {
    label: 'New API',
    baseUrl: '',
    model: '',
    modelPlaceholder: '获取可用模型或手动填写',
    note: '没有默认 Base URL：请填写你的 New API / One API 网关地址（OpenAI 兼容）。',
    needsKey: true,
  },
  openai: {
    label: 'OpenAI',
    baseUrl: 'https://api.openai.com/v1',
    model: 'gpt-4o-mini',
    needsKey: true,
  },
  anthropic: {
    label: 'Anthropic',
    baseUrl: 'https://api.anthropic.com',
    model: 'claude-haiku-5-5',
    needsKey: true,
  },
  gemini: {
    label: 'Google Gemini',
    baseUrl: 'https://generativelanguage.googleapis.com',
    model: 'gemini-2.0-flash',
    needsKey: true,
  },
  moonshot: {
    label: 'Moonshot',
    baseUrl: 'https://api.moonshot.cn/v1',
    model: 'moonshot-v1-8k',
    needsKey: true,
  },
  qwen: {
    label: '通义千问',
    baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    model: 'qwen-plus',
    needsKey: true,
  },
  ollama: {
    label: 'Ollama（本地）',
    baseUrl: 'http://host.docker.internal:11434/v1',
    model: 'llama3.1',
    needsKey: false,
  },
  custom: {
    label: '自定义（OpenAI 兼容）',
    baseUrl: '',
    model: '',
    needsKey: true,
  },
}

/**
 * Providers are grouped the way MyToken itself lists them: first the providers
 * MyToken tracks natively, then the rest. CommandCode / OpenCode / Routin are
 * deliberately absent: they expose usage endpoints only and have no chat API;
 * their traffic can still be reached through 「自定义」 when needed.
 */
export const LLM_PROVIDER_GROUPS: Array<{ label: string; providers: LLMProvider[] }> = [
  {
    label: 'MyToken 供应商',
    providers: ['deepseek', 'glm', 'xiaomi', 'volcengine', 'newapi'],
  },
  {
    label: '其他',
    providers: ['openai', 'anthropic', 'gemini', 'moonshot', 'qwen', 'ollama', 'custom'],
  },
]

/** Refresh intervals offered by the settings form; 0 means manual. */
export const LLM_CACHE_TTL_OPTIONS = [
  { value: 5, label: '5 分钟' },
  { value: 10, label: '10 分钟' },
  { value: 30, label: '30 分钟' },
  { value: 60, label: '60 分钟' },
  { value: 0, label: '手动（仅点击刷新时生成）' },
] as const

function asProvider(value: string): LLMProvider {
  return value in LLM_PRESETS ? (value as LLMProvider) : 'deepseek'
}

const inputClass =
  'h-9 w-full min-w-0 rounded-xl border border-line bg-tile px-3 text-[13px] text-ink outline-none focus-visible:ring-2 focus-visible:ring-accent'

type Status = 'idle' | 'saving' | 'saved' | 'error'

export interface LLMSectionProps {
  /**
   * AI settings (llm.config / llm.api_key) are instance-level and writable only
   * by instance admins. When omitted, the auth session decides; isolated
   * renders without an AuthProvider stay editable for backward compatibility.
   */
  canEdit?: boolean
}

export function LLMSection({ canEdit }: LLMSectionProps = {}) {
  const { palette } = useTheme()
  const auth = useOptionalAuth()
  const editable = canEdit ?? (auth ? auth.user?.isInstanceAdmin === true : true)
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState<string | null>(null)
  const [source, setSource] = useState<LLMSettings['source']>('none')
  const [enabled, setEnabled] = useState(false)
  const [provider, setProvider] = useState<LLMProvider>('deepseek')
  const [baseUrl, setBaseUrl] = useState(LLM_PRESETS.deepseek.baseUrl)
  const [model, setModel] = useState(LLM_PRESETS.deepseek.model)
  const [apiKey, setApiKey] = useState('')
  const [masked, setMasked] = useState('')
  const [cacheTtlMinutes, setCacheTtlMinutes] = useState(10)
  const [status, setStatus] = useState<Status>('idle')
  const [statusText, setStatusText] = useState<string | null>(null)
  const [testing, setTesting] = useState(false)
  const [testResult, setTestResult] = useState<LLMTestResult | null>(null)
  const [modelOptions, setModelOptions] = useState<string[] | null>(null)
  const [modelsLoading, setModelsLoading] = useState(false)
  const [modelsError, setModelsError] = useState<string | null>(null)
  const [modelsMessage, setModelsMessage] = useState<string | null>(null)
  const [modelsOpen, setModelsOpen] = useState(false)
  const [modelsQuery, setModelsQuery] = useState('')
  const focusOnLoad = useRef(
    typeof window !== 'undefined' && window.location.hash.includes('section=llm'),
  )
  const modelsRequestId = useRef(0)

  useEffect(() => {
    let cancelled = false
    api
      .getLLMSettings()
      .then((settings) => {
        if (cancelled) return
        applySettings(settings)
        setLoading(false)
      })
      .catch((cause) => {
        if (cancelled) return
        setLoadError(describeApiError(cause))
        setLoading(false)
      })
    return () => {
      cancelled = true
    }
  }, [])

  useEffect(() => {
    if (loading || loadError || !focusOnLoad.current) return
    focusOnLoad.current = false
    const node = document.getElementById('settings-llm')
    node?.querySelector<HTMLElement>('[role="switch"]')?.focus({ preventScroll: true })
  }, [loading, loadError])

  function applySettings(settings: LLMSettings) {
    const nextProvider = asProvider(settings.provider)
    const preset = LLM_PRESETS[nextProvider]
    setSource(settings.source)
    setEnabled(settings.source === 'none' ? false : settings.enabled)
    setProvider(nextProvider)
    setBaseUrl(settings.baseUrl || preset.baseUrl)
    setModel(settings.model || preset.model)
    setMasked(settings.apiKeyMasked)
    setCacheTtlMinutes(settings.cacheTtlMinutes ?? 10)
    setApiKey('')
  }

  function resetStatus() {
    setStatus('idle')
    setStatusText(null)
  }

  /** Drops a fetched list when the provider or endpoint no longer matches it. */
  function clearModels() {
    modelsRequestId.current += 1
    setModelOptions(null)
    setModelsLoading(false)
    setModelsError(null)
    setModelsMessage(null)
    setModelsOpen(false)
    setModelsQuery('')
  }

  function chooseProvider(next: LLMProvider) {
    const preset = LLM_PRESETS[next]
    setProvider(next)
    // Switching a preset refills both fields; they stay editable afterwards.
    setBaseUrl(preset.baseUrl)
    setModel(preset.model)
    setTestResult(null)
    clearModels()
    resetStatus()
  }

  function input(): LLMSettingsInput {
    const trimmedKey = apiKey.trim()
    return {
      enabled,
      provider,
      baseUrl: baseUrl.trim(),
      model: model.trim(),
      cacheTtlMinutes,
      ...(trimmedKey ? { apiKey: trimmedKey } : {}),
    }
  }

  function validate(): string | null {
    if ((provider === 'custom' || provider === 'newapi') && !baseUrl.trim()) {
      return provider === 'newapi'
        ? 'New API 必须填写 Base URL（你的网关地址）'
        : '自定义供应商必须填写 Base URL'
    }
    if ((provider === 'custom' || provider === 'newapi') && !model.trim()) {
      return '请填写模型名称'
    }
    if (!model.trim()) return '请填写模型，或点击「获取可用模型」从当前 Key 的模型列表中选择'
    return null
  }

  async function save() {
    if (!editable) return
    const problem = validate()
    if (problem) {
      setStatus('error')
      setStatusText(problem)
      return
    }
    setStatus('saving')
    setStatusText(null)
    setTestResult(null)
    try {
      const saved = await api.saveLLMSettings(input())
      applySettings(saved)
      clearInsightsLocalCache()
      setSource('db')
      setStatus('saved')
      setStatusText('已保存并立即生效')
    } catch (cause) {
      setStatus('error')
      setStatusText(describeApiError(cause))
    }
  }

  async function test() {
    if (!editable) return
    const problem = validate()
    if (problem) {
      setTestResult({ ok: false, message: problem })
      return
    }
    setTesting(true)
    setTestResult(null)
    try {
      setTestResult(await api.testLLMSettings(input()))
    } catch (cause) {
      setTestResult({ ok: false, message: describeApiError(cause) })
    } finally {
      setTesting(false)
    }
  }

  async function fetchModels() {
    if (!editable) return
    if ((provider === 'custom' || provider === 'newapi') && !baseUrl.trim()) {
      setModelsError(
        provider === 'newapi'
          ? 'New API 必须填写 Base URL（你的网关地址）'
          : '自定义供应商必须填写 Base URL',
      )
      return
    }
    const requestId = ++modelsRequestId.current
    setModelsLoading(true)
    setModelsError(null)
    setModelsMessage(null)
    setModelsOpen(false)
    try {
      const trimmedKey = apiKey.trim()
      const result = await api.listLLMModels({
        provider,
        baseUrl: baseUrl.trim(),
        // An unsaved key is used only for this request; it is never persisted.
        ...(trimmedKey ? { apiKey: trimmedKey } : {}),
      })
      if (requestId !== modelsRequestId.current) return
      if (!result.ok) {
        setModelOptions(null)
        setModelsError(result.message || '获取可用模型失败')
        return
      }
      setModelOptions(result.models)
      setModelsMessage(
        result.message ||
          (result.models.length === 0 ? '该 Key/套餐没有返回可用模型' : null),
      )
      setModelsOpen(result.models.length > 0)
      setModelsQuery('')
    } catch (cause) {
      if (requestId !== modelsRequestId.current) return
      setModelOptions(null)
      setModelsError(describeApiError(cause))
    } finally {
      if (requestId === modelsRequestId.current) {
        setModelsLoading(false)
      }
    }
  }

  function chooseModel(name: string) {
    setModel(name)
    setModelsOpen(false)
    setModelsQuery('')
    setTestResult(null)
    resetStatus()
  }

  const preset = LLM_PRESETS[provider]
  const keyConfigured = masked !== ''
  const keyStatus = keyConfigured
    ? `已配置（${masked}）`
    : preset.needsKey
      ? '未配置'
      : 'Ollama 无需 API Key'

  const sourceNote =
    source === 'env'
      ? '当前使用环境变量兜底配置；保存后将改用网页配置。'
      : source === 'db'
        ? '当前使用网页保存的配置，修改后立即生效。'
        : '尚未配置，填写并保存后即可在「趋势统计」页看到 AI 分析。'

  const normalizedQuery = modelsQuery.trim().toLowerCase()
  const filteredModels = (modelOptions ?? []).filter((name) =>
    name.toLowerCase().includes(normalizedQuery),
  )

  const readOnlyNotice = !editable ? (
    <div
      className="flex items-center gap-1.5 rounded-xl border border-line px-3 py-2.5 text-xs"
      style={{ background: palette.tile, color: palette.sub }}
      role="note"
      data-testid="llm-readonly-notice"
    >
      <Icon name="lock" size={14} />
      <span>AI 分析为实例级设置，仅实例管理员可修改</span>
    </div>
  ) : null

  if (loading) {
    return (
      <div className="space-y-3.5">
        {readOnlyNotice}
        <p className="text-xs" style={{ color: palette.sub }} role="status">
          正在读取 AI 配置…
        </p>
      </div>
    )
  }

  if (loadError) {
    return (
      <div className="space-y-3.5">
        {readOnlyNotice}
        <div className="space-y-1 text-xs" role="alert">
          <p style={{ color: 'var(--mt-crit)' }}>读取 AI 配置失败：{loadError}</p>
          <p style={{ color: palette.sub }}>请刷新页面重试。</p>
        </div>
      </div>
    )
  }

  return (
    <div className="space-y-3.5" data-testid="llm-settings">
      {readOnlyNotice}

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <div className="text-xs font-medium" style={{ color: palette.ink }}>
            启用 AI 分析
          </div>
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            {sourceNote}
          </p>
        </div>
        <button
          type="button"
          role="switch"
          aria-checked={enabled}
          aria-label="启用 AI 分析"
          disabled={!editable}
          onClick={() => {
            if (!editable) return
            setEnabled((value) => !value)
            resetStatus()
          }}
          className="relative inline-flex h-6 w-11 shrink-0 items-center rounded-full border transition-colors disabled:opacity-50"
          style={{
            background: enabled ? palette.accent : palette.tile,
            borderColor: enabled ? palette.accent : palette.border,
          }}
        >
          <span
            aria-hidden="true"
            className="inline-block h-4 w-4 rounded-full bg-white shadow transition-transform"
            style={{ transform: enabled ? 'translateX(22px)' : 'translateX(3px)' }}
          />
        </button>
      </div>

      <label className="block min-w-0 space-y-1">
        <span className="text-xs font-medium" style={{ color: palette.sub }}>
          供应商
        </span>
        <select
          aria-label="供应商"
          value={provider}
          disabled={!editable}
          onChange={(event) => {
            if (!editable) return
            chooseProvider(asProvider(event.target.value))
          }}
          className={`${inputClass} disabled:opacity-60`}
        >
          {LLM_PROVIDER_GROUPS.map((group) => (
            <optgroup key={group.label} label={group.label}>
              {group.providers.map((id) => (
                <option key={id} value={id}>
                  {LLM_PRESETS[id].label}
                </option>
              ))}
            </optgroup>
          ))}
        </select>
      </label>

      <label className="block min-w-0 space-y-1">
        <span className="text-xs font-medium" style={{ color: palette.sub }}>
          Base URL
        </span>
        <input
          aria-label="Base URL"
          value={baseUrl}
          disabled={!editable}
          onChange={(event) => {
            if (!editable) return
            setBaseUrl(event.target.value)
            setTestResult(null)
            clearModels()
            resetStatus()
          }}
          placeholder={preset.baseUrl || 'https://gateway.example.com/v1'}
          spellCheck={false}
          className={`${inputClass} font-mono disabled:opacity-60`}
        />
        <span className="block text-xs" style={{ color: palette.sub }}>
          切换供应商会自动填入预设地址，可手动修改；仅支持 http / https。
        </span>
      </label>

      <label className="block min-w-0 space-y-1">
        <span className="flex flex-wrap items-center justify-between gap-2 text-xs">
          <span className="font-medium" style={{ color: palette.sub }}>
            API Key
          </span>
          <span style={{ color: keyConfigured ? 'var(--mt-ok)' : palette.muted }}>
            {keyStatus}
          </span>
        </span>
        <input
          aria-label="API Key"
          type="password"
          autoComplete="new-password"
          value={apiKey}
          disabled={!editable}
          onChange={(event) => {
            if (!editable) return
            setApiKey(event.target.value)
            setTestResult(null)
            resetStatus()
          }}
          placeholder={
            keyConfigured ? `留空表示保持现有 Key 不变（${masked}）` : '请输入 API Key'
          }
          className={`${inputClass} font-mono disabled:opacity-60`}
        />
        <span className="block text-xs" style={{ color: palette.sub }}>
          Key 只加密保存在服务器端，不会回传给浏览器，也不会写入日志；留空保存表示保持现有 Key 不变。
        </span>
      </label>

      <div className="block min-w-0 space-y-1">
        <span className="text-xs font-medium" style={{ color: palette.sub }}>
          模型
        </span>
        <div className="flex items-stretch gap-2">
          <input
            aria-label="模型"
            value={model}
            disabled={!editable}
            onChange={(event) => {
              if (!editable) return
              setModel(event.target.value)
              setTestResult(null)
              resetStatus()
            }}
            placeholder={preset.model || preset.modelPlaceholder || '例如 gpt-4o-mini'}
            className={`${inputClass} flex-1 disabled:opacity-60`}
          />
          <button
            type="button"
            aria-label="获取可用模型"
            onClick={() => void fetchModels()}
            disabled={!editable || modelsLoading || status === 'saving'}
            title={!editable ? '仅实例管理员可修改' : undefined}
            className="inline-flex h-9 shrink-0 items-center gap-1.5 rounded-xl border border-line px-3 text-xs font-semibold disabled:opacity-50"
            style={{ background: palette.card, color: palette.ink }}
          >
            <Icon name={modelsLoading ? 'loader' : 'refresh'} size={14} />
            <span>{modelsLoading ? '获取中…' : '获取可用模型'}</span>
          </button>
        </div>
        <span
          className="block text-xs leading-relaxed"
          style={{ color: palette.sub }}
          data-testid="model-hint"
        >
          点击「获取可用模型」拉取当前 Key/套餐实际可用的模型；也可手动填写。
        </span>
        {modelsError ? (
          <span
            className="block text-xs leading-relaxed"
            role="alert"
            data-testid="model-error"
            style={{ color: 'var(--mt-crit)' }}
          >
            {modelsError}
          </span>
        ) : null}
        {!modelsError && modelOptions !== null && modelOptions.length === 0 && modelsMessage ? (
          <span
            className="block text-xs leading-relaxed"
            data-testid="model-empty"
            style={{ color: palette.sub }}
          >
            {modelsMessage}
          </span>
        ) : null}
        {modelOptions !== null && modelOptions.length > 0 && modelsOpen ? (
          <div
            className="rounded-xl border border-line p-2 shadow-lg"
            data-testid="model-options"
            style={{ background: palette.card }}
          >
            <input
              aria-label="搜索模型"
              value={modelsQuery}
              disabled={!editable}
              onChange={(event) => {
                if (!editable) return
                setModelsQuery(event.target.value)
              }}
              placeholder="搜索模型…"
              className={`${inputClass} disabled:opacity-60`}
            />
            <ul
              role="listbox"
              aria-label="可用模型列表"
              className="mt-2 max-h-56 space-y-0.5 overflow-auto"
            >
              {filteredModels.map((name) => (
                <li key={name}>
                  <button
                    type="button"
                    role="option"
                    aria-selected={model === name}
                    aria-label={`选择模型 ${name}`}
                    disabled={!editable}
                    onClick={() => {
                      if (!editable) return
                      chooseModel(name)
                    }}
                    className="flex w-full items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-left font-mono text-xs disabled:opacity-50"
                    style={{
                      background: model === name ? palette.tile : 'transparent',
                      color: palette.ink,
                    }}
                  >
                    <span className="truncate">{name}</span>
                    {model === name ? <Icon name="check" size={13} active /> : null}
                  </button>
                </li>
              ))}
            </ul>
            {filteredModels.length === 0 ? (
              <p className="mt-2 px-1 text-xs" style={{ color: palette.sub }}>
                没有匹配的模型
              </p>
            ) : null}
          </div>
        ) : null}
        {preset.note ? (
          <span
            className="block text-xs leading-relaxed"
            style={{ color: palette.sub }}
            data-testid="model-note"
          >
            {preset.note}
          </span>
        ) : null}
      </div>

      <label className="block min-w-0 space-y-1">
        <span className="text-xs font-medium" style={{ color: palette.sub }}>
          分析刷新间隔
        </span>
        <select
          aria-label="分析刷新间隔"
          value={cacheTtlMinutes}
          disabled={!editable}
          onChange={(event) => {
            if (!editable) return
            setCacheTtlMinutes(Number(event.target.value))
            resetStatus()
          }}
          className={`${inputClass} disabled:opacity-60`}
        >
          {LLM_CACHE_TTL_OPTIONS.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
        <span className="block text-xs leading-relaxed" style={{ color: palette.sub }}>
          自动刷新间隔到期后，趋势页会重新生成分析；「手动」表示只有点击 AI 分析面板的「刷新」才重新生成。保存设置会清空当前缓存。
        </span>
      </label>

      <div className="rounded-xl border border-line p-3 text-xs" style={{ background: palette.tile }}>
        <div className="flex items-center gap-1.5 font-semibold" style={{ color: palette.ink }}>
          <Icon name="shield" size={14} active />
          <span>隐私提示</span>
        </div>
        <p className="mt-1 leading-relaxed" style={{ color: palette.sub }}>
          分析所需的聚合数据（账户名、供应商、指标与窗口统计）会发送到你所选的模型服务，请据此选择供应商；对隐私敏感时建议使用本机或内网 Ollama。原始采样点、凭据密文和 Cookie 不会发送。
        </p>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2 border-t border-line pt-3">
        <div className="min-w-0 text-xs" role="status">
          {testResult ? (
            <span style={{ color: testResult.ok ? 'var(--mt-ok)' : 'var(--mt-crit)' }}>
              {testResult.ok ? '连接成功：' : '连接失败：'}
              {testResult.message}
            </span>
          ) : statusText ? (
            <span style={{ color: status === 'error' ? 'var(--mt-crit)' : 'var(--mt-ok)' }}>
              {statusText}
            </span>
          ) : (
            <span style={{ color: palette.muted }}>测试连接不会保存配置。</span>
          )}
        </div>
        <div className="flex shrink-0 items-center gap-2">
          <button
            type="button"
            onClick={() => void test()}
            disabled={!editable || testing || status === 'saving'}
            title={!editable ? '仅实例管理员可修改' : undefined}
            className="inline-flex h-9 items-center gap-1.5 rounded-xl border border-line px-3.5 text-xs font-semibold disabled:opacity-50"
            style={{ background: palette.card, color: palette.ink }}
          >
            <Icon name="link" size={14} />
            <span>{testing ? '测试中…' : '测试连接'}</span>
          </button>
          <button
            type="button"
            onClick={() => void save()}
            disabled={!editable || status === 'saving' || testing}
            title={!editable ? '仅实例管理员可修改' : undefined}
            className="inline-flex h-9 items-center rounded-xl px-4 text-xs font-semibold disabled:opacity-50"
            style={{ background: palette.accent, color: palette.accentFg }}
          >
            {status === 'saving' ? '保存中…' : '保存 AI 配置'}
          </button>
        </div>
      </div>
    </div>
  )
}
