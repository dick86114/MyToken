# MyToken Docker Phase 3 · 集成验收报告

- 日期：2026-12-01
- 集成分支：`dick86114/docker-phase3-integration`（基线 `dick86114/docker-phase2-e2e` 顶端
  `c13decac`，未 push）
- 集成提交：
  - `68caa616` `merge(docker): 集成 Phase 3 告警通知分支`
  - `31780c5e` `merge(docker): 集成 Phase 3 嵌入分享分支`
  - `eb1c7928` `merge(docker): 集成 Phase 3 局域网迁移分支`
  - `c4bf0fd5` `fix(docker): 修正告警消息中的重复用量与余额文案`
  - `50b8c761` `chore(docker): 更新 Phase 3 README 路线图并重建内嵌前端`
  - 本报告与截图的 docs 提交
- 改动范围：`docker/`、`docs/docker/`。未修改 `RoutinUsage/`、`android/`；未
  push、未创建 PR；未连接任何真实供应商、通知渠道或 Mac 迁移会话。

## 0. 结论摘要

| 项 | 结果 |
| --- | --- |
| 三条 Phase 3 分支确认基于 `c13decac` | **通过**：告警 `15b38fd7`、嵌入 `f82c4add`、迁移 `98628a9c` 的 `merge-base` 均为 `c13decac` |
| 按 告警 → 嵌入 → 迁移 顺序集成 | **通过**：三次 `--no-ff` merge，冲突逐个解决 |
| 桌面与手机导航可达全部 7 个入口 | **通过**：桌面侧栏 7 项；手机底栏设计稿 5 项 + 「更多」（迁移、设置），Playwright 实测点击可达 |
| 后端构建 / vet / race 测试 | **通过**：`CGO_ENABLED=0 go build ./...`、`go vet ./...`、`go test ./... -race`，**371 个测试 / 13 个包** |
| 前端 lint / 测试 / 构建 | **通过**：`tsc --noEmit`、**131 个 Vitest / 15 个文件**、`pnpm build` |
| 真实二进制告警 e2e | **通过**：本地 GLM / DeepSeek / OpenCode stub + Webhook 接收器，**77/77 项检查** |
| 嵌入 / 分享 / 徽章 e2e | **通过**：iframe 透明无边框、DOM/Network 无余额与密钥、分享创建/撤销/过期、徽章 SVG、限流 |
| 局域网迁移 e2e | **通过（本地 Mac stub）**：两段式确认、错误码、导入脱敏；**真实 Mac 未连** |
| Phase 1/2 回归 | **通过**：登录、summary、趋势、备份导入导出、`/metrics`、MCP tools 全部无回归 |
| 新页面 Playwright 审查 | **通过**：**68/68 项检查**，1440 浅/深 + 390 手机，无横向溢出、无 <12px、无解释性副标题、无连续圆环（嵌入预览 iframe 内为产品看板自身的分段仪表盘） |
| Docker 镜像构建 | **blocked**：本机未安装 `docker` / `buildx`，未在容器内验证 |

## 1. 集成过程

### 1.1 分支基线

```text
$ git merge-base --is-ancestor c13decac <branch>
告警  dick86114/docker-phase3-alerts   15b38fd7   基于 c13decac
嵌入  dick86114/docker-phase3-embed    f82c4add   基于 c13decac
迁移  dick86114/docker-phase3-transfer 98628a9c   基于 c13decac
```

从 `dick86114/docker-phase2-e2e`（`c13decac`）启动集成分支，按 告警 → 嵌入 →
迁移 顺序 merge，保留三条功能分支的独立历史。

### 1.2 冲突与解决

