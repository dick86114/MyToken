# Phase 3 · 嵌入 / 只读分享 / SVG 徽章交付报告

- 分支：`dick86114/docker-phase3-embed`（基于 `dick86114/docker-phase2-e2e` 顶端 `c13decac`）
- 实现提交：`f7b662f1` — `feat(docker): 新增嵌入页、只读分享与 SVG 徽章`
- 范围：仅 `docker/`、`docs/docker/`；未修改 `RoutinUsage/`、`android/`，未 push、未创建 PR。
- 后端：Go 1.27 / chi v5 / modernc SQLite（`CGO_ENABLED=0`）；前端：React 18 + Vite 5。

## 1. 交付内容

### 1.1 后端

| 文件 | 内容 |
| --- | --- |
| `internal/api/handlers_embed.go` | `/embed` 查询解析与配置注入、匿名公开 DTO、`hideBalance` 服务端剥离、`/api/v1/embed/summary` |
| `internal/api/handlers_shares.go` | `/share/{token}` 页面与数据、`/api/v1/shares` 管理员 CRUD（创建/列表/更新/撤销） |
| `internal/api/handlers_badge.go` | `/badge/{id_or_summary}.svg` shields 风格 SVG、健康色、`hideBalance`、XML 转义 |
| `internal/api/ratelimit.go` | 匿名接口固定窗口限流（IP + 分享 token 哈希） |
| `internal/storage/shares.go` | `share_links` 读写；仅持久化 SHA-256 哈希；`config_json` 规范化 |
| `internal/web/web.go` | `IndexHTML()` 供 API 注入配置，避免第二套 HTML 模板 |
| `internal/api/server.go` | 公开路由、管理员分享路由、`AnonymousRateLimit` 依赖 |
| `internal/api/public_test.go`、`internal/storage/shares_test.go` | 新增 6 组 API 测试 + 1 组存储测试；扩展现有零上游压测 |
| `API.md` | 新增「Embed, read-only shares and badges」契约与参数表 |

### 1.2 前端

| 文件 | 内容 |
| --- | --- |
| `src/pages/embed/EmbedPage.tsx` | 「嵌入分享」管理页：配置、实时 iframe 预览、分享链接创建/撤销、徽章地址复制 |
| `src/pages/embed/PublicBoard.tsx` | `/embed` 与 `/share` 共用的无铬看板（无侧栏/导航/设置/刷新） |
| `src/pages/embed/EmbedStandalone.tsx` | 匿名独立入口；读取服务端注入配置；30s 轮询 + 可见性刷新 |
| `src/api/embed.ts` | 参数规范化、URL/iframe/徽章构造、hideBalance 二次清洗 |
| `src/api/client.ts` / `types.ts` / `mock.ts` | 匿名 summary、分享 CRUD 客户端与演示数据 |
| `src/App.tsx` | `/embed`、`/share/*` 绕过 `AuthProvider`，避免登录重定向 |
| `src/theme/ThemeProvider.tsx` | 强制主题/模式/密度且不写 localStorage（嵌入页不污染管理员偏好） |
| `src/hooks/useHashRoute.ts`、`Sidebar.tsx`、`MobileNav.tsx`、`AppShell.tsx`、`Icons.tsx` | 新增「嵌入分享」路由与导航项 |
| `src/components/AccountCard.tsx` | `interactive=false` 静态卡片（嵌入页无按钮/悬浮行为） |
| `src/index.css`、`public/sw.js`、`vite.config.ts` | 嵌入列容器查询、SW 不缓存 `/embed`、`/share` 导航、dev `/badge` 代理 |

## 2. 路由与参数

| 方法与路径 | 鉴权 | 说明 |
| --- | --- | --- |
| `GET /embed` | 匿名（限流） | SPA 壳 + `window.__MYTOKEN_EMBED__.options`；CSP `frame-ancestors *`，`X-Frame-Options: ALLOWALL` |
| `GET /api/v1/embed/summary` | 匿名（限流） | 只读缓存公开 summary；同参数过滤/hideBalance |
| `GET /share/{token}` | 匿名（限流） | 校验哈希与有效期后返回 SPA 壳 + `window.__MYTOKEN_SHARE__`；未知/过期/撤销均 404 |
| `GET /api/v1/share/{token}/summary` | 匿名（限流） | 只读缓存；TOKEN 配置（credentialIds/hideBalance/theme/mode）为准 |
| `GET /badge/{credentialId}.svg` | 匿名（限流） | 供应商 + 主指标 + 健康色；`?hideBalance=true` |
| `GET /badge/summary.svg` | 匿名（限流） | 启用账户健康汇总 |
| `GET/POST /api/v1/shares` | 管理员会话 | 列表 / 创建（明文 `ms_...` 仅返回一次） |
| `PUT/DELETE /api/v1/shares/{id}` | 管理员会话 | 更新配置/有效期 / 撤销（硬删除，之后 404） |

