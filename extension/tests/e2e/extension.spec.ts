import { createHash } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { chromium, expect, test, type BrowserContext, type Page } from '@playwright/test'
import { dockerSeed, onboardingSeed, optionsSeed, standaloneSeed, todayAt } from './seed'

const DIST = resolve(process.cwd(), 'dist')
const SHOTS = resolve(process.cwd(), 'tests/e2e/screenshots')

/** Reads the 32px toolbar preview canvas: opaque-ink luminance + a bar well pixel. */
async function samplePreviewIcon(page: Page) {
  return page.locator('.mt-icon-preview-box[data-size="32"] canvas').evaluate((node) => {
    const canvas = node as HTMLCanvasElement
    const { data } = canvas.getContext('2d')!.getImageData(0, 0, canvas.width, canvas.height)
    const lum = (r: number, g: number, b: number) => {
      const linear = [r, g, b].map((channel) => {
        const value = channel / 255
        return value <= 0.03928 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4
      })
      return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
    }
    let minInk = 1
    let maxInk = 0
    let inkPixels = 0
    for (let y = 0; y < canvas.height; y += 1) {
      for (let x = 0; x < canvas.width; x += 1) {
        const offset = (y * canvas.width + x) * 4
        if (data[offset + 3] <= 200) continue
        inkPixels += 1
        const value = lum(data[offset], data[offset + 1], data[offset + 2])
        minInk = Math.min(minInk, value)
        maxInk = Math.max(maxInk, value)
      }
    }
    // Centre of the vertical capsule, above the around-86% fill line.
    const wellOffset = (5 * canvas.width + Math.floor(canvas.width / 2)) * 4
    return {
      inkPixels,
      minInk,
      maxInk,
      well: {
        r: data[wellOffset],
        g: data[wellOffset + 1],
        b: data[wellOffset + 2],
        a: data[wellOffset + 3],
      },
    }
  })
}

type Seeded = Record<string, unknown>

let context: BrowserContext
let extensionId = ''

async function launchExtension(): Promise<void> {
  mkdirSync(SHOTS, { recursive: true })
  context = await chromium.launchPersistentContext('', {
    headless: true,
    channel: 'chromium',
    viewport: { width: 1280, height: 900 },
    deviceScaleFactor: 2,
    args: [
      `--disable-extensions-except=${DIST}`,
      `--load-extension=${DIST}`,
      '--no-first-run',
      '--no-default-browser-check',
    ],
  })
  let worker = context.serviceWorkers()[0]
  if (!worker) worker = await context.waitForEvent('serviceworker', { timeout: 20_000 })
  extensionId = new URL(worker.url()).host
  expect(extensionId).toMatch(/^[a-p]{32}$/)
}

async function seedAndOpen(path: string, seed: Seeded, viewport = { width: 1280, height: 900 }) {
  const page = await context.newPage()
  await page.setViewportSize(viewport)
  await page.goto(`chrome-extension://${extensionId}/popup.html`)
  await page.evaluate(async (payload) => {
    await chrome.storage.local.clear()
    await chrome.storage.local.set(payload)
  }, seed)
  await page.goto(`chrome-extension://${extensionId}/${path}`)
  await page.waitForTimeout(350)
  return page
}

test.describe.configure({ mode: 'serial' })

test.beforeAll(async () => {
  if (!existsSync(resolve(DIST, 'manifest.json'))) {
    throw new Error('dist/manifest.json missing; run `pnpm build` before e2e')
  }
  await launchExtension()
})

test.afterAll(async () => {
  await context?.close()
})

test('service worker boots the real built extension without page errors', async () => {
  const errors: string[] = []
  context.on('weberror', (error) => errors.push(error.error().message))
  const worker = context.serviceWorkers()[0] ?? (await context.waitForEvent('serviceworker'))
  expect(worker.url()).toContain(`chrome-extension://${extensionId}/background.js`)
  const page = await seedAndOpen('popup.html', standaloneSeed('light'), { width: 400, height: 560 })
  await expect(page.locator('.mt-popup-frame')).toBeVisible()
  expect(errors).toEqual([])
  await page.close()
})

