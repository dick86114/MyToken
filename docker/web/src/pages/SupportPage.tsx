const GITHUB_URL = 'https://github.com/dick86114/MyToken'
const QR_IMAGE_SRC = '/donation-qr-code.png'

function HeartGlyph({ size }: { size: number }) {
  return (
    <svg
      aria-hidden="true"
      width={size}
      height={size}
      viewBox="0 0 20 20"
      fill="currentColor"
      className="block"
    >
      <path d="M17.5 6.875c0-2.071-1.749-3.75-3.907-3.75-1.613 0-2.997.938-3.593 2.277-.596-1.339-1.981-2.277-3.594-2.277C4.249 3.125 2.5 4.804 2.5 6.875c0 6.017 7.5 10 7.5 10s7.5-3.983 7.5-10Z" />
    </svg>
  )
}

function StarGlyph({ size }: { size: number }) {
  return (
    <svg
      aria-hidden="true"
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="currentColor"
      className="block"
    >
      <path d="M12 17.27 18.18 21l-1.64-7.03L22 9.24l-7.19-.61L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21z" />
    </svg>
  )
}

/**
 * 支持页：仿 macOS 设置「支持」页，只展示静态微信赞赏二维码、GitHub 点星入口与页脚。
 * 页面不发起网络请求、不接支付 SDK、不埋点；GitHub 链接仅在用户点击时于新标签打开。
 */
export function SupportPage() {
  return (
    <div className="h-full overflow-y-auto" data-testid="support-page">
      <div className="mx-auto flex w-full max-w-[560px] flex-col items-center px-5 pb-8 pt-5 text-center md:px-7 md:pt-6">
        <div
          aria-hidden="true"
          className="support-badge shrink-0"
          data-testid="support-badge"
        >
          <HeartGlyph size={44} />
        </div>

        <h2
          className="mt-[22px] text-[25px] font-bold leading-[1.2] tracking-[-0.02em]"
          style={{ color: 'var(--mt-support-title)' }}
        >
          帮助 MyToken 继续成长
        </h2>

        <p
          className="mt-3 max-w-[520px] text-sm leading-relaxed"
          style={{ color: 'var(--mt-support-body)' }}
        >
          MyToken完全免费，在本地运行，没有广告。如果它帮到了你，欢迎扫码赞赏支持它的开发。
        </p>

        <figure className="mt-[26px] flex flex-col items-center gap-2.5">
          <div className="support-qr-card" data-testid="support-qr-card">
            <img
              src={QR_IMAGE_SRC}
              width={200}
              height={200}
              alt="微信赞赏二维码"
              title="微信扫一扫识别赞赏码"
              className="block aspect-square h-auto w-[200px] max-w-full rounded-[14px] object-contain"
            />
          </div>
          <figcaption
            className="text-xs font-medium"
            style={{ color: 'var(--mt-support-secondary)' }}
          >
            微信扫码赞赏
          </figcaption>
        </figure>

        <div
          className="surface-card support-star-card mt-7 w-full max-w-[500px] rounded-[18px] border p-5"
          data-testid="support-star-card"
        >
          <div className="flex items-start gap-3.5 text-left">
            <span
              aria-hidden="true"
              className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-full"
              style={{
                background: 'var(--mt-support-star-bg)',
                color: 'var(--mt-support-star-fg)',
              }}
            >
              <StarGlyph size={20} />
            </span>
            <p
              className="min-w-0 flex-1 text-sm font-semibold leading-relaxed"
              style={{ color: 'var(--mt-support-title)' }}
            >
              在 GitHub 点一颗星能让更多人发现MyToken，也会切实帮助它继续发展。
            </p>
          </div>
          <div className="mt-4 flex justify-center">
            <a
              href={GITHUB_URL}
              target="_blank"
              rel="noopener noreferrer"
              className="support-star-button"
            >
              在 GitHub 为 MyToken 点星
            </a>
          </div>
        </div>

        <p
          className="mt-[26px] flex items-center justify-center gap-1.5 text-[13px] leading-none"
          style={{ color: 'var(--mt-support-secondary)' }}
          aria-label="谢谢你的到来。"
        >
          <span>谢谢你的到来。</span>
          <span
            aria-hidden="true"
            className="text-xs leading-none"
            style={{ color: 'var(--mt-support-footer-heart)' }}
          >
            ♥
          </span>
        </p>
      </div>
    </div>
  )
}