| 文件 | 冲突原因 | 解决方式 |
| --- | --- | --- |
| `docker/web/src/hooks/useHashRoute.ts` | 告警与嵌入各自新增路由 | `ROUTES` 合并为 `dashboard/trends/mcp/alerts/embed/migration/settings`，两个 hash 均解析 |
| `docker/web/src/components/Sidebar.tsx` | 各自新增「告警」/「嵌入分享」 | 7 项全部保留，顺序对齐 UI 设计稿：总览、趋势、MCP & API、告警、嵌入分享、迁移、设置 |
| `docker/web/src/components/MobileNav.tsx` | 告警改为 6 项，嵌入改为 5 项 | 手机底栏取设计稿前 5 项（总览、趋势、MCP、告警、嵌入），新增「更多」菜单承载迁移、设置 |
| `docker/web/src/components/Icons.tsx` | 各自新增图标 | 同时保留 `alerts`、`embed`，新增 `more` |
| `docker/web/src/layout/AppShell.tsx` | 各自新增页面分支 | 两个路由分支合并，`alerts`、`embed`、`migration` 均可达 |
| `docker/backend/internal/api/server.go` | 管理员路由块与 `New()` 返回值冲突 | 告警路由与分享路由并列注册；`LANReceiver` 默认构造 + `indexHTML` 注入同时保留 |
| `docker/backend/internal/api/api_test.go` | 告警测试环境与嵌入 `configure` 钩子冲突 | 先构造 analytics + 告警引擎，再交给 `deps` 与 `configure` 钩子 |
| `docker/web/src/api/client.ts` | 两个分支新增 mock import | 分享与迁移 mock 全部保留 |
| `docker/backend/API.md` | 两分支分别声称功能「未实现」 | 删除过期的 “Not implemented yet”，按集成后的真实路由重写 |
| `docker/backend/dist/index.html` | 两次前端构建的 hash 不同 | 冲突按构建产物处理，最终在集成树执行 `pnpm build` 重新生成 |

`docker/backend/internal/storage`、`internal/auth`、`main.go` 的装配没有产生语义冲突：
告警引擎、分享存储、LAN receiver 与原有 Phase 1/2 依赖同时存在。

### 1.3 集成中的修复

- 告警消息原本会输出「5 小时用量 用量 86%」「余额：余额 110.5 CNY…」；集成时
  在 `internal/alerts/engine.go` 去掉重复词。指标标签已以「量/额度」结尾时不追加
  「用量」，其余标签仍保留「用量」以满足既有测试与可读性。这是用户可见的文案变化，
  已由 371 个后端测试与真实二进制 e2e 覆盖。
- `API.md` 删除三条分支各自遗留的 “Not implemented yet” 过期段落，改为集成后的真实
  路由说明。
- `README.md` 的「未实现」路线图更新为 Phase 3 已实现列表，并保留真实渠道/真实 Mac
  仍需联调的说明。
- 三条功能分支的 `docs/docker/phase3-*-report.md` 保留其交付时的分支视角；导航与
  验证口径以本集成报告为准。

### 1.4 导航集成

- **桌面**：侧栏 7 项全部直达（总览、趋势、MCP & API、告警、嵌入分享、迁移、设置）。
- **手机**：底栏保持 UI 设计稿的 5 项主功能（总览、趋势、MCP、告警、嵌入），第 6 个
  「更多」按钮打开两项菜单（迁移、设置）。底栏仍是 5 个主功能 + 1 个导航控制，
  不新增说明性文案，所有入口不丢失。
- Playwright 在 390px 宽度下验证：底栏标签为
  `总览 / 趋势 / MCP / 告警 / 嵌入 / 更多`；点击「更多」出现 `迁移 / 设置`，两项均可进入
  对应页面。

## 2. 构建与单元测试

| 命令（工作目录） | 结果 |
| --- | --- |
| `docker/backend`: `CGO_ENABLED=0 go build ./...` | 通过 |
| `docker/backend`: `CGO_ENABLED=0 go vet ./...` | 通过，无输出 |
| `docker/backend`: `CGO_ENABLED=0 go test ./... -race -count=1` | **371 passed / 13 packages，0 fail** |
| `docker/backend`: `gofmt -l .` | 无输出 |
| `docker/web`: `pnpm install --frozen-lockfile` | 通过（pnpm 12，`allowBuilds: esbuild`） |
| `docker/web`: `pnpm lint`（`tsc --noEmit`） | 通过，0 error |
| `docker/web`: `pnpm test` | **131 passed / 15 files，0 fail** |
| `docker/web`: `pnpm build` | 通过：JS 307.59 kB / gzip 92.83 kB，CSS 18.80 kB / gzip 4.77 kB |