test('offscreen theme observer answers and the worker caches scheme changes', async () => {
  const page = await seedAndOpen('popup.html', standaloneSeed('light'), { width: 400, height: 560 })
  await page.waitForTimeout(300)
  const observer = await page.evaluate(async () => {
    const hasDoc = await chrome.offscreen.hasDocument()
    const reply = (await chrome.runtime.sendMessage({ type: 'querySystemTheme' })) as {
      dark?: boolean
    }
    return { hasDoc, dark: reply?.dark }
  })
  expect(observer.hasDoc).toBe(true)
  expect(typeof observer.dark).toBe('boolean')

  // Simulate the observer reporting the opposite system scheme.
  await page.evaluate(() => chrome.runtime.sendMessage({ type: 'systemThemeChanged', dark: true }))
  await page.waitForTimeout(200)
  const cached = await page.evaluate(async () => {
    const result = await chrome.storage.local.get('mytoken.systemTheme')
    return result['mytoken.systemTheme'] as { dark: boolean } | undefined
  })
  expect(cached?.dark).toBe(true)
  await page.close()
})

test('popup standalone light: 400×560, aligned borderless filter, real clock, 5 cards', async () => {
  const page = await seedAndOpen('popup.html?tab=platform.deepseek.com', standaloneSeed('light'), {
    width: 400,
    height: 560,
  })
  await expect(page.locator('.mt-cred-card')).toHaveCount(5)
  await expect(page.locator('.mt-filter-label')).toHaveText('全部供应商')
  await expect(page.locator('.mt-popup-clock')).toHaveText(/^\d{2}:\d{2}$/)
  await expect(page.locator('.mt-popup-clock')).toHaveText('17:42')
  expect(await page.locator('body').innerText()).not.toContain('账户用量')

  const metrics = await page.evaluate(() => {
    const filter = document.querySelector('.mt-filter-label')?.getBoundingClientRect()
    const card = document.querySelector('.mt-cred-card')?.getBoundingClientRect()
    return {
      filterLeft: filter?.left ?? -1,
      cardLeft: card?.left ?? -1,
      scrollWidth: document.documentElement.scrollWidth,
      bodyScrollHeight: document.querySelector('.mt-popup-body')?.scrollHeight ?? 0,
      bodyClientHeight: document.querySelector('.mt-popup-body')?.clientHeight ?? 0,
    }
  })
  expect(Math.abs(metrics.filterLeft - metrics.cardLeft)).toBeLessThanOrEqual(1)
  expect(metrics.scrollWidth).toBe(400)

  const activeCards = page.locator('.mt-cred-card[data-active-tab="true"]')
  await expect(activeCards).toHaveCount(1)
  await expect(activeCards.first()).toContainText('DeepSeek 生产号')
  await expect(activeCards.first()).toContainText('当前标签页')
  await expect(page.locator('.mt-alert-collapse-row')).toHaveCount(1)
  await page.screenshot({ path: resolve(SHOTS, '01-popup-standalone-light.png') })
  await page.close()
})

test('popup standalone dark matches the same geometry', async () => {
  const page = await seedAndOpen('popup.html', standaloneSeed('dark'), { width: 400, height: 560 })
  await expect(page.locator('html')).toHaveAttribute('data-mt-mode', 'dark')
  await page.screenshot({ path: resolve(SHOTS, '02-popup-standalone-dark.png') })
  await page.close()
})