`/embed` 查询参数：

| 参数 | 取值 | 默认 |
| --- | --- | --- |
| `theme` | `default` `amber` `obsidian` `fjord` `celadon` `sand` `iris` | 已保存 UI 主题 |
| `mode` | `light` `dark` `auto`（兼容 `system`） | 已保存外观 |
| `density` | `compact` `full` | 已保存密度 |
| `cols` | `1` `2` `3` | `2` |
| `transparent` | `true` `false` | `false` |
| `hideBalance` | `true` `false` | `false` |
| `ids` | 逗号分隔 credential id（去重、最多 100 个） | 全部账户 |

非法值静默回退默认值，保证第三方 iframe 里的旧 URL 不白屏。

## 3. 安全与实现要点

- **hideBalance 在服务端剥离**：公开 DTO 不包含 `keySuffix`、`metadata`、`baseURL`、`accessKeyID`、`lastError`、`allowedModels`、密钥或聚合余额。`hideBalance=true` 时移除 `semantic=balance` 指标和所有带币种的 `semantic=value` 指标（DeepSeek 赠金/充值余额、CommandCode 剩余额度、小米现金/赠金等），并清空 `statusText`（可能含“日均 ¥x”）；百分比指标保留。前端 `sanitizeSummaryForHideBalance` 再做一次防御性清洗。
- **分享配置不可由 URL 覆盖**：`/share` 的 theme/mode/hideBalance/credentialIds 全部来自数据库；查询参数不参与。Token 仅存 `SHA-256`，列表不返回哈希或明文；撤销为删行，因此过期/撤销/未知三条路径返回相同的 404。
- **只读缓存**：嵌入/分享/徽章只调用 `storage.ListCredentials`、`ListLatestSnapshots`、`GetCredential`、`GetLatestSnapshot`，不触碰 scheduler 或 provider；分别记账 `cache_hit_daily` 的 `embed` / `share` 来源。
- **限流**：固定 60s 窗口、默认 120 次/键；嵌入页/数据按 IP，分享页/数据额外按 token 哈希，徽章按 IP。超限返回 429 + `Retry-After` + `{"error":{"code":"rate_limited"}}`。直连对端 IP 作为键，刻意不信任 `X-Forwarded-For`。
- **SVG 注入防护**：供应商 id 可能来自导入备份，所有文本节点与属性均经 `html.EscapeString`。
- **帧头**：`/embed` 同时返回 CSP `frame-ancestors *` 与规范点名的 `X-Frame-Options: ALLOWALL`；现代浏览器以 CSP 为准（已用跨源 http 父页面实测）。`/share` 为完整页面，返回 `frame-ancestors 'none'` + `X-Frame-Options: DENY` + `X-Robots-Tag: noindex`。
- **服务端注入**：直接复用 Vite 构建的 `index.html`，在 `</head>` 前插入配置脚本；无第二份 HTML 模板，主题/列数/透明等由注入配置与同一套 React 组件渲染。

## 4. 测试结果

| 命令 | 结果 |
| --- | --- |
| `gofmt -l .` | 无输出 |
| `CGO_ENABLED=0 go build ./...` | 通过 |
| `CGO_ENABLED=0 go vet ./...` | 通过 |
| `CGO_ENABLED=0 go test ./... -race -count=1` | **280 个测试（10 个含测试的包）全部通过，0 fail** |
| `pnpm lint`（`tsc --noEmit`） | 通过 |
| `pnpm test`（vitest） | **85 tests / 12 files，0 fail** |
| `pnpm build` | 通过（JS 271.68 kB / gzip 83.02 kB；CSS 17.75 kB / gzip 4.57 kB） |
| Playwright 实机交互（Chrome headless） | 复制 iframe、创建分享并复制、复制徽章地址均成功写入剪贴板；撤销后列表 2→1 且一次性链接消失 |

关键新增测试：