> 本机输出处理器会把 `pnpm lint` 的 JSON 结果误报为
> `ESLint output (JSON parse failed…)`；直接执行 `tsc --noEmit` 与
> `rtk bypass pnpm lint` 的退出码均为 0，属于环境输出包装问题，不是类型错误。

## 3. 真实二进制 e2e（77/77）

### 3.1 环境

- 使用当前集成树构建的真实 `mytoken-server`
  （`CGO_ENABLED=0 go build -trimpath ./cmd/mytoken-server`）。
- 每次运行使用新的临时 `MYTOKEN_DATA_DIR`、随机主密钥与一次性测试口令；
  `MYTOKEN_REFRESH_COOLDOWN_SEC=0`、`MYTOKEN_ALLOW_PRIVATE_UPSTREAM=true`、
  `MYTOKEN_METRICS_ENABLED/PUBLIC=true`。
- 告警渠道只配置本机 Webhook 接收器；GLM 使用本地 HTTP stub；DeepSeek 与
  OpenCode 使用本地 CONNECT/TLS stub（见 §3.6），全程没有真实上游请求。
- 驱动脚本含一次性测试口令，按仓库安全规范未提交。

### 3.2 告警（真实二进制 + 本地 stub）

| 检查 | 结果 | 证据 |
| --- | --- | --- |
| 渠道 CRUD | 通过 | 创建 Webhook 201、列表 1 条、更新保留未填密钥、删除 204 |
| 响应脱敏 | 通过 | 响应不含 `e2e-secret` 或 Webhook 路径；Secret 显示 `••••••` |
| 测试发送 | 通过 | `POST /alerts/channels/{id}/test` → `sent:true`；接收器收到请求，`X-MyToken-Signature` 独立 HMAC 复算一致，自定义 Header 保留 |
| 同周期 5×86% | 通过 | 5 次真实采集后历史仅 1 条 `warning/sent`，Webhook 仅 1 条 warning |
| 96% 升级 | 通过 | 同周期新增 1 条 `critical/sent`，消息含 `96%`，Webhook 收到 critical |
| 恢复通知 | 通过 | 回落到 65% 后新增 1 条 `info/sent`「已恢复至 65%」 |
| 安静时段 | 通过 | 覆盖当前时刻的规则将 warning 记为 `suppressed/quiet_hours` 且不投递；96% critical 仍投递 |
| 余额 | 通过 | DeepSeek stub 余额 110.5 CNY 低于 200，历史 `余额：110.5 CNY 低于 200` |
| 到期 | 通过 | OpenCode stub 48h → warning，20h → critical，cycleKey 随 `subscriptionEndAt` 变化 |
| 401 | 通过 | GLM stub 401 → `auth_failed/critical/sent`，凭证 `autoPaused=true` |
| 429 连续 | 通过 | 3 次真实 429（`Retry-After: 1`）→ 1 条 `rate_limit_streak` warning |
| 投递记录 API | 通过 | 最新在前、含逐渠道结果与策略抑制原因；`limit=0` 返回 400 |

### 3.3 嵌入 / 分享 / 徽章（真实二进制）