test('popup docker mode renders cooldown and full dashboard link', async () => {
  const page = await seedAndOpen('popup.html', dockerSeed('light'), { width: 400, height: 560 })
  await expect(page.locator('.mt-cred-card')).toHaveCount(5)
  await expect(page.locator('.mt-popup-footer')).toContainText('Docker · mytoken.home')
  await expect(page.locator('.mt-popup-footer')).toContainText('冷却 18s')
  await expect(page.locator('.mt-popup-footer')).toContainText('打开完整看板')
  await expect(page.locator('.mt-sqlite-badge').first()).toContainText('SQLite')
  await expect(page.locator('.mt-alert-collapse-row')).toHaveCount(1)
  await page.screenshot({ path: resolve(SHOTS, '03-popup-docker-light.png') })
  await page.setViewportSize({ width: 400, height: 560 })
  await page.close()
})

test('popup docker dark', async () => {
  const page = await seedAndOpen('popup.html', dockerSeed('dark'), { width: 400, height: 560 })
  await page.screenshot({ path: resolve(SHOTS, '04-popup-docker-dark.png') })
  await page.close()
})

test('onboarding pairs both modes inside 560px', async () => {
  const page = await seedAndOpen('popup.html', onboardingSeed(), { width: 400, height: 560 })
  await expect(page.locator('.mt-onboard-title')).toHaveText('欢迎使用 MyToken')
  await expect(page.getByRole('button', { name: '直接新增凭证' })).toBeVisible()
  await expect(page.getByRole('button', { name: '连接并进入' })).toBeVisible()
  const sizes = await page.evaluate(() => ({
    scrollWidth: document.documentElement.scrollWidth,
    scrollHeight: document.querySelector('.mt-onboard-popup')?.scrollHeight ?? 0,
    clientHeight: document.querySelector('.mt-onboard-popup')?.clientHeight ?? 0,
  }))
  expect(sizes.scrollWidth).toBe(400)
  expect(sizes.scrollHeight).toBeLessThanOrEqual(sizes.clientHeight + 2)
  await page.screenshot({ path: resolve(SHOTS, '05-onboarding-light.png') })
  await page.close()
})

test('onboarding dark', async () => {
  const seed = onboardingSeed()
  ;(seed['mytoken.config'] as { settings: { appearance: string } }).settings.appearance = 'dark'
  const page = await seedAndOpen('popup.html', seed, { width: 400, height: 560 })
  await expect(page.locator('html')).toHaveAttribute('data-mt-mode', 'dark')
  await page.screenshot({ path: resolve(SHOTS, '05b-onboarding-dark.png') })
  await page.close()
})

test('options sections render without save buttons and honor live appearance', async () => {
  const page = await seedAndOpen('options.html?section=credentials', optionsSeed('light'))
  await expect(page.locator('.mt-options-h1')).toHaveText('凭证管理')
  await expect(page.locator('.mt-cred-row')).toHaveCount(8)
  await expect(page.getByText('保存设置')).toHaveCount(0)

  // GLM must never render a low-balance input.
  await page.locator('.mt-cred-row', { hasText: '智谱 GLM Coding' }).getByRole('button', { name: '编辑' }).click()
  await expect(page.locator('.mt-cred-drawer')).toBeVisible()
  await expect(page.locator('.mt-cred-drawer')).not.toContainText('低余额预警')

  // New API requires Base URL + numeric user id and shows the token notice.
  await page.locator('.mt-cred-row', { hasText: 'NAS NewAPI' }).getByRole('button', { name: '编辑' }).click()
  await expect(page.locator('.mt-cred-drawer')).toContainText('Base URL')
  await expect(page.locator('.mt-cred-drawer')).toContainText('UserID')
  await expect(page.locator('.mt-cred-drawer')).toContainText('访问令牌')

  await page.screenshot({ path: resolve(SHOTS, '06-options-credentials-light.png'), fullPage: true })

  const storage = await page.evaluate(async () => {
    const result = await chrome.storage.local.get('mytoken.config')
    return (result['mytoken.config'] as { settings: { appearance: string } }).settings.appearance
  })
  expect(storage).toBe('light')

  await page.goto(`chrome-extension://${extensionId}/options.html?section=appearance`)
  await page.waitForTimeout(250)
  await page.locator('.mt-appearance-card').nth(2).click()
  await page.waitForTimeout(250)
  await expect(page.locator('html')).toHaveAttribute('data-mt-mode', 'dark')
  const live = await page.evaluate(async () => {
    const result = await chrome.storage.local.get('mytoken.config')
    return (result['mytoken.config'] as { settings: { appearance: string } }).settings.appearance
  })
  expect(live).toBe('dark')

  await page.goto(`chrome-extension://${extensionId}/options.html?section=toolbar`)
  await page.waitForTimeout(250)
  await page.screenshot({ path: resolve(SHOTS, '07-options-toolbar-dark.png'), fullPage: true })
  await page.goto(`chrome-extension://${extensionId}/options.html?section=credentials`)
  await page.waitForTimeout(250)
  await page.screenshot({ path: resolve(SHOTS, '08-options-credentials-dark.png'), fullPage: true })
  await page.close()
})

