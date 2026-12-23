# MyToken Docker · Phase 1 集成分支验收报告

- 分支：`dick86114/docker-phase1-integration`（不 push、未创建 PR）
- 集成基线：`bcec6b4b`（当前 `origin/master`，包含任务给定的 `2ed2a8ee`）
- 线性历史（自下而上）：
  1. `7149800a` feat(docker): 新增 Docker 版 Phase 1 后端内核（cherry-pick 自 `f701ad3a`）
  2. `82136012` feat(docker): 补齐供应商适配器与真实采集调度内核（`31aac294`）
  3. `14c18f7e` feat(docker-web): 新增 Docker 版 Phase 1 Web 前端（`0cf42064`）
  4. `c2d94041` docs(docker-web): 补充 Phase 1 前端交付报告（`c71c9dfa`）
  5. `2617150c` refactor(docker): 将供应商响应夹具迁入 backend/testdata
  6. `988a63aa` feat(docker): 补齐设置接口与 summary 跨端字段
  7. `af1466fb` 验收报告与 4 张新截图（另有随后的一次措辞修订提交）
- 范围约束：未修改 `RoutinUsage/`、`android/`、未添加许可证、未提交真实密钥或运行数据。

## 1. 集成与约束修正

### 1.1 基线说明

任务给定基线为 `2ed2a8ee`，实际拉取时 `origin/master` 已前进到 `bcec6b4b`
（`chore(release): macOS v6.3.3`，仅 macOS 版本元数据，与 `docker/` 零重叠）。
集成分支基于当前 `origin/master`（含 `2ed2a8ee`），四个提交按序 cherry-pick，
无冲突、历史线性。若必须严格以 `2ed2a8ee` 为父提交，可直接 rebase，`docker/`
内容不受影响。分支名为 Orca 预创建的 `dick86114/docker-phase1-integration`
（任务中为建议名 `dick86114/feat-docker-phase1-integration`）。

### 1.2 夹具迁移（硬约束修正）

`31aac294` 在 `shared/fixtures/provider-responses/` 新增了 8 个供应商响应夹具，
超出「所有新增代码放 `docker/`」约束。处理：

- `git mv shared/fixtures/provider-responses docker/backend/testdata/provider-responses`
- `fixtures_test.go` 路径改为 `../../testdata/provider-responses`
- `shared/` 下不再有本次新增文件
- `shared/fixtures/credentials/` 为既有跨端资产；`shared/fixtures/usage/` 曾被误称为
  唯一事实来源，后续 SHR-02 已清理其 4 个空壳样例并改为指向说明 README
- canonical 供应商响应夹具为 `docker/backend/testdata/provider-responses/`（现覆盖 12 家，
  扩展与 Docker 测试共用）；共享契约以 `shared/provider-contracts/`、`shared/transfer-schema/`
  与 `shared/backup-schema/` 为准

## 2. 验证环境与命令

| 项 | 值 |
| --- | --- |
| 系统 | macOS（arm64）、Go 1.27.4、Node v22.23.5、pnpm 12.21.0 |
| 后端 | `docker/backend`（Go 1.23 module，chi v5，modernc.org/sqlite） |
| 前端 | `docker/web`（React 18 + Vite 5 + Tailwind 3） |
| 浏览器 | 本机 Google Chrome（Playwright 1.58.2，headless，2× DPR） |
| Docker | **本机无 docker / buildx，容器验收 blocked** |

最终命令与结果：

| 命令 | 结果 |
| --- | --- |
| `cd docker/web && pnpm install --frozen-lockfile && pnpm build` | 通过；输出 `../backend/dist`（index 1.37 kB、CSS 16.29 kB、JS 218.93 kB / gzip 68.72 kB） |
| `cd docker/web && pnpm lint`（`tsc --noEmit`） | 通过，0 error。注：直接执行时本机输出压缩器会把 lint 输出误当 ESLint JSON 解析并返回 1；`rtk bypass pnpm run lint` 与 `./node_modules/.bin/tsc --noEmit` 均退出 0 |
| `cd docker/web && pnpm test`（`vitest run`） | 4 个文件 / 38 个测试通过 |
| `cd docker/backend && CGO_ENABLED=0 go build ./...` | 通过 |
| `cd docker/backend && go vet ./...` | 通过 |
| `cd docker/backend && go test ./... -race` | **215 个测试 / 11 个包全部通过** |
| 独立 Swift 结构检查 | `swift docker/backend/testdata/swift/ConfigurationBackupCompat.swift <full-export>.json` → `PASS` |