| 检查 | 结果 | 证据 |
| --- | --- | --- |
| `/embed` 响应头 | 通过 | CSP `frame-ancestors *`、`X-Frame-Options: ALLOWALL`、`Cache-Control: no-store` |
| 参数注入 | 通过 | `window.__MYTOKEN_EMBED__` 含 `transparent:true`、`hideBalance:true`、`theme:fjord` |
| 匿名摘要 | 通过 | `/api/v1/embed/summary` 返回账户；无 `keySuffix`/`maskedSecret`/`baseURL`/`lastError`/`balanceValue`/`110.5`/密钥 |
| hideBalance 对照 | 通过 | `hideBalance=false` 时余额字段仍存在，证明过滤由服务端执行 |
| 分享创建 | 通过 | 仅创建响应返回一次 `ms_...`；列表不含 token 或 hash |
| 分享数据 | 通过 | 仅返回选定的 DeepSeek 账户；`hideBalance` 时无货币值 |
| 分享更新 / 撤销 | 通过 | 关闭 hideBalance 后余额恢复；撤销后页面与数据均 404 |
| 分享过期 | 通过 | `expiresAt` 到期后页面与数据均 404 |
| 未知分享 | 通过 | 与过期/撤销一致的 404 |
| 徽章 | 通过 | `image/svg+xml`、`max-age=60`；含指标、不含账号名/密钥；`hideBalance=true` 不出现余额；缺失 404 |
| 匿名限流 | 通过 | 同 IP 固定窗口预算耗尽后 `/badge/summary.svg` 返回 429 + `Retry-After`（本次运行第 117 次请求触发，此前嵌入/分享/徽章请求已占用同一 IP 预算） |

### 3.4 局域网迁移（真实二进制 + 本地 Mac stub）

| 检查 | 结果 | 证据 |
| --- | --- | --- |
| 预览 | 通过 | `total 4 / importable 3 / skippedWithoutSecret 1`，返回确认码 `482193`，不写库 |
| 确认码错误 | 通过 | 409 `code_mismatch`，pending 保留 |
| 确认导入 | 通过 | 确认响应 `imported:3 / added:3 / skipped:1`，凭证列表中可查到 3 个新凭证 |
| 密钥落库 | 通过 | GLM/DeepSeek 的 `keySuffix` 为 `5678/1234`，响应无明文密钥 |
| 火山元数据 | 通过 | `accessKeyID` 写入 metadata，secret 加密 |
| 过期 URI | 通过 | 410 `expired` |
| 公网地址 | 通过 | `8.8.8.8` → 400 `public_address_rejected` |
| 不可达 | 通过 | 关闭端口 → 502 `unreachable` |
| 非法 URI | 通过 | 400 `invalid_uri` |

### 3.5 回归（Phase 1/2）

| 路径 | 结果 |
| --- | --- |
| 管理员登录 / 会话 Cookie | 通过 |
| `GET /api/v1/summary`（账户 + KPI） | 通过 |
| `GET /api/v1/trends?range=7d&compare=1` | 通过 |
| `GET /api/v1/backup/export?mode=masked`（无明文密钥） | 通过 |
| `GET /api/v1/backup/export?mode=full` + `POST /import?dryRun=true` | 通过 |
| `GET /metrics`（Prometheus 文本） | 通过 |
| API Token 创建 / 撤销 | 通过 |
| MCP `initialize` / `tools/list` / `tools/call get_usage_summary` | 通过 |

### 3.6 关于 DeepSeek / OpenCode 的本地 stub

这两个 Adapter 按产品设计只使用内置 SaaS 域名，不读取 `metadata.baseURL`；为了在
不访问真实上游的前提下驱动真实二进制，e2e 在子进程环境中设置了本地 CONNECT 代理
（`HTTPS_PROXY=127.0.0.1:18085`）、一次性测试 CA（`SSL_CERT_FILE`）与
`GODEBUG=x509sslcertoverrideplatform=1`。代理只对 `api.deepseek.com` 与
`opencode.ai` 返回本地 JSON，其他目标一律 403，从不转发到公网。该代理与证书均只
存在于 `/tmp`，未进入仓库，也不改变产品运行方式。

## 4. Playwright 页面审查（68/68）

审查对象为集成后的真实后端（本地 stub 数据）与真实构建前端：

- 视口：1440×1000（浅色 / 深色，DPR 2）、390×844（手机，DPR 2）。
- 页面：告警、嵌入分享、迁移与备份；另含匿名 `/embed`、`/share`。