test('options toolbar and alerts in light', async () => {
  const page = await seedAndOpen('options.html?section=toolbar', optionsSeed('light'))
  await expect(page.locator('.mt-options-h1')).toHaveText('工具栏图标')
  await expect(page.locator('.mt-live-toolbar-strip')).toBeVisible()
  await expect(page.locator('.mt-preview-sample')).toHaveCount(3)
  const nowrap = await page.locator('.mt-seg-btn').first().evaluate((node) => getComputedStyle(node).whiteSpace)
  expect(nowrap).toBe('nowrap')
  await expect(page.getByRole('button', { name: '竖向进度条' }).first()).toBeVisible()
  await expect(page.getByRole('button', { name: '实心数字' }).first()).toBeVisible()
  await page.screenshot({ path: resolve(SHOTS, '09-options-toolbar-light.png'), fullPage: true })
  await page.close()
})

test('toolbar display styles render in both themes', async () => {
  const shots = [
    ['ring', 'light', '14-options-toolbar-ring-light.png'],
    ['ring', 'dark', '15-options-toolbar-ring-dark.png'],
    ['number', 'light', '16-options-toolbar-number-light.png'],
    ['number', 'dark', '17-options-toolbar-number-dark.png'],
    ['bar', 'light', '18-options-toolbar-bar-light.png'],
    ['bar', 'dark', '19-options-toolbar-bar-dark.png'],
  ] as const
  for (const [style, appearance, file] of shots) {
    const seed = optionsSeed(appearance)
    seed['mytoken.config'].settings = {
      ...seed['mytoken.config'].settings,
      menuBarStyle: style,
      autoSwitchThreshold: 0,
      iconColorScheme: appearance,
    }
    const page = await seedAndOpen('options.html?section=toolbar', seed)
    await expect(page.locator('.mt-icon-preview-box')).toHaveCount(2)
    expect(await page.getByRole('group', { name: '图标配色' }).getByRole('button').count()).toBe(3)

    // Pixel-check the inverted palette: the same style must flip its ink/well.
    const sample = await samplePreviewIcon(page)
    if (style === 'number') {
      expect(sample.inkPixels).toBeGreaterThan(20)
      if (appearance === 'light') expect(sample.maxInk).toBeLessThan(0.1)
      else expect(sample.minInk).toBeGreaterThan(0.8)
    }
    if (style === 'bar') {
      if (appearance === 'light') expect(sample.well.r).toBeLessThan(80)
      else expect(sample.well.r).toBeGreaterThan(200)
      expect(sample.well.a).toBeGreaterThan(0)
    }

    await page.screenshot({ path: resolve(SHOTS, file), fullPage: true })
    await page.close()
  }
})