> 注：`-race` 需要 CGO；与 `CGO_ENABLED=0` 构建检查分开执行。

## 3. Phase 1 验收清单

状态口径：**通过** / **部分**（有保留项）/ **blocked**（本机无法执行）。

### 3.1 供应商契约与调度内核

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| 8 家 Adapter 通过响应夹具黄金测试（routin/deepseek/glm/volcengine/newAPI/commandCode/xiaomi/opencode） | 通过 | `TestProviderFixtures`（8 个 provider 子测试、多 case）；夹具位于 `docker/backend/testdata/provider-responses/`；`go test ./internal/providers/` 118 项通过 |
| 能力矩阵对齐 `shared/provider-capabilities.json`（warning 80 / critical 95、不伪造无能力指标） | 通过 | `TestCapabilityMatrixMatchesSharedContract`、`TestFixtureMetricsNeverFabricateValues`、`TestCredentialFixtureCoverage` |
| Volcengine HMAC-SHA256 签名与 Swift 实现逐字节一致 | 部分 | `TestVolcengineSignerMatchesFixedVector` 使用独立按 `VolcengineSigning.swift` 算法推导的固定向量（含 `X-Date`、`X-Content-Sha256`、`Authorization` 全串），Go 侧逐字节匹配；**未在 Swift 运行时并排跑同一请求做真实逐字节对比**（见 §7） |
| 429 尊重 `Retry-After` / 无头时指数退避 `2m→5m→15m→30m`，退避期读缓存零穿透 | 通过 | `TestRateLimitHonorsRetryAfterAndKeepsSnapshot`、`TestRateLimitWithoutRetryAfterUsesExponentialBackoff`、`TestScheduledSkipsCredentialDuringBackoff`、`TestBackoffSequenceCapsAtThirtyMinutes` |
| 401/403 立即 `autoPaused=1` 并停止自动调度 | 通过 | `TestUnauthorizedPausesAndStopsScheduling`；真实二进制 e2e 用本地 stub 返回 401：`/test` 返回 `status=unauthorized`，随后 `autoPaused=true`、`pauseReason="credential test returned unauthorized"` |
| 4 并发 Worker（1..8 可配）、singleflight、±10% jitter、按凭证间隔 | 通过 | `TestWorkerCountClampedAndConfigurable`、`TestSingleflightCoalescesConcurrentTriggers`、`TestDefaultJitterStaysWithinTenPercent`、`TestScheduledRefreshHonorsPerCredentialInterval`、`TestFullRefreshUsesGlobalWorkerLimit` |
| 手动刷新 30s 冷却，冷却期不穿透上游 | 通过 | 单元 `TestManualCooldownBlocksWithoutUpstream`、`TestFullRefreshCooldownBlocksFullAndAccountTriggers`；真实二进制 e2e：第一次 `accepted:true`，1 秒后第二次 `accepted:false, reason=cooldown_active, cooldownRemainingSeconds=29`，前后 stub 上游计数不变 |
| 读路径（summary/accounts/SSE）零上游请求 | 通过 | e2e 中 stub 计数仅在 `/test` 与手动刷新时增长；summary/SSE 读取期间 `/api/status` 等计数不变；代码上读路径只经 `storage` |