| 检查 | 结果 | 证据 |
| --- | --- | --- |
| 无横向溢出 | 通过 | 7 个页面视图 `scrollWidth - innerWidth ≤ 1px` |
| 无 <12px 文本 | 通过 | 所有可见文本节点计算字号 ≥ 12px |
| 无解释性副标题 | 通过 | `h2 + p` / `h3 + p` 可见数量为 0 |
| 无连续圆环 | 通过 | 新页面 `svg[data-focus-ring]` = 0，圆形元素无 `stroke-dasharray`；嵌入预览 iframe 内是产品看板本身的分段仪表盘 |
| 桌面 7 项导航 | 通过 | 侧栏标签与顺序完全匹配 |
| 手机 5+更多导航 | 通过 | 「更多」菜单含迁移/设置，点击后分别到达「迁移与备份」「设置」 |
| iframe 无边框 | 通过 | 父页面 iframe 边框 0；嵌入根节点 `border-top-width: 0px` |
| iframe 透明 | 通过 | iframe 内 html/body/.embed-root 背景均为 `rgba(0, 0, 0, 0)`；PNG `hasAlpha=yes` |
| iframe 无铬 | 通过 | 无 `nav/aside/header`；无登录或管理导航 |
| 嵌入 DOM/Network 无余额与密钥 | 通过 | 页面文本无 `110.5`/`sk-`；`/api/v1/embed/summary` 响应不含余额、密钥、baseURL、metadata |
| 分享页只读 | 通过 | 无管理导航，hideBalance 生效 |

截图（`docs/docker/preview/`，均为集成后真实构建）：

| 文件 | 尺寸 |
| --- | --- |
| `phase3-integration-alerts-desktop-light.png` | 2880×2000（1440×1000 @2x） |
| `phase3-integration-alerts-desktop-dark.png` | 2880×2000 |
| `phase3-integration-alerts-mobile-light.png` | 780×1688（390×844 @2x） |
| `phase3-integration-embed-desktop-light.png` | 2880×2000 |
| `phase3-integration-embed-desktop-dark.png` | 2880×2000 |
| `phase3-integration-embed-mobile-light.png` | 780×1688 |
| `phase3-integration-embed-transparent.png` | 1800×840，透明背景 |
| `phase3-integration-migration-desktop-light.png` | 2880×2000 |
| `phase3-integration-migration-desktop-dark.png` | 2880×2000 |
| `phase3-integration-migration-mobile-light.png` | 780×1688 |
| `phase3-integration-share-desktop-light.png` | 1800×840 |

## 5. Phase 3 验收清单

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| 三条功能分支基于 Phase 2 顶端集成 | 通过 | `merge-base` 均为 `c13decac` |
| 告警 → 嵌入 → 迁移 顺序合并 | 通过 | 三次 merge commit |
| 导航/路由冲突解决，桌面手机全入口可达 | 通过 | §1.4、Playwright 导航检查 |
| 后端路由、API.md、README、storage/auth 冲突 | 通过 | §1.2、§2 |
| 后端 CGO=0 build / vet / race test | 通过 | 371 tests / 13 packages |
| 前端 install / lint / test / build | 通过 | 131 tests / 15 files |
| 告警：5×86% 仅 1 条 warning | 通过 | 真实二进制 e2e |
| 告警：96% 升级 critical | 通过 | 真实二进制 e2e |
| 告警：安静时段 | 通过 | suppressed/quiet_hours；critical 突破 |
| 告警：余额 / 到期 / 401 / 429 | 通过 | 真实二进制 e2e（本地 stub） |
| 告警：恢复通知 | 通过 | 65% → info |
| 告警：渠道 CRUD / 测试发送 / 历史 | 通过 | 真实二进制 e2e |
| 嵌入：透明 iframe、无余额与密钥 | 通过 | Playwright DOM/Network + PNG alpha |
| 分享：创建 / 撤销 / 过期 404 | 通过 | 真实二进制 e2e |
| 徽章：SVG 头与内容 | 通过 | 真实二进制 e2e |
| 匿名限流 | 通过 | 窗口预算耗尽后 429（本次第 117 次） |
| 迁移：两段式确认与导入 | 通过（本地 stub） | 真实二进制 + Go Mac stub |
| 迁移：过期 / 确认码错误 / 公网拒绝 | 通过 | 410 / 409 / 400 |
| 真实 Mac 端迁移 | **部分 / 未连** | 环境没有可用 Mac 迁移会话；协议由共享向量与 stub 固定 |
| Phase 1/2 回归 | 通过 | 登录、summary、趋势、备份、MCP、metrics |
| Playwright 1440 浅/深 + 390 审查 | 通过 | 68/68 |
| 验收报告与截图 | 通过 | 本文件与 §4 |
| 修复集成问题 | 通过 | `c4bf0fd5`、`50b8c761` |
| 真实通知渠道（飞书/企微/钉钉/Telegram/Bark/Slack/Discord/SMTP） | **部分 / 未配置** | 9 种渠道的 payload/签名由单测与本地接收器覆盖；无真实凭证 |
| Docker 镜像构建与容器内健康检查 | **blocked** | 本机无 `docker` / `buildx`；Dockerfile 未改动 |

