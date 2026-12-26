# MyToken Chrome 扩展

MyToken Chrome 扩展（`extension/`）是 Manifest V3 扩展，在浏览器里复用与 macOS、Android、Docker
相同的供应商能力矩阵和用量语义，支持两种运行模式：

- **单机直连**：扩展后台直接请求供应商接口，凭证密钥只保存在本机浏览器。
- **Docker 伴侣**：连接自建 MyToken Docker 服务端，由服务端代取用量并缓存快照；也可与 Docker 服务端
  双向同步凭证。

支持 12 家供应商：Routin、DeepSeek、智谱 GLM、火山方舟、New API、Command Code、小米 MiMo、
OpenCode、阶跃星辰、MiniMax、OpenDesign、Grsai。

## 安装与更新

### 从 Release 安装（Chrome / Edge / Arc / Brave 开发者模式）

1. 从 [Releases](https://github.com/dick86114/MyToken/releases) 下载
   `mytoken-chrome-v<版本>.zip`（SHA-256 见同页 `SHA256SUMS.txt`）并解压；解压后的文件夹根部应直接包含
   `manifest.json`，不要多套一层目录。
2. 打开浏览器扩展管理页：Chrome 为 `chrome://extensions`，Edge 为 `edge://extensions`，Arc / Brave 同理。
3. 开启「开发者模式」，点击「加载已解压的扩展程序」，选择解压后的文件夹。
4. 点击工具栏的 MyToken 图标打开弹窗；首次使用会在引导页选择「单机直连」或「连接 Docker」。

更新时下载新 zip 并覆盖原来的解压目录，然后在扩展管理页点击该扩展的刷新（重新加载）按钮；
版本号来自 `manifest.json` 与 `package.json`，发布时由 `release-extension.yml` 同步写入。

### 从源码构建（开发者）

```bash
cd extension
pnpm install --frozen-lockfile
pnpm lint          # TypeScript 类型检查
pnpm test          # Vitest 单元与契约测试
pnpm build         # 生成 dist/、复制 manifest.json 并执行 finalize-dist 红线校验
pnpm exec playwright install chromium
pnpm e2e           # Playwright 端到端测试（真实加载 dist/ 扩展）
```

`pnpm build` 会先运行 `scripts/generate-icons.mjs` 与两次 Vite 构建（popup/options/offscreen 与 background），
再执行 `scripts/finalize-dist.mjs`。后者强制检查 V1 红线：`manifest_version` 必须为 3，版本号与
`package.json` 一致且为 SemVer，禁止 `side_panel`、`content_scripts`、`externally_connectable`、
未列入 allowlist 的 `web_accessible_resources`、`tabs` / `sidePanel` / `optional_permissions`，权限必须
等于白名单 `storage` / `alarms` / `notifications` / `activeTab` / `offscreen`，`host_permissions` 只能是
`https://`，`optional_host_permissions` 只能是 `https://<host>/*`、`https://*/*` 或 `http://*/*`，
新增的 `content_security_policy` 不得放宽 `script-src` / `default-src`，并要求每个供应商
`defaultBaseURL` 的 origin 被主机权限或可选权限覆盖。

## 权限说明

扩展的 `manifest.json` 权限保持最小化：

| 权限 | 用途 |
| --- | --- |
| `storage` | 在 `chrome.storage.local` 保存配置、加密后的密钥 envelope、快照、提醒状态与 Docker 缓存 |
| `alarms` | 按设置的刷新间隔（1 / 5 / 15 / 30 分钟等）定时刷新 |
| `notifications` | 用量告警与凭证失效提醒 |
| `activeTab` | 仅在用户点击扩展图标后读取当前标签页 URL，高亮「当前标签页」对应的供应商卡片 |
| `offscreen` | 创建 offscreen 文档观察 `prefers-color-scheme`，让工具栏图标随系统深浅色重绘 |
| `host_permissions` | 供应商默认站点的 HTTPS 访问（11 个 host 模式，覆盖 10 家供应商；Xiaomi 含 API 与 Token Plan 两个域名；StepFun 在可选权限中） |
| `optional_host_permissions` | StepFun 默认站点 `https://api.stepfun.com/*`，以及自定义 Base URL / Docker / 服务器同步所需的 `http://*/*`、`https://*/*` |

- 扩展不声明 `content_scripts`、`externally_connectable`、`web_accessible_resources`、`tabs`、`sidePanel`；
  所有页面消息监听器都校验 `sender.id === chrome.runtime.id`，忽略非本扩展发送方的消息。
- StepFun 默认站点与在设置页填写的自定义 Base URL（例如 New API、GLM、Docker 地址、服务器同步地址）
  不会在安装时静默授予，而是在保存 / 测连 / 连接时通过 `chrome.permissions.request` 弹出浏览器授权提示，
  通过 `chrome.permissions.contains` 校验是否已授权；用户可拒绝，后台刷新缺少权限时会给出明确的重新授权指引。
- 填写 `http://`（Docker 连接、服务器同步、New API/GLM 自定义地址）时界面显示「连接未加密」警告，
  需要显式勾选确认后才能保存或连接；建议仅在可信局域网使用或改用 `https://`。

## 安全与隐私

- **本地加密存储**：所有凭证密钥、Docker Token 与服务器同步密码以 AES-256-GCM 加密后写入
  `chrome.storage.local`；WebCrypto 主密钥以 `extractable: false` 生成并保存在 IndexedDB，JavaScript
  无法读取密钥字节。扩展从不写入 `chrome.storage.sync`，密钥不会随浏览器账号同步。
- **日志与错误脱敏**：后台错误、快照错误与测连错误都经过统一脱敏；已知密钥按字面精确替换为掩码，再叠加
  Bearer / `sk-` / `plan-` / `tp-` / `mt_` 等模式清洗。供应商适配器返回的上游错误文案统一经
  `sanitizeMessage(raw, secret)` 截断并清洗后再展示。
- **备份**：
  - 「导出完整备份（含明文密钥）」生成 `ConfigurationBackupV1` 明文 JSON（含各凭证 secret），仅应保存在可信位置；
    导出前有二次确认。若某条凭证的密钥无法解密或缺失，该条会从完整备份中跳过并在界面明确告警（不写入空 secret）。
  - 「导出脱敏备份（不可导入）」把所有 secret 置空，仅用于核对，不应作为恢复来源。
  - 导入时，密钥为空的凭证不会写入，整份备份也不会因此被拒绝：预览会列出跳过的条目并计数；覆盖导入模式会
    保留本地同 ID 凭证及其已存密钥，避免脱敏/受损备份清空有效数据。
  - 覆盖导入只替换 `config.credentials` 对应的密钥，保留扩展的保留键（如 Docker 伴侣 Token `docker-token`）。
- **服务器同步导出校验**：从 Docker 服务端拉取的导出包必须是完整备份；若服务端返回空密钥条目，按
  `invalid_response` 拒绝而不是当作脱敏备份接受。
- **Docker / 服务器同步**：请求使用 `credentials: 'omit'` 或 `redirect: 'error'`，每次请求前校验 origin 权限，
  响应有超时与大小上限，错误文案不回显密码、用户名、密钥或响应体。
- **Docker 模式的扩展 Origin 白名单**：MyToken Docker 后端的同源写守卫默认拒绝任意浏览器扩展 Origin
  （与跨站请求同等 `403 forbidden`，且不受 `Sec-Fetch-Site` 取值影响），仓库 `manifest.json` 未固定扩展
  ID，无法在服务端预置默认 Origin。使用扩展 Docker 模式时，请在服务端设置
  `MYTOKEN_EXTENSION_ORIGINS=chrome-extension://<扩展 ID>`（多个完整 Origin 用英文逗号分隔；也支持
  `moz-extension://<UUID>`、`safari-web-extension://<ID>`）。扩展 ID 可在浏览器扩展管理页查看
  （Chrome 为 `chrome://extensions`）；以「加载已解压的扩展程序」方式安装时 ID 由解压路径派生，移动目录后
  ID 会变化，需要同步更新白名单。未配置白名单时，只读的 `GET /api/v1/summary` 不受影响（扩展仍可连接并显示
  Docker 看板），但扩展的刷新写请求 `POST /api/v1/refresh` 会收到 `403 forbidden`，需按「扩展管理页显示的
  ID」在服务端配置 `chrome-extension://<ID>` 后重试。

## 刷新、冷却与告警

- 自动刷新按设置间隔运行；单机模式的调度器对每个凭证独立并发（最多 4 路）并合并同一凭证的并发请求。
- 429 限流按 `2m → 5m → 15m → 30m` 退避（尊重 `Retry-After`），冷却期内自动刷新跳过该凭证；弹窗卡片会显示
  「429 冷却中」与剩余时间。
- 点击弹窗刷新按钮属于手动操作，会绕过 429 冷却立即重试，但仍会尊重已停用凭证与 401 自动暂停凭证；
  401 自动暂停需要用户修改凭证或重新测连恢复。
- Docker 模式的冷却剩余时间来自服务端刷新接口，底部状态栏与刷新按钮提示会显示倒计时。

## 开发与 CI

- 本地验证命令：`pnpm lint`、`pnpm test`、`pnpm build`、`pnpm exec playwright install chromium && pnpm e2e`。
- `.github/workflows/extension-ci.yml` 在 `extension/**`、`shared/**`、`docker/backend/testdata/**`
  或相关 workflow 变更时触发，包含：
  - `build` job：类型检查、Vitest 单元与契约测试、构建与 `finalize-dist` 红线校验、打包布局校验与 dev zip 上传。
  - `e2e` job：构建后安装 Playwright Chromium 并运行 `pnpm e2e`（15 个用例，覆盖真实扩展 service worker、
    offscreen 主题观察器、popup 明暗/几何、Docker 模式、onboarding、options 各分区、工具栏图标持久化、
    zip 根布局与 SHA-256），失败时上传 Playwright 诊断产物。
- 扩展测试读取 `docker/backend/testdata/provider-responses/**` 作为 12 家供应商响应的 canonical 夹具，
  因此该路径变更也会触发扩展 CI；`shared/provider-contracts` 变更同样触发扩展与官网 CI。
- 扩展自身不做 401/429 服务端鉴权，也不含任何云端中转；Docker 模式的鉴权与缓存由自建服务端负责。

## StepFun 授权手工验证（真实授权弹窗不纳入 Playwright 自动化）

Chrome 的真实 `chrome.permissions.request` 站点授权弹窗无法由 Playwright 驱动：headless Chromium 下请求会保持
pending（既不允许也不拒绝，无法点击弹窗），不能作为 CI 断言；因此 CI 只覆盖 `domain/permissions.ts` 的单测
（允许 / 拒绝 / 缺少权限 / 重试提示）与扩展构建红线，StepFun 站点权限的完整交互按以下步骤人工验证：

1. 加载构建后的 `extension/dist`（或 Release zip 解压目录），打开设置页「凭证管理」，新增 StepFun 凭证
   （选择「API 按量」或「Step Plan」；「API 按量」为默认计费方式），填写 API Key。
2. 点击「保存」或「测连」，确认浏览器弹出 `https://api.stepfun.com/*` 的站点访问授权提示；选择允许后
   保存成功（`chrome.permissions.contains` 为 true），测连可正常连通。
3. **拒绝/关闭提示**：选择拒绝或关闭弹窗后，界面应显示
   `未授予 https://api.stepfun.com/* 的站点访问权限，无法访问该供应商接口。请再次点击「保存」或「测连」，并在浏览器弹出的授权提示中选择「允许」。`
   且不会保存该凭证或误报网络失败；再次点击「保存」或「测连」应重新弹出授权提示并可在允许后完成保存/测连。
4. **缺少权限的后台刷新**：若授权后又在扩展管理页撤回站点权限，后台刷新报错应提示
   `缺少 https://api.stepfun.com/* 的站点访问权限，无法访问该供应商接口。请前往设置页「凭证管理」，点击该凭证的「测连」或重新保存以授权该站点。`
   而非静默失败或回显密钥。
5. 在 Chrome 扩展管理页确认安装时未预授予 StepFun 主机权限（`manifest.json` 中仅列入
   `optional_host_permissions`），仅在授权后才可在后台刷新中请求该站点；卡片可正常显示 StepFun 数据。
6. 在设置页填写自定义 `http://` Docker/New API/服务器地址时，确认界面出现明文警告且未勾选确认前无法连接。