### 3.2 备份迁移（ConfigurationBackupV1）

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| `POST /backup/import?dryRun=true` 预检 added/updated/conflicts/settings | 通过 | `TestBackupImportDryRunApplyAndExport`；e2e dryRun 返回 4 条 added、settings 预览（fjord/dark/compact、阈值、displayOrder） |
| `merge` 导入：新增/更新/保留 Docker 独有凭证 | 通过 | e2e：先导入 `phase1-fjord-merge.json`（4 条），再覆盖导入后重新 merge，最终 7 条并存 |
| `overwrite` 导入：清空后重建 | 通过 | e2e：`phase1-sand-overwrite.json` 覆盖后 summary 仅含 3 条（GLM 覆盖号 / Command Code / 小米 MiMo），设置切换为 sand/light/full |
| 7 套主题映射（至少 2 套） | 通过 | 两份夹具分别使用 `fjord`（深色/compact）与 `sand`（浅色/full）；导入后 `GET /api/v1/settings` 与 summary.settings 同步；备份导出回写同一组 `ui.*` 键 |
| 完整导出（含密钥）与脱敏导出 | 通过 | e2e：full 导出 4/7 条凭证 secret 非空，masked 导出 secret 全为空；导出 JSON 含 `refreshMinutes/displayDimension/menuBarColorRules/displayOrder/credentialUsagePreferences` 等 Swift 必需字段 |
| 导出可被 macOS `ConfigurationBackupV1` 解码 | 部分（结构镜像通过，App target 未跑） | 独立 `ConfigurationBackupCompat.swift` 逐字段复刻 Codable 后解码 full 导出：`PASS schema=1 credentials=7 theme=fjord ...`（任务要求的逐字段复刻检查通过）；**未在 macOS App target 内实跑 `ConfigurationBackupService.backup(from:)`**（见 §7） |
| 真实 macOS 导出的备份文件导入 | 部分 | 未使用真实用户备份（无法获取真实凭证）；使用按 `ConfigurationBackup.swift` 逐字段构造的全假备份（2 个夹具，见 `docker/backend/testdata/backup/`） |
| 导入后立即异步刷新 | 部分 | API 接受导入并持久化；验收中通过 `/credentials/:id/test` 与 scoped refresh 触发真实 Adapter 采集。未验证「导入即刻自动入队」的端到端时序（Phase 1 调度器按 poll 周期发现新凭证） |

### 3.3 Web 看板与视觉

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| 1440 桌面浅/深色、390 手机浅色真实后端截图 | 通过 | `docs/docker/preview/phase1-integration-desktop-light.png`、`-desktop-dark.png`、`-mobile-light.png`（均 2×，Chrome headless + 真实二进制 + 真实 SQLite 数据） |
| 无横向溢出 | 通过 | Playwright：1440/390 的 `scrollWidth - innerWidth = 0` |
| 无 `< 12px` 文字 | 通过 | Playwright 遍历可见文本节点：三档视口均为 0 个 offender（含 Canvas/SVG 容器外的全部 UI 文本） |
| 只有 12 段 FocusRingGauge，无连续细圆环 | 通过 | Playwright：浅色 10 个、深色 10 个、手机 7 个 `svg[data-focus-ring]`，每个恰好 12 个 `path[data-focus-segment]`，点亮段数与 `max(1, round(p/100*12))` 全部一致；`stroke-dasharray` 元素 0 个；非 gauge 的 `<circle>` 仅为 15px 图标字形（3 个） |
| 无解释性整行副标题 / 装饰胶囊 | 通过 | 标题后紧跟长 `<p>` 的启发式检查为空；截图人工复核：页面标题下无说明性副标题，供应商筛选/密度/主题等均为功能性控件，无「Ready」类装饰胶囊 |
| 详情栏展开 1–2 列、收起 3 列 | 通过 | Playwright 实测：展开 `2` 列（`458px 458px`），收起 `3` 列；附 `phase1-integration-desktop-light-collapsed.png` |
| 手机 1 列、KPI 2×2、底部 5 项导航、抽屉宽度约束 | 通过 | Playwright：390 宽 1 列；抽屉实测 `358px`，恰为 `calc(100vw - 2rem)`（上限 358） |
| 7 套主题 × 浅/深 token 与 FocusRing 几何单测 | 通过 | `docker/web` 38 项单测（palettes 16、FocusRingGauge 11、normalize 9、client 2） |
| 真实后端 SSE 连接与事件 | 通过（连接/事件）；断线重连部分 | 浏览器状态栏显示「实时已连接」；e2e SSE 捕获 `event: ready` 与两次 `event: snapshot_updated`；`at` 字段已修复为非 0。本轮未人为断线复测自动重连（前端报告曾在 mock 环境验证） |
| 设置页保存到后端 + 失败兜底 | 通过 | Playwright：选择「经典琥珀」→ 保存 → UI「已保存」，`GET /api/v1/settings` 返回 `theme=amber`；拦截 PUT 返回 501 后 UI 显示「已保存到本地」，后端值不变；ThemeProvider 本地持久化仍在 |

