# MyToken Docker Phase 3 · 告警通知引擎与管理页交付报告

- 日期：2026-12-01
- 分支：`dick86114/docker-phase3-alerts`（基线 `dick86114/docker-phase2-e2e` 顶端
  `c13decac`，与本分支起点一致）
- 提交：
  - `e5d1599` `feat(docker): 实现 Phase 3 多渠道告警引擎与管理 API`
  - `b69fb4c` `feat(docker): 新增告警通知管理页与响应式渠道/规则表单`
  - 本报告与截图的 docs 提交
- 改动范围：`docker/backend/`、`docker/web/`、`docs/docker/`。未修改
  `RoutinUsage/`、`android/`；未 push、未创建 PR；未提交任何真实渠道凭证。

## 0. 结论摘要

| 项 | 结果 |
| --- | --- |
| 后端构建 / vet / race 测试 | **通过**：`CGO_ENABLED=0 go build ./...`、`go vet ./...`、`go test ./... -race`（313 个测试 / 13 个包） |
| 前端 lint / 测试 / 构建 | **通过**：`tsc --noEmit`、84 个 Vitest 测试（12 文件）、`pnpm build` |
| 真实二进制 e2e | **通过**：本地 GLM stub → 调度器 → 告警引擎 → HMAC Webhook / SSE / 历史，**21/21 项检查** |
| 告警核心验收 | **通过**：同周期 5×86% 仅 1 条 warning；96% 升级 critical；安静时段、余额/ETA、到期、401、429、恢复通知均有单测 |
| 真实渠道联调 | **部分**：9 种渠道的 payload/签名均由 `httptest` 本地服务器或固定向量验证；未配置飞书/企微/钉钉/Telegram/Bark/Slack/Discord/SMTP 的真实凭证 |
| 浏览器截图 | **通过**：1440 浅/深、390 手机、桌面动态表单、手机规则区，共 5 张 |
| Docker 镜像 | **blocked**：本机无 `docker`/`buildx`，未构建镜像 |

## 1. 后端交付

### 1.1 新包与文件

```text
docker/backend/internal/alerts/
├── types.go          # 渠道/规则类型、阈值与安静时段校验、配置脱敏
├── notifiers.go      # 统一 Notifier 接口与 9 种渠道实现
├── engine.go         # 快照/失败评估、同周期去重、冷却、合并消息、恢复
├── service.go        # 渠道/规则 CRUD、测试发送、历史查询、加密存储
├── engine_test.go    # 去重/升级/安静时段/余额/ETA/到期/401/429/恢复
├── notifier_test.go  # 9 种渠道 payload 与签名（httptest/SMTP stub）
└── service_test.go   # 加密落库、脱敏、更新合并、默认值与校验
```

配套改动：

- `internal/storage/alerts.go`：`alert_channels` / `alert_rules` / `alert_history`
  的 CRUD、去重查询、冷却查询与“仅保留最近 200 条”的裁剪。
- `internal/scheduler`：新增可选 `AlertSink`；成功采集、401/403 熔断、429
  退避与普通失败后同步评估，`nil` sink 时行为不变；评估 panic 不会杀死采集
  worker。
- `internal/crypto`：新增 `NewCipherWithInfo`；告警配置使用独立 HKDF 用途
  密钥 `mytoken-alerts-v1`，不与凭证密文共用密钥。
- `internal/api`：新增管理员告警路由与 `handlers_alerts.go`。
- `cmd/mytoken-server/main.go`：装配 alerts 引擎、SSE Hub、analytics ETA 与
  调度器。
- `API.md`：补齐告警渠道、规则、测试发送、历史与抑制语义。

### 1.2 九种通知渠道

统一 `Notifier` 接口（`Type()` + `Send(ctx, config, message)`）：

| 渠道 | 实现要点 |
| --- | --- |
| 飞书 | 自定义机器人文本消息；可选 `timestamp + "\n" + secret` HMAC-SHA256 签名 |
| 企业微信 | 群机器人 `markdown` 消息，校验 `errcode` |
| 钉钉 | `markdown` + 毫秒 `timestamp` / `sign` 加签（URL 编码 query） |
| Telegram | Bot API `sendMessage`，MarkdownV2 全保留字符转义 |
| Bark | 默认 `level=timeSensitive`，支持 `group`，可突破 iOS 专注模式 |
| Slack | Incoming Webhook，`text` 消息，校验 `ok` |
| Discord | Webhook `content` 消息，接受 2xx/204 |
| 通用 Webhook | JSON 包装 + 始终携带 `X-MyToken-Signature: sha256=<hex HMAC>`，支持自定义 headers |
| SMTP | `net/smtp`；支持 `starttls`（默认）、隐式 `tls`、本地 `none`；支持用户名/密码与多收件人 |