## 6. 风险与已知限制

1. **真实通知渠道未配置**：所有真实机器人/邮件凭证均未接入；Webhook 的 HMAC、
   自定义 Header 与本地接收器已实测，其他渠道仅由单元测试与固定签名向量覆盖。
2. **真实 Mac 迁移未连**：只验证了按 `shared/transfer-schema` 实现的本地 Go stub。
   实机失败时优先检查 Docker 主机到 Mac LAN IP 的可达性、二维码是否过期，以及
   HKDF/AAD 字符串。
3. **Docker 镜像 blocked**：本机没有 Docker，未执行 `docker buildx build` 与容器内
   `/healthz`；Dockerfile 与 Compose 未被三条分支修改。
4. **匿名入口需要前置 ACL**：`/embed`、`/share`、`/badge` 按设计匿名可读，仅有
   120 次/分钟的内存限流；公网部署应在前置反向代理配置访问控制、HTTPS 与日志脱敏。
5. **e2e 的 TLS stub 是测试工具**：DeepSeek/OpenCode 的本地代理与测试 CA 仅用于
   驱动真实二进制，不随仓库发布，也不改变运行时行为。
6. **迁移偏好未应用**：包内 `preferences` 已校验但不导入；pending 仅在内存、
   5 分钟过期、单次消费；64 KiB 行上限沿用 wire contract。
7. **导入后不立即刷新**：迁移与备份导入都只写库，新凭证等待下一调度周期或手动刷新。
8. **告警投递为同步执行**：单渠道 20s 超时；真实网关整体不可达时会占用一个采集
   worker，最多约 20s。
9. **截图数据为本地 stub**：账户名、余额和确认码均为测试数据，不代表真实用户环境。
10. **`dist/assets/*` 按既有约定不入库**：仓库只跟踪 `docker/backend/dist/index.html`；
    全新 checkout 需先构建前端再 `go build`，Dockerfile 已按此顺序执行。
11. **pnpm 版本差异**：pnpm 12 默认拦截 esbuild 构建脚本；`pnpm-workspace.yaml`
    的 `allowBuilds` 保持可复现。
12. **未 push、未创建 PR**：等待维护者审查后再推送。

## 7. 复现要点

```bash
# 构建
cd docker/web && pnpm install --frozen-lockfile && pnpm lint && pnpm test && pnpm build
cd ../backend && CGO_ENABLED=0 go build ./... && CGO_ENABLED=0 go vet ./... \
  && CGO_ENABLED=0 go test ./... -race

# 真实二进制 e2e（需本地 stub 与临时数据目录；仓库不包含测试脚本）
MYTOKEN_DATA_DIR="$(mktemp -d)" \
MYTOKEN_MASTER_KEY="$(openssl rand -hex 32)" \
MYTOKEN_ADMIN_PASSWORD='<一次性测试口令>' \
MYTOKEN_ALLOW_PRIVATE_UPSTREAM=true \
MYTOKEN_REFRESH_COOLDOWN_SEC=0 \
PORT=8080 ./mytoken-server
```

真实 Mac 联调：macOS「设置 → 迁移到其他设备」生成二维码后复制
`mytoken-transfer://v1?...`，粘贴到 Docker「迁移」页，确认 Docker 主机可访问二维码中
的 `host:port`，比对 6 位确认码后确认导入。