### 3.4 鉴权、健康与运行

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| `/healthz` 公开且返回 SQLite WAL | 通过 | e2e：`{"status":"ok","db":"wal","uptimeSec":0}`；单测 `TestHealthzIsPublic` |
| 首访初始化（无密码）| 通过 | 第二个临时实例：`session.needsSetup=true` → `POST /auth/setup` 200 → 再次 setup 409 `already_initialized` → 带 cookie 访问 summary 200 |
| 管理员密码登录 / 错误密码 / 5 次锁定 | 通过 | e2e 错误密码 401；单测 `TestSetupSessionAndLogout`、`TestLoginLockoutAfterFiveFailures` |
| Cookie 安全属性与会话持久化 | 通过 | `HttpOnly; SameSite=Lax; Path=/`；重启进程后同一 master key 下会话仍有效 |
| 设置持久化跨重启 | 通过 | 最终导入后 settings=fjord/dark/compact → 重启 → `GET /api/v1/settings` 仍为 fjord/dark/compact，7 个账户与快照同样保持；PUT 写入的 sand 在后续备份导入前已即时回读验证 |
| 凭证 CRUD 与脱敏 | 通过 | e2e：创建 201 → 更新 200（改名/周期保持）→ 查询 200 → 删除 204 → 再查 404；响应仅 `keySuffix`/`maskedSecret` |
| `/test` 无真实凭证行为 | 通过 | stub 正常：`status=ok` 并持久化快照 + SSE；stub 401：`status=unauthorized` 且 `autoPaused=1`；不可达上游：`status=provider_unavailable` |
| 静态 SPA fallback 与未知 API 404 | 通过 | 单测 `TestStaticSPAFallbackAndReservedAPI` |
| Docker 镜像（amd64/arm64）、`docker compose up`、distroless 健康检查 | **blocked** | 本机无 `docker`/`buildx`；`Dockerfile`、`docker-compose.yml` 未改动，无法实跑 |

## 4. 端到端自测记录（真实二进制）

环境：`CGO_ENABLED=0 go build -o mytoken-server ./cmd/mytoken-server`，临时
`MYTOKEN_DATA_DIR`，`MYTOKEN_MASTER_KEY`（随机 32 字节）、
`MYTOKEN_ADMIN_PASSWORD`、`MYTOKEN_ALLOW_PRIVATE_UPSTREAM=true`、
`MYTOKEN_REFRESH_COOLDOWN_SEC=30`。为杜绝误连真实供应商，额外设置
`HTTPS_PROXY/HTTP_PROXY=http://127.0.0.1:9` 与 `NO_PROXY=127.0.0.1,localhost`，
并用本地 stub（GLM + New API 端点）提供可控上游。

| 步骤 | 结果 |
| --- | --- |
| `GET /healthz` | 200 `{"status":"ok","db":"wal"}` |
| `GET /api/auth/session` → 登录 | `authenticated:false, needsSetup:false` → 正确密码 200 |
| `GET /api/v1/summary`（空库） | `accounts:[]`、settings 默认值、`cacheHitRate:1`、`nextRefreshAt:null` |
| SSE `/api/v1/events` | `retry: 3000`、`event: ready`（`at` 非 0）；`/test` 后收到 2 次 `snapshot_updated` |
| 导入 fjord 备份（dryRun/merge） | dryRun 4 条 added；merge 200；summary 4 账户、settings fjord/dark/compact |
| `/credentials/{id}/test`（GLM / New API） | 均 `status=ok`；GLM 9 项指标（5h 32.5%、周 61%、MCP 12%…）；New API 12 项指标；快照入库 |
| 刷新冷却 | 首次 `accepted:true`；第二次 `accepted:false, cooldown_active, 29s`；stub 上游计数未增加 |
| 凭证 CRUD | 201 → 200 → 200 → 204 → 404 |
| 401 / 网络错误 | 401 → `unauthorized` + `autoPaused=true`；`127.0.0.1:1` → `provider_unavailable` |
| 设置读写 | 非法主题 400 `invalid_settings`；PUT sand/light/full 200；GET/summary 同步；重启后仍保持 |
| 覆盖导入 sand | summary 仅 3 条、settings sand/light/full |
| 重新 merge fjord | 7 账户并存（GLM×2、New API、DeepSeek、Command Code、小米、Routin） |
| full / masked 导出 | full 密钥非空、masked 密钥为空；`Content-Disposition` 正确 |
| Swift 结构检查 | 对 sand 与 fjord 两份 full 导出均 `PASS`（7 条凭证时 providers=commandCode,deepseek,glm,newAPI,routin,xiaomi） |
| 重启 | 会话、7 个账户、设置、快照全部保持；`healthz` 恢复 200 |