所有渠道配置以 AES-256-GCM 加密后写入 `alert_channels.encrypted_config`；
读取接口只返回脱敏值：URL 缩短为 `scheme://host/…`，token/secret/password/
headers 值替换为 `••••••`。传输错误只保留状态码或去掉 URL 的底层错误，避免
Webhook URL 中的 bot token 进入日志、浏览器或 `alert_history`。

### 1.3 六类规则与防骚扰状态机

| `ruleType` | 触发条件 | 默认值 |
| --- | --- | --- |
| `quota_percent` | 任一 `usedQuota` 指标越线；支持按指标覆盖 | warning 80% / critical 95% |
| `balance_below` | 余额低于币种下限，或 ETA 天数 ≤ `etaDays` | 两者都省略时 `etaDays=3` |
| `reset_warning` | 用量窗口将在 `minutesBefore` 内重置且用量 ≥ `minPercent` | 60 分钟 / 80% |
| `plan_expiry` | `subscriptionEndAt` 进入提醒窗口 | 3 天警告 / 24 小时严重 |
| `auth_failed` | 401/403 熔断，立即 critical | 每凭证每天至多一次 |
| `rate_limit_streak` | 连续 429 达到 `streak` | 3 次 |

- 去重键：`(credential_id, metric_id, cycle_key, severity)`；`cycle_key` 取
  `resetAt`、`balance:<日期>`、`expiry:<时间戳>`、`auth:<日期>` 或
  `rate:<日期>`。同周期 warning 只发一次；已发 warning 后升到 critical 会补推
  一次；已发 critical 后不再降级发 warning。
- 恢复：指标回落至 ≤70% 且本周期曾发过 critical 时，若规则的
  `notifyRecovery=true`，发送一次 `info` 恢复通知；周期重置后自然重新开放资格。
- 安静时段：默认 `23:00–08:00`；warning 暂缓，critical 默认突破
  （规则可设 `allowCritical=false`），`auth_failed` 始终按 critical 处理。
- 冷却：每条规则 `cooldownSec`（默认 3600）之外，引擎另有 30 分钟全局冷却；
  均只抑制 warning，critical 可升级补推。
- 同一轮评估中同账号多指标同时越线时，合并为一条消息、一次投递；历史仍按
  指标各记一行。
- `alert_history` 记录 `sent` / `suppressed` / `failed`，含每个渠道的投递结果
  与错误原因；超过 200 条自动裁剪。`alert_fired` 通过 SSE 广播。

### 1.4 管理 API（均要求管理员会话）

| 方法与路径 | 说明 |
| --- | --- |
| `GET/POST /api/v1/alerts/channels` | 列表（脱敏）/ 新建 |
| `GET/PUT/DELETE /api/v1/alerts/channels/{id}` | 详情 / 合并更新 / 删除 |
| `POST /api/v1/alerts/channels/{id}/test` | 单渠道测试发送 |
| `GET/POST /api/v1/alerts/rules` | 规则列表 / 新建 |
| `PUT/DELETE /api/v1/alerts/rules/{id}` | 整体替换 / 删除 |
| `GET /api/v1/alerts/history?limit=200` | 最近投递记录 |

凭据/令牌不回传明文；未知 ID 为 404，类型/阈值错误为 400
`invalid_alert`，测试发送网关失败为 502 `delivery_failed`。

## 2. 前端交付

- 新增 `#/alerts` 路由与「告警」导航（桌面侧栏 + 手机底栏，底栏改为 6 项）。
- 左栏 7 列：通知渠道列表（名称、类型、脱敏目标、测试/启停/编辑/删除）与
  投递记录（时间、级别色点、账号、消息、状态、渠道、失败原因）。
- 右栏 5 列：触发规则列表（类型、阈值摘要、作用范围、冷却）与编辑表单。
- 渠道表单随类型动态切换字段：飞书/钉钉（Webhook + 签名密钥）、企微、Slack、
  Discord、Telegram（Bot Token + Chat ID）、Bark（URL/级别/分组）、通用
  Webhook（URL + 签名密钥）、SMTP（主机/端口/用户名/密码/发件人/收件人/加密）。
  编辑时 URL 与密钥留空即保持原值。
- 规则表单覆盖阈值、余额/币种/ETA、重置提醒、到期天数/小时、连续限流次数，
  并提供作用范围、冷却秒、安静时段与恢复通知开关。
- SSE `alert_fired` 到达时自动刷新投递记录。
- 复用现有 7 套主题与 12 栅格布局；全站 `text-xs` 及以上、数值等宽；无解释性
  副标题与装饰胶囊。手机端渠道/规则行改为上下布局，按钮不再挤压名称。