- `TestEmbedPageInjectsNormalizedOptionsAndFrameHeaders`：参数解析、非法值回退、CSP/XFO/Content-Type。
- `TestEmbedSummaryFiltersAccountsAndHidesBalances`：`ids` 过滤；hideBalance 原始 JSON 不含 `36.83/6.81/30.02/balanceValue/baseURL/accessKeyID/sk-****/日均`。
- `TestShareLinksCRUDPublicAccessExpiryAndRevocation`：仅哈希入库、一次性明文、列表不泄漏 token/hash、选定账户、过期与撤销 404、PUT 更新、匿名访问。
- `TestBadgeSVGContentHeadersHideBalanceAndEscaping`：`image/svg+xml`、`max-age=60`、供应商/百分比/健康色、余额隐藏、汇总、无账户名、XSS 转义、缺失 404。
- `TestAnonymousRateLimitAppliesPerIPAndShareToken`：第 3 次（限额 2）429 + `Retry-After`；不同 IP 独立；分享 token 独立桶。
- `TestThousandReadCallsNeverReachUpstream` 扩展：在 1000 次 REST/MCP 读取后，再执行 25 轮 × 6 条匿名路径（`/embed`、`/api/v1/embed/summary`、`/share`、分享数据、账户徽章、汇总徽章），真实 scheduler 未启动且 fake provider 调用计数保持 **0**。
- `src/api/embed.test.ts`：参数规范化/URL/iframe/徽章构造、hideBalance 指标过滤。
- `src/pages/embed/EmbedPage.test.tsx`：配置表单、iframe 代码、分享一次性链接与撤销、徽章预览/复制、隐藏余额下 DOM 不含金额、透明背景、无管理导航。

## 5. 截图

均位于 `docs/docker/preview/`，浏览器为 Playwright 驱动的本机 Chrome headless、DPR 2×，真实 Go 二进制 + SQLite 注入快照。

| 文件 | 尺寸 | 内容 |
| --- | --- | --- |
| `phase3-embed-desktop-light.png` | 1440×1100 @2x | fjord 浅色；配置/实时预览（DeepSeek 余额可见）/分享列表/徽章预览 |
| `phase3-embed-desktop-dark.png` | 1440×1100 @2x | 同页 fjord 深色；预览主题/模式随配置切换 |
| `phase3-embed-mobile-light.png` | 390×1200 @2x | 单列配置 + 预览（容器宽度 <520px 自动 1 列）+ 底部 5 项导航 |
| `phase3-embed-standalone-transparent.png` | 900×420 @2x，透明 | `/embed?...&transparent=true&hideBalance=true` 无铬看板；PNG alpha=0，DeepSeek 卡片显示 `—`，无金额 |

截图数据为注入的 8 个演示账户（GLM / DeepSeek / 火山方舟 / New API / Routin / 小米 / OpenCode / CommandCode），不含真实密钥；分享列表只显示配置与有效期，不显示分享 token。

## 6. Phase 3 嵌入验收项

| 验收项 | 结果 | 证据 |
| --- | --- | --- |
| `/embed` 参数解析与默认回退 | 通过 | 单测 + 实机 HTML 注入 JSON |
| `theme/mode/density/cols/transparent/hideBalance/ids` 生效 | 通过 | 前端测试、截图、iframe 实测 |
| `hideBalance` 时 API 无余额字段 | 通过 | 公开 DTO + 原始 JSON grep；单测与 e2e 断言 |
| `hideBalance` 时 DOM 无余额数值 | 通过 | `PublicBoard` 渲染测试；跨源 iframe 内 `36.83` 不存在 |
| 透明背景 iframe 无边框 | 通过 | 跨源 http 父页面渲染成功；`html/body/.embed-root` computed alpha=0；截图 PNG alpha=0 |
| 无侧栏/导航/登录跳转 | 通过 | `App.tsx` 独立入口；share/iframe 文本无「总览/设置/MCP」 |
| share token 仅存哈希 | 通过 | 存储单测 + API 测试确认列表无明文/哈希 |
| 有效期 / 撤销 / 选定账户 / 隐藏余额 | 通过 | 单测：过期与撤销 404、选定账户过滤、PUT 更新 |
| 分享页不暴露密钥/接口地址 | 通过 | 公开 DTO 无 metadata/baseURL/keySuffix；测试 grep |
| badge `image/svg+xml` + `max-age=60` + 健康色 | 通过 | 单测 header 与 SVG 内容 |
| badge hideBalance / 无敏感数据 / XML 转义 | 通过 | 单测：`已隐藏`、无账户名、`<script>` 转义 |
| 匿名接口限流 | 通过 | 单测第 3 次 429；实机第 121 次 429（`Retry-After: 37`） |
| 只读缓存、零上游 | 通过 | fake provider 调用计数 0（1000 REST/MCP + 150 匿名读） |
| 前端嵌入页表单/预览/复制测试 | 通过 | 6 个前端用例；另以 Playwright 实际点击三个复制按钮、创建/撤销分享并校验剪贴板内容 |
| `go test -race` / build / vet / pnpm lint/test/build | 通过 | 见 §4 |

## 7. 风险与限制