数据说明：截图与 summary 中的 DeepSeek 余额快照为**合成夹具**（通过临时
SQLite 注入 `latest_snapshots`，模拟余额型卡片），其余快照由真实 Adapter 经本地
stub 采集生成。未使用任何真实供应商密钥或真实用户数据。

## 5. 跨端缺口补齐

| 缺口 | 处理 |
| --- | --- |
| 设置写接口缺失 | 新增 `GET/PUT /api/v1/settings`（管理员会话），枚举校验 + 事务持久化到 `ui.theme/ui.appearance/ui.density`；前端设置页真实保存，404/405/501 时回退本地 |
| summary 缺 `nextRefreshAt` | `kpis.nextRefreshAt` = 启用且非暂停、已有快照账户的 `min(fetchedAt + refreshIntervalSec)`；无可调度账户时为 `null`；前端底栏/侧栏倒计时不再显示「—」 |
| summary 缺 `cacheHitRate` | 读接口按 `rest` 源写入 `cache_hit_daily`；KPI = 当日命中 /（命中 + `sync_audit_logs` 非 `skipped_cooldown` 尝试）；无数据返回 `null`，前端显示「—」 |
| 账户缺 metadata / refresh_interval_sec | `SummaryAccount` 增加脱敏 `metadata`（白名单排除 `accessKeyID`）与 `refreshIntervalSec`；卡片/详情栏的地址、区域、套餐类型、采集周期恢复显示 |
| 旧版后端的设置兜底 | 保留 404/405/501 回退 localStorage 的分支，并用 501 拦截实测 |

未实现（保持 Phase 1 范围）：MCP、`/metrics`、趋势/rollup、告警、`/embed`、
`/share`、`/badge`、X25519 局域网迁移、API Token 管理 UI。

## 6. 截图

| 文件 | 视口 | 说明 |
| --- | --- | --- |
| `preview/phase1-integration-desktop-light.png` | 1440×1000 @2x | fjord 浅色、详情栏展开 2 列、真实后端数据 |
| `preview/phase1-integration-desktop-dark.png` | 1440×1000 @2x | fjord 深色、详情栏展开 2 列 |
| `preview/phase1-integration-desktop-light-collapsed.png` | 1440×1000 @2x | 详情栏收起 3 列 |
| `preview/phase1-integration-mobile-light.png` | 390×844 @2x | 1 列、KPI 2×2、底部 5 项导航 |

## 7. 已知风险与限制

1. **Docker 镜像未构建**：本机无 docker/buildx，`docker build`、多架构
   `linux/amd64,linux/arm64`、distroless 非 root 运行与 compose 健康检查全部
   blocked；`Dockerfile`/`docker-compose.yml` 为原提交内容，逻辑未验证。
2. **真实供应商联网未跑**：所有 Adapter 仅经夹具与本地 stub 验证；固定域名的
   deepseek/routin/volcengine/commandCode/xiaomi/opencode 在 e2e 中设为停用，并用
   黑洞代理防止误连。真实 429/限流、区域差异与官方 API 变更需 Phase 2 联调。
3. **真实 macOS 备份未用**：夹具是按 `ConfigurationBackup.swift` 构造的全假数据；
   真实用户备份的边界字段（历史版本、未知键、异常组合）未覆盖。
