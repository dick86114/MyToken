import { ApiError } from '../api/errors'

export function describeApiError(error: unknown): string {
  if (error instanceof ApiError) {
    const code = error.code ?? ''
    if (code === 'username_required') return '服务端已启用多账号，请填写用户名'
    if (code === 'account_disabled') return '账号已被禁用，请联系实例管理员'
    if (code === 'forbidden') return '当前角色无权执行该操作'
    if (code === 'username_taken') return '用户名已被占用'
    if (code === 'invalid_username') return '用户名需为 3–32 位字母、数字、点、下划线或连字符'
    if (code === 'user_not_found') return '未找到该用户名对应的账号'
    if (code === 'already_member') return '该用户已是当前空间成员'
    if (code === 'member_not_found') return '该用户不是当前空间成员'
    if (code === 'last_owner') return '不能移除或降级最后一个空间所有者'
    if (code === 'invalid_role') return '角色无效'
    if (code === 'workspace_not_found') return '无权访问该空间'
    if (code === 'invalid_operation') {
      const message = error.message.toLowerCase()
      if (message.includes('self') || message.includes('current user') || message.includes('own')) {
        return '不能禁用或降级当前登录的账号'
      }
      if (message.includes('last') && message.includes('admin')) {
        return '至少保留一个实例管理员'
      }
      return error.message ? `操作不被允许：${error.message}` : '该操作不被允许'
    }
    if (error.status === 401 || code === 'invalid_credentials' || code === 'bad_password') {
      return '密码不正确'
    }
    if (code === 'empty_password' || code === 'password_required') return '请输入密码'
    if (code === 'password_too_short') return '密码至少 8 个字符'
    if (code === 'weak_password') {
      if (error.message.includes('different from the current')) return '新密码不能与当前密码相同'
      if (error.message.includes('at least')) return '密码至少 8 个字符'
      if (error.message.includes('at most')) return '密码最多 72 字节'
      return '新密码不符合要求'
    }
    if (code === 'password_mismatch') return '两次输入的密码不一致'
    if (code === 'setup_required') return '请先初始化管理密码'
    if (code === 'already_initialized') return '管理密码已初始化'
    if (error.status === 429 || code === 'locked' || code === 'too_many_attempts') {
      const seconds = error.retryAfterSeconds
      if (!seconds) return '尝试过多，请稍后再试'
      if (seconds < 60) return `尝试过多，请 ${Math.max(1, Math.ceil(seconds))} 秒后再试`
      return `尝试过多，请 ${Math.ceil(seconds / 60)} 分钟后再试`
    }
    if (code === 'cooldown_active') return '刷新冷却中'
    if (code === 'unsupported_schema' || code === 'unsupported_schema_version') {
      return '仅支持 ConfigurationBackupV1'
    }
    if (code === 'duplicate_credential_id' || code === 'duplicate_id') return '备份中存在重复凭证 ID'
    if (code === 'no_credentials') return '备份中没有凭证'
    if (code === 'backup_too_large') return '备份文件过大'
    if (code === 'invalid_mode') return '导入模式无效'
    if (code === 'embed_disabled') return '公开嵌入未启用'
    if (code === 'invalid_embed_policy') return error.message || '嵌入安全策略参数无效'
    if (code === 'invalid_reorder') return '凭证排序列表不完整或已过期，请刷新后重试'
    // Selection advice request validation keeps a readable backend message when
    // present, otherwise falls back to a client-side explanation.
    if (code === 'request_too_large' || code === 'invalid_request' || code === 'invalid_json') {
      const hasReadable = !/^HTTP \d+$/.test(error.message)
      if (hasReadable && error.message) return error.message
      if (code === 'request_too_large') return '请求内容过大，请缩小范围后重试'
      if (code === 'invalid_request') return '请求参数无效，请检查后重试'
      return '请求格式无效'
    }
    // AI analysis failures carry a specific, already-sanitized reason from the
    // backend (invalid model, bad key, rate limit, unreachable, bad response,
    // or generic upstream failure). Never replace it with the 5xx fallback.
    if (code.startsWith('llm_')) {
      return error.message || 'AI 分析服务暂时不可用，请稍后重试'
    }
    if (code === 'not_found' && /token/i.test(error.message)) return 'Token 不存在或已删除'
    if (error.status === 403) return '当前角色无权执行该操作'
    if (error.status === 404) return '服务尚未提供该接口'
    if (error.status >= 500) return '服务暂时不可用'
    return error.message || '请求失败'
  }
  if (error instanceof TypeError) return '无法连接服务'
  if (error instanceof Error && error.message) return error.message
  return '请求失败'
}