1. **匿名读取是规范行为，不是访问控制**：任何能访问服务端口的人都可以打开 `/embed`（不带 ids/hideBalance 时看到全部账户）或 `/api/v1/embed/summary`；`ids` 只是展示过滤，不构成鉴权。公网部署应放在带认证的反向代理/内网 ACL 后，或使用 `hideBalance`。
2. **限流为单进程内存实现**：固定窗口、重启清零；按 `RemoteAddr` 计费，不信任 `X-Forwarded-For`。反向代理后所有客户端共享代理 IP 的额度，需要时提高默认或改由代理限流。分享 token 桶可跨 IP 限制同一链接。
3. **`X-Frame-Options: ALLOWALL` 非标准**：规范原文要求该值；现代浏览器以 CSP `frame-ancestors *` 为准（已跨源实测）。极旧浏览器可能按无效值处理。
4. **hideBalance 的边界**：仅隐藏货币类指标与含金额的状态文案；百分比、Token 计数、请求数仍会显示；用户自定义的账户名/套餐名理论上可包含数字，但不会包含服务端读取的余额字段。
5. **分享链接明文只显示一次**：列表接口不返回 token/hash，管理页无法再次复制旧链接；需要新链接时重新创建。撤销是硬删除，无审计历史。
6. **PUT 不能清除已有有效期**：只能设置新的未来时间；当前 UI 未暴露更新操作，创建时可选择 7/30/90 天或永久。
7. **移动端导航取舍**：为遵守「底部固定 5 项」并将「嵌入」放入移动端，`MobileNav` 使用 总览/趋势/MCP/嵌入/设置，迁移页仅保留在桌面侧栏。告警 worker 合并时需重新协调第 5 项。
8. **共享文件合并**：本轮对 `server.go`、`Sidebar.tsx`、`MobileNav.tsx`、`AppShell.tsx`、`useHashRoute.ts`、`client.ts/types.ts/mock.ts` 均为追加式修改；未新增数据库迁移（`share_links` 在 v1 DDL 已存在），避免与 alerts/transfer worker 的 `SchemaVersion` 冲突。
9. **嵌入页依赖 JS**：复用 SPA 壳并注入配置，无服务端 HTML 文本回退；禁用 JS 时只剩空壳。
10. **徽章字号**：采用 shields 约定的 11px 图像字体；规范中 ≥12px 的最小字号适用于应用界面文字，徽章为 SVG 图像。
11. **截图数据为注入分支**：8 个账户与快照直接写入临时 SQLite，未经过真实上游；截图中的分享列表无 token。e2e 分享 token 与临时数据库均已丢弃。
12. **服务端壳的主题闪烁**：`index.html` 现有首屏背景脚本会先读 localStorage；嵌入页注入的是规范化主题，React 挂载后会立即覆盖，透明背景在脚本执行前存在极短白色闪烁窗口。
13. **未实现范围**：按任务约定未实现 alerts / LAN transfer；未在 Android/macOS 端添加对应入口。
14. **`docker/README.md` 功能清单仍为 Phase 1 文案**（Phase 2 已存在同类滞后，例如仍把趋势/MCP/Token UI 列为未实现）；本轮未改动 README，`backend/API.md` 与各 Phase 报告为准。

## 8. 复现要点

```bash
# 前端 → Go embed
cd docker/web && pnpm install --frozen-lockfile && pnpm lint && pnpm test && pnpm build

# 后端
cd ../backend
gofmt -l .
CGO_ENABLED=0 go build ./... && CGO_ENABLED=0 go vet ./...
CGO_ENABLED=0 go test ./... -race -count=1

# 真实二进制（临时数据目录；阻断外部上游）
MYTOKEN_DATA_DIR="$(mktemp -d)" \
MYTOKEN_MASTER_KEY="$(openssl rand -hex 32)" \
MYTOKEN_ADMIN_PASSWORD='<test-password>' \
HTTPS_PROXY=http://127.0.0.1:9 HTTP_PROXY=http://127.0.0.1:9 \
NO_PROXY=127.0.0.1,localhost PORT=18089 \
go run ./cmd/mytoken-server
```

```bash
# 分享链接（管理员 Cookie）
curl -c cookies.txt -H 'Content-Type: application/json' \
  -d '{"password":"<test-password>"}' http://127.0.0.1:18089/api/auth/login
curl -b cookies.txt -H 'Content-Type: application/json' \
  -d '{"theme":"fjord","mode":"dark","hideBalance":true,"credentialIds":["<uuid>"],"expiresInDays":30}' \
  http://127.0.0.1:18089/api/v1/shares

# 匿名只读
curl -s 'http://127.0.0.1:18089/embed?transparent=true&hideBalance=true&cols=2'
curl -s 'http://127.0.0.1:18089/api/v1/embed/summary?hideBalance=true'
curl -s 'http://127.0.0.1:18089/badge/<uuid>.svg?hideBalance=true'
```

截图脚本为临时 Playwright 文件（未入库），使用系统 Chrome；视口为 1440×1100、390×1200、900×420，DPR 2×，登录后进入 `#/embed` 并等待 iframe 内账户卡片出现。