4. **Swift 兼容为结构镜像**：`ConfigurationBackupCompat.swift` 逐字段复刻
   Codable 后解码通过，但未在 macOS App target 内调用真实
   `ConfigurationBackupService.backup(from:)`；Volcengine 签名也只与独立推导的
   固定向量比对，未在 Swift 运行时并排逐字节比较。
5. **PWA/浏览器覆盖**：仅 Chrome headless；Safari/WebKit、iOS 安装、强制断网
   SSE 恢复未在本轮复测（前端报告已完成一次 mock 环境验证）。
6. **缓存指标口径**：`cacheHitRate` 只统计 REST 读（`rest` 源），SSE 连接与未来
   MCP/embed/share/metrics 不计；`nextRefreshAt` 未含 ±10% jitter、退避与冷却
   状态，是调度意图的近似值。两者均已在 `API.md` 注明。
7. **构建产物不入库**：根 `.gitignore` 忽略 `dist/`，`docker/backend/dist/index.html`
   仍是占位页；直接 `go build` 不跑 `pnpm build` 时只会内嵌占位页，Dockerfile 会
   在镜像内重建真实前端。验收时先 `pnpm build` 再构建二进制。
8. **设置接口鉴权**：仅管理员会话可写，Cookie 为 `HttpOnly; SameSite=Lax`；未额外
   引入 CSRF token，公网部署仍建议反向代理 + HTTPS（与 README 安全说明一致）。
9. **调度器发现新凭证的时序**：导入后需等 poll 周期或手动 `/refresh`，本轮用
   `/test`/scoped refresh 采集；未单独验证导入事务提交后立即入队。
10. **证据留存**：e2e 的原始 JSON/日志留在临时目录，未入库（其中 full 导出含
    假密钥）；仓库仅保留全假备份夹具、Swift 检查脚本与截图。

## 8. Phase 2 待办（不在本次范围）

- MCP Streamable HTTP（6 Tools + 2 Resources）与 API Token/Scope 管理。
- `/api/v1/trends*`、小时/日 rollup、充值阶跃 ETA、触顶统计、CSV 导出。
- `/metrics` Prometheus 输出与缓存命中/上游调用指标。
- 告警规则引擎与飞书/企微/钉钉/Telegram/Bark/Webhook/SMTP 渠道。
- `/embed`、`/share/:token`、`/badge/*.svg` 与 Homepage/Raycast 接入向导。
- `mytoken-transfer://v1` X25519 局域网拉取。
- Docker buildx 多架构 CI、真实供应商沙箱联调、真实 macOS 备份往返测试、
  Swift 运行时签名逐字节对比、Safari/WebKit 与 PWA 安装回归。

## 9. 复现要点

```bash
# 1) 前端 → Go embed
cd docker/web && pnpm install --frozen-lockfile && pnpm build

# 2) 后端静态检查与测试
cd ../backend
CGO_ENABLED=0 go build ./...
go vet ./...
go test ./... -race

# 3) 本地运行（真实二进制）
MYTOKEN_DATA_DIR="$(mktemp -d)" \
MYTOKEN_MASTER_KEY="$(openssl rand -hex 32)" \
MYTOKEN_ADMIN_PASSWORD='phase1-admin-pass' \
MYTOKEN_ALLOW_PRIVATE_UPSTREAM=true \
MYTOKEN_REFRESH_COOLDOWN_SEC=30 \
PORT=8080 go run ./cmd/mytoken-server

# 4) 备份往返（管理员会话 Cookie 通过 POST /api/auth/login 获取）
curl -b cookies.txt -X POST -H 'Content-Type: application/json' \
  'http://127.0.0.1:8080/api/v1/backup/import?dryRun=true&mode=merge' \
  --data-binary @testdata/backup/phase1-fjord-merge.json
curl -b cookies.txt -X POST -H 'Content-Type: application/json' \
  'http://127.0.0.1:8080/api/v1/backup/import?mode=merge' \
  --data-binary @testdata/backup/phase1-fjord-merge.json
curl -b cookies.txt 'http://127.0.0.1:8080/api/v1/backup/export?mode=full' -o full.json

# 5) Swift Codable 结构兼容检查
swift testdata/swift/ConfigurationBackupCompat.swift full.json
```
