import { describe, expect, it } from 'vitest'
import { ApiError } from '../api/errors'
import { describeApiError } from './errors'

describe('describeApiError multi-account and workspace mappings', () => {
  it('maps login and account error codes to readable Chinese messages', () => {
    expect(
      describeApiError(new ApiError(400, 'username required', { code: 'username_required' })),
    ).toBe('服务端已启用多账号，请填写用户名')
    expect(
      describeApiError(new ApiError(403, 'account disabled', { code: 'account_disabled' })),
    ).toBe('账号已被禁用，请联系实例管理员')
    expect(
      describeApiError(new ApiError(401, 'invalid password', { code: 'invalid_credentials' })),
    ).toBe('密码不正确')
    expect(describeApiError(new ApiError(403, 'forbidden', { code: 'forbidden' }))).toBe(
      '当前角色无权执行该操作',
    )
  })

  it('shows the Retry-After wait time for lockout responses', () => {
    expect(
      describeApiError(
        new ApiError(429, 'too many attempts', { code: 'locked', retryAfterSeconds: 45 }),
      ),
    ).toBe('尝试过多，请 45 秒后再试')
    expect(
      describeApiError(
        new ApiError(429, 'too many attempts', { code: 'locked', retryAfterSeconds: 120 }),
      ),
    ).toBe('尝试过多，请 2 分钟后再试')
    expect(describeApiError(new ApiError(429, 'too many attempts', { code: 'locked' }))).toBe(
      '尝试过多，请稍后再试',
    )
  })

  it('maps admin account errors', () => {
    expect(
      describeApiError(new ApiError(409, 'username taken', { code: 'username_taken' })),
    ).toBe('用户名已被占用')
    expect(
      describeApiError(new ApiError(400, 'invalid username', { code: 'invalid_username' })),
    ).toBe('用户名需为 3–32 位字母、数字、点、下划线或连字符')
    expect(
      describeApiError(new ApiError(400, 'cannot disable yourself', { code: 'invalid_operation' })),
    ).toBe('不能禁用或降级当前登录的账号')
    expect(
      describeApiError(
        new ApiError(400, 'cannot remove the last instance admin', { code: 'invalid_operation' }),
      ),
    ).toBe('至少保留一个实例管理员')
    expect(
      describeApiError(new ApiError(400, 'cannot disable own account', { code: 'invalid_operation' })),
    ).toBe('不能禁用或降级当前登录的账号')
  })

  it('maps workspace member errors', () => {
    expect(
      describeApiError(new ApiError(404, 'user not found', { code: 'user_not_found' })),
    ).toBe('未找到该用户名对应的账号')
    expect(
      describeApiError(new ApiError(409, 'already member', { code: 'already_member' })),
    ).toBe('该用户已是当前空间成员')
    expect(describeApiError(new ApiError(400, 'last owner', { code: 'last_owner' }))).toBe(
      '不能移除或降级最后一个空间所有者',
    )
    expect(
      describeApiError(new ApiError(404, 'workspace not found', { code: 'workspace_not_found' })),
    ).toBe('无权访问该空间')
  })
})