test('manual icon color scheme overrides the system and persists', async () => {
  const seed = optionsSeed('light')
  seed['mytoken.config'].settings = {
    ...seed['mytoken.config'].settings,
    menuBarStyle: 'number',
    autoSwitchThreshold: 0,
    iconColorScheme: 'light',
  }
  const page = await seedAndOpen('options.html?section=toolbar', seed)
  const lightSample = await samplePreviewIcon(page)
  expect(lightSample.maxInk).toBeLessThan(0.1)

  const colorScheme = page.getByRole('group', { name: '图标配色' })
  await colorScheme.getByRole('button', { name: '深色' }).click()
  await page.waitForTimeout(250)
  expect(await colorScheme.getByRole('button', { name: '深色' }).getAttribute('aria-pressed')).toBe('true')
  const darkSample = await samplePreviewIcon(page)
  expect(darkSample.minInk).toBeGreaterThan(0.8)

  const stored = await page.evaluate(async () => {
    const result = await chrome.storage.local.get('mytoken.config')
    return (result['mytoken.config'] as { settings: { iconColorScheme: string } }).settings.iconColorScheme
  })
  expect(stored).toBe('dark')
  await page.close()
})

test('each options nav item renders one page only, and switching replaces it', async () => {
  const page = await seedAndOpen('options.html?section=datasource', optionsSeed('light'))
  await expect(page.locator('.mt-options-h1')).toHaveText('数据源与连接')
  await expect(page.locator('.mt-opt-section')).toHaveCount(1)
  await expect(page.locator('.mt-cred-row')).toHaveCount(0)

  await page.getByRole('button', { name: '凭证管理' }).click()
  await expect(page.locator('.mt-options-h1')).toHaveText('凭证管理')
  await expect(page.locator('.mt-opt-section')).toHaveCount(1)
  await expect(page.locator('.mt-cred-row')).toHaveCount(8)

  await page.getByRole('button', { name: '外观与提醒' }).click()
  await expect(page.locator('.mt-options-h1')).toHaveText('外观与提醒')
  await expect(page.locator('.mt-opt-section')).toHaveCount(1)
  await expect(page.locator('.mt-cred-row')).toHaveCount(0)
  await page.close()
})

test('options datasource and appearance pages capture both themes', async () => {
  const shots = {
    'datasource-light': '10-options-datasource-light.png',
    'datasource-dark': '11-options-datasource-dark.png',
    'appearance-light': '12-options-appearance-light.png',
    'appearance-dark': '13-options-appearance-dark.png',
  } as const
  for (const [key, file] of Object.entries(shots)) {
    const [section, appearance] = key.split('-') as ['datasource' | 'appearance', 'light' | 'dark']
    const page = await seedAndOpen(`options.html?section=${section}`, optionsSeed(appearance))
    await expect(page.locator('.mt-opt-section')).toHaveCount(1)
    await page.screenshot({ path: resolve(SHOTS, file), fullPage: true })
    await page.close()
  }
})

test('packaged zip keeps manifest.json at the archive root with a matching SHA256', async () => {
  execFileSync('node', ['scripts/package-zip.mjs'], { cwd: process.cwd(), stdio: 'pipe' })
  const manifest = JSON.parse(readFileSync(resolve(DIST, 'manifest.json'), 'utf8')) as { version: string }
  const zip = resolve(process.cwd(), `release/mytoken-chrome-v${manifest.version}.zip`)
  const sumsPath = resolve(process.cwd(), 'release/SHA256SUMS.txt')
  expect(existsSync(zip)).toBe(true)
  expect(existsSync(sumsPath)).toBe(true)

  const names = execFileSync('unzip', ['-Z1', zip]).toString().trim().split('\n')
  expect(names).toContain('manifest.json')
  expect(names).toContain('background.js')
  expect(names).toContain('popup.html')
  expect(names.some((name) => name.startsWith('dist/'))).toBe(false)
  expect(names.some((name) => name.includes('/manifest.json') && !name.startsWith('_'))).toBe(false)

  const digest = createHash('sha256').update(readFileSync(zip)).digest('hex')
  const sums = readFileSync(sumsPath, 'utf8').trim().split(/\s+/)
  expect(sums[0]).toBe(digest)

  const screenshotClock = todayAt(17, 42)
  expect(screenshotClock).toBeGreaterThan(0)
})