## 3. 测试结果

| 命令 | 结果 |
| --- | --- |
| `cd docker/backend && CGO_ENABLED=0 go build ./...` | 通过 |
| `cd docker/backend && go vet ./...` | 通过，无输出 |
| `cd docker/backend && go test ./... -race -count=1` | **313 测试 / 13 包**全部通过（新增 39 个告警相关测试） |
| `cd docker/backend && gofmt -l .` | 无输出 |
| `cd docker/web && pnpm lint`（`tsc --noEmit`） | 通过，0 error |
| `cd docker/web && pnpm test` | **84 测试 / 12 文件**全部通过（新增 10 个告警测试） |
| `cd docker/web && pnpm build` | 通过；JS 280.69 kB / gzip 85.86 kB，CSS 17.81 kB / gzip 4.59 kB，输出 `docker/backend/dist` |

### 3.1 真实二进制 e2e（21/21）

使用当前工作树构建的真实 `mytoken-server`，全程无真实供应商请求：

- 临时 `MYTOKEN_DATA_DIR`、测试主密钥/口令、`MYTOKEN_ALLOW_PRIVATE_UPSTREAM=true`；
- 本地 GLM stub（复用 `testdata/provider-responses/glm.json`，把 5 小时配额改为
  `96%`）作为 `metadata.baseURL`；
- 本地 Webhook 接收器记录原始 body 与 headers。

验证链路：管理员登录 → 创建加密 Webhook 渠道（响应不含 URL 路径/密钥）→
测试发送 → 创建 quota 规则 → 创建 GLM 凭证 → 手动刷新 → 调度器真实采集 →
告警引擎评估 → Webhook 投递（HMAC 与独立计算一致）→ SSE `alert_fired` →
`GET /alerts/history` 返回 1 条 `critical/sent` 且含账号名与规则类型。
结果：**21/21 通过**。驱动脚本含一次性测试口令，按仓库安全规范未入库。

### 3.2 渠道覆盖

| 渠道 | payload / 签名验证 | 真实渠道 |
| --- | --- | --- |
| 飞书 | 固定 timestamp 的签名常量比对 + 文本结构 | 未配置 |
| 企业微信 | markdown 结构 + `errcode` 成功判定 | 未配置 |
| 钉钉 | 毫秒 timestamp / sign 固定向量 + markdown | 未配置 |
| Telegram | `/bot<token>/sendMessage` 路径、MarkdownV2 转义 | 未配置 |
| Bark | `level=timeSensitive`、group、body | 未配置 |
| Slack | `text` 结构与 `ok` 判定 | 未配置 |
| Discord | `content` 结构、204 响应 | 未配置 |
| Webhook | HMAC `sha256=` 独立复算、自定义 header、真实二进制 e2e | 本地接收器 |
| SMTP | 本地 SMTP stub 验证 MAIL/RCPT/DATA、收件人与正文；无 STARTTLS 时报错 | 未配置 |

### 3.3 规则覆盖

| 规则 | 覆盖测试 |
| --- | --- |
| `quota_percent` | 5×86% 仅 1 条 warning；96% 补推 critical；再次 96% 不重复；多指标合并 |
| `balance_below` | 币种下限；ETA ≤ 3 天（注入 ETA 服务） |
| `reset_warning` | 重置窗口与最低用量判定、周期去重 |
| `plan_expiry` | 2 天 → warning；25 小时后 → critical |
| `auth_failed` | 401 即时 critical；同日重复 403 去重 |
| `rate_limit_streak` | 连续 2 次不发、3 次发送、4 次不重复 |
| 恢复通知 | 开关开启时 critical 后 65% 发 `info`；关闭时不发 |
| 安静时段/冷却 | 23:30 warning 抑制、critical 突破；`allowCritical=false` 时 critical 抑制；同周期/全局冷却抑制并记录原因 |
| 无渠道/无规则 | 不写历史、不影响采集；停用渠道不投递 |
| 加密/脱敏/CRUD | 落库无明文、响应无密钥、更新留空保留旧值、非法阈值/URL/类型 400 |
| 历史裁剪 | 205 条插入后仅保留 200 条，最新在前 |

## 4. Phase 3 告警验收项

| 验收项（任务/规范 §10） | 状态 | 证据 |
| --- | --- | --- |
| 同周期 5 次 86% 仅 1 次 warning | 通过 | `TestQuotaWarningDeduplicatesAndCriticalUpgrades` |
| 96% 升级 critical 补推 | 通过 | 同上 |
| 安静时段默认 23:00–08:00 | 通过 | `TestQuietHoursSuppressWarningsButAllowCritical` |
| critical / auth_failed 突破安静时段 | 通过 | 同上 + `TestAuthFailedAndRateLimitStreakRules` |
| 余额下限 / ETA ≤ 3 天 | 通过 | `TestBalanceThresholdAndETARules` |
| 套餐 3 天 / 24 小时 | 通过 | `TestPlanExpiryWarnsThenCriticals` |
| 401 熔断即时告警 | 通过 | `TestAuthFailedAndRateLimitStreakRules` |
| 连续 3 次 429 | 通过 | 同上 |
| 恢复通知开关 | 通过 | `TestRecoveryNotificationOptIn` |
| 多指标合并一条消息 | 通过 | `TestMultipleMetricsMergeIntoOneMessage` |
| 9 渠道 payload/签名 | 通过（本地） | `notifier_test.go` 12 个测试 |
| 渠道配置 AES-256-GCM + 响应脱敏 | 通过 | `TestChannelConfigIsEncryptedAndRedacted`、API 测试 |
| 渠道/规则 CRUD、测试发送、历史 API | 通过 | `alerts_test.go` 4 个测试 |
| 无渠道/无规则不影响采集 | 通过 | `TestNoChannelsOrRulesNeverFailsCollection`、调度器 nil sink 测试 |
| SSE `alert_fired` | 通过 | 真实二进制 e2e；Hub 事件负载含 id/状态/级别 |
| `go test -race` / `CGO=0 build` / `vet` | 通过 | 见 §3 |
| 前端渠道动态字段/规则校验/历史渲染 | 通过 | `alertsForm.test.ts`、`AlertsPage.test.tsx` |
| 前端 lint/test/build | 通过 | 见 §3 |
| 1440 浅/深 + 390 手机截图 | 通过 | §5 |
| 真实渠道联调 | 部分 | 未配置任何真实机器人/邮件账号 |

## 5. 截图

均位于 `docs/docker/preview/`，使用 `VITE_MOCK=1` 构建的演示数据（状态栏显示
「演示数据」，不代表真实连接）：

- `alerts-desktop-light.png`（1440×900）
- `alerts-desktop-dark.png`（1440×900）
- `alerts-mobile-light.png`（390×844）
- `alerts-desktop-light-channel-form.png`（Telegram 动态字段表单）
- `alerts-mobile-rules.png`（手机规则区）

## 6. 风险与限制

1. **真实渠道未配置**：飞书、企微、钉钉、Telegram、Bark、Slack、Discord、SMTP
   仅通过本地 httptest / SMTP stub 与固定签名向量验证，未对真实网关发起请求。
2. **SMTP 加密路径**：本地仅验证了不加密中继与 STARTTLS 缺失时的明确报错；
   隐式 TLS 与真实 STARTTLS 握手/认证未联调。
3. **`reset_warning` 语义**：规范未给出细节，本实现定义为“重置窗口临近提醒”
   （`minutesBefore` + `minPercent`），并在 API.md 与 UI 中明确字段。
4. **冷却固定值**：全局冷却固定 30 分钟，未做成全局设置项；单规则冷却可在
   UI/API 配置（0–604800 秒）。
5. **安静时段时区**：按服务进程本地时区计算，未提供逐渠道时区。
6. **同日去重**：`auth_failed` 与 `rate_limit_streak` 按自然日去重；同一天内
   解除暂停后再次 401 不会重复推送。
7. **投递阻塞**：评估在调度 worker 内同步执行；渠道之间已并发发送、单渠道上限
   20 秒，但网关整体不可达时仍会占用该 worker 约 20 秒。
8. **规则指标覆盖**：后端与 API 支持 `metricOverrides`，当前管理页只暴露统一
   阈值，未提供逐指标覆盖编辑。
9. **恢复通知范围**：仅 `quota_percent` 提供 `notifyRecovery`；余额/到期规则
   暂无恢复通知。
10. **历史噪声**：安静时段/冷却导致的 `suppressed` 行也计入 200 条保留窗口，
    长时间冷却可能挤掉较早的 `sent` 记录。
11. **Docker 镜像**：本机无 Docker，未执行 `docker buildx build` 与容器内
    `/healthz` 验证；构建脚本与依赖未改动。
12. **截图数据**：截图为 mock 演示数据；真实二进制 e2e 只验证 API/投递链路，
    未另拍真实后端截图。
13. **pnpm 版本**：pnpm 12 默认拦截 esbuild 构建脚本，新增
    `docker/web/pnpm-workspace.yaml`（`allowBuilds: esbuild: true`）以便
    `pnpm install --frozen-lockfile` 可复现；旧版 pnpm 会忽略该文件。
