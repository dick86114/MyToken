# MyToken Docker Phase 2 · 前后端集成验收报告

- 日期：2026-12-01
- 分支：`dick86114/docker-phase2-e2e`（Orca 工作树；任务指定的
  `dick86114/feat-docker-phase2-mcp` 与本分支顶端同为 `c3207fe2`）
- 集成分支基线：`bcec6b4b`（当前 `origin/master`，与分支的 merge-base 相同；
  master 未前进，本轮无需 rebase）
- 历史保持线性：`bcec6b4b` → Phase 1 集成（`988a63aa`…`e61b0f58`）→ 趋势
  （`105d4b7e`、`a03deab5`）→ MCP/Token/Metrics（`f7f44946`、`17ac9ca3`、
  `c3207fe2`）→ 本轮修复（`e4b73305`、`580f7015`）→ 本报告
- 已验证的修复提交：
  - `e4b73305` `style(docker): 对齐 main.go 的 gofmt 格式`
  - `580f7015` `fix(docker): 绑定 MCP 会话到创建它的 Token 并回显协商协议版本`
- 改动范围：`docker/backend/`、`docs/docker/`。未修改 `RoutinUsage/`、
  `android/`，未 push、未创建 PR，未提交任何真实密钥或个人数据。

## 0. 结论摘要

| 项 | 结果 |
| --- | --- |
| 后端构建 / vet / race 测试 | **通过**：`CGO_ENABLED=0 go build ./...`、`go vet ./...`、`go test ./... -race`（274 个测试、12 个包） |
| 前端 lint / 测试 / 构建 | **通过**：`tsc --noEmit`、74 个 Vitest 测试、`pnpm build`（输出 `../backend/dist`） |
| 真实二进制 e2e | **通过**：180 条记录（177 项检查通过 + 3 条 INFO）、0 失败（临时数据目录 + 本地 provider stub + 黑洞代理） |
| 官方 MCP 客户端兼容 | **通过**：官方 TypeScript SDK 1.32.2 与 mcporter 0.7.3 均完成 initialize / tools / resources 全链路 |
| 浏览器验收 | **通过**：趋势页与 MCP & API 页，1440 浅/深 + 390 手机；39 项 DOM 规则与交互检查全部通过 |
| Docker 镜像 / Compose | **blocked**：本机无 `docker`/`buildx`，未构建镜像 |

## 1. 集成构建

| 命令 | 结果 |
| --- | --- |
| `cd docker/web && pnpm install --frozen-lockfile` | 通过 |
| `cd docker/web && pnpm lint`（`tsc --noEmit`，直接调用 `./node_modules/.bin/tsc`） | 通过，0 error |
| `cd docker/web && pnpm test` | 10 文件 / **74 测试**通过 |
| `cd docker/web && pnpm build` | 通过；`index.html` 1.37 kB、CSS 17.32 kB、JS 255.00 kB / gzip 78.83 kB，输出到 `docker/backend/dist` |
| `cd docker/backend && CGO_ENABLED=0 go build ./...` | 通过 |
| `cd docker/backend && go vet ./...` | 通过，无输出 |
| `cd docker/backend && go test ./... -race` | **274 测试 / 12 包**全部通过 |
| `gofmt -l .` | 无输出（本轮修复了 `cmd/mytoken-server/main.go` 的对齐） |
| `CGO_ENABLED=0 go build -trimpath -o mytoken-server ./cmd/mytoken-server` | 通过；e2e 使用该真实二进制 |

> 注：`-race` 需要 CGO，与 `CGO_ENABLED=0` 构建检查分开执行；`go build`
> 内嵌的前端产物来自同一次 `pnpm build`。

## 2. 真实二进制 e2e 方法

为避免任何真实供应商请求，e2e 全程使用：

- 临时 `MYTOKEN_DATA_DIR`、测试主密钥（32 字节）、测试管理员口令；
- 本地 stub `127.0.0.1:18081`，直接返回
  `docker/backend/testdata/provider-responses/{glm,newapi}.json` 的夹具响应，
  并逐路径计数请求；
- `HTTPS_PROXY/HTTP_PROXY=http://127.0.0.1:9`（黑洞）、
  `NO_PROXY=127.0.0.1,localhost`，DeepSeek/Routin 等固定域名凭证保持停用；
- `TZ=UTC`、`MYTOKEN_METRICS_ENABLED=true`、
  `MYTOKEN_REFRESH_COOLDOWN_SEC=30`；导入后将 GLM/New API 的
  `refreshIntervalSec` 设为 `86400`，避免定时采集污染读路径计数；
- 两段式运行：**Phase A** 完成认证、设置、备份导入、真实 Adapter 采集、
  Token/Scope、MCP、/metrics、1000 次读；随后停止进程，用 SQLite 注入
  90 天合成历史与充值阶跃样本；**Phase B** 重启同一数据目录，让真实
  analytics 启动补跑生成 hourly/daily rollup，再验证趋势/ETA/CSV 与 MCP；
  **Phase C** 另起实例验证 metrics 关闭、metrics 公开、首访初始化。

e2e 驱动与浏览器脚本放在仓库外临时目录（内含一次性测试 Token，故不入库）；
仓库只提交截图与报告。最终一轮：**180 条记录（177 PASS + 3 INFO），0 失败**。

## 3. Phase 2 验收清单

状态口径：**通过** / **部分** / **blocked**。

### 3.1 趋势、聚合与 ETA

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| 成功采集按指标写 `usage_samples_raw`，失败不写 | 通过 | 单测 `TestSuccessfulRefreshPersistsUsageSamples`、`TestFailedRefreshDoesNotPersistUsageSamples`；e2e `/test` 后 `usage_samples_raw` 21 条（GLM 9 + New API 12） |
| 00:15（TZ）聚合、启动补跑、水位线 + upsert 幂等 | 通过 | 单测 `rollup_test.go`；e2e 重启后回填出 **hourly 488 / daily 95** 行 |
| raw 7d / hourly 90d / daily 365d / audit 14d + WAL checkpoint | 通过 | `internal/analytics/rollup_test.go`、`storage` 保留测试；e2e 重启日志与行数 |
| 24h/7d/30d/90d 降采样 | 通过 | e2e `GET /api/v1/trends`：24h `45` 点 / 300s / `raw`；7d `154` 点 / 3600s / `raw`；30d `120` 点 / 21600s / `mixed`；90d `90` 点 / 86400s / `mixed`；`empty=false` |
| 周期锯齿、80%/95% 参照、近 7 天触顶去重 | 通过 | e2e 构造同一 reset 周期 `94% → 96%`，四个 range 均 `hitCount=1`；单测 `TestCountHitsDeduplicatesWithinCycle` 等 |
| 充值阶跃不计消耗、加权日均与 ETA | 通过 | 构造 7 天余额序列（4/8/8/6/12/12/12 消耗，第 4 天 +100 充值）：API `dailyBurn=10.075`、`estimatedRemainingDays=43`、`currentBalance=438 CNY`、`rechargeDelta7d=100`、`consumed7d=62`，与按 Go 算法独立模拟值逐字段一致；`dailyBurn` 8 根柱（区间首日为部分日）充值柱恰为 100 |
| `get_usage_trend` 复用同一分析结果 | 通过 | MCP `get_usage_trend` 30d 返回 120 点 / `mixed` / `hitCount=1`；余额 7d ETA 与 REST 完全一致 |
| `export.csv` 各 range | 通过 | e2e 7d：154 数据行 + 表头，`Content-Disposition: attachment; filename="mytoken-trends-7d-20261201.csv"`；24h：45 数据行 |
| 读路径零上游 | 通过 | 全部趋势请求前后 stub 计数 `{}`；handler 只经 `analytics.Service` 读 SQLite |

> ETA 的 <5% 误差在**采样点对齐的构造序列**上验证；充值/消费落在同一采样
> 间隔内的真实抖动仍是已知限制（见 §7）。

### 3.2 MCP Server、Token 与 Scope

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| `POST /mcp` initialize / 通知 / 错误码 | 通过 | e2e：initialize 返回 `Mcp-Session-Id`、`protocolVersion=2025-03-26`；通知 202；batch `-32600`、非法 JSON `-32700`、未知方法 `-32601`、未知工具 `-32602` |
| 6 Tools | 通过 | `tools/list` 顺序与名称完全一致；逐个调用通过：`get_usage_summary`（4 账户、routing 3 条、`upstreamCallsSavedToday≥1000`）、`get_account_detail`（9 指标 + allowedModels）、`get_usage_trend`、`list_alerts`、`get_provider_capabilities`（8 家）、`trigger_refresh` |
| 2 Resources | 通过 | `resources/list` 返回 `mytoken://summary`、`mytoken://alerts/active`；`resources/read` 的 summary 含 accounts/kpis/routing/settings，alerts 含 `alerts` + `note` |
| Bearer `mt_` 鉴权 | 通过 | e2e：`/mcp` 无 Token → 401、未知 Token → 401；无 `mcp` scope → 403；`trigger_refresh` 无 `refresh` → JSON-RPC `-32003` + `requiredScope:"refresh"`；单测 `TestMCPAuthAndSessionHeaders` |
| `trigger_refresh` 30s 冷却 | 通过 | 第一次 `accepted:true` 且 stub 计数增加；第二次 `accepted:false, reason=cooldown_active, 29s`，期间 stub 计数不变；REST `/refresh` 共享同一冷却（28s） |
| Token 一次性明文 / 哈希存储 / 列表脱敏 | 通过 | 创建 201 仅返回一次 `mt_` + 43 字符；列表无 plaintext/hash；`keySuffix`/`maskedSecret` 均脱敏 |
| 过期 / 撤销 | 通过 | 过期 Token 立即 401；撤销 204 后 401，列表保留 `revoked:true`；`lastUsedAt` 正常记录（每 Token 每分钟最多写一次） |
| `allowed_credential_ids` 限制 | 通过 | REST summary 仅返回指定账户；单账户/趋势越权 403；MCP summary 过滤、detail/trend 返回 `isError`；全量 refresh 403，指定允许账户 refresh `accepted:true`，且 stub 仅 GLM 路径 +5、New API +0 |
| 会话与协议版本（本轮修复） | 通过 | 会话绑定创建它的 Token：另一 `mcp` Token 复用返回 404；`initialize` 协商 `2025-06-18` 时响应头与结果均为 `2025-06-18`；单测 `TestMCPAuthAndSessionHeaders` |
| 官方 MCP 客户端兼容 | 通过 | 官方 `@modelcontextprotocol/sdk` 1.32.2：initialize 协商为 `2025-03-26`（SDK 接受）→ 6 tools 全调用 → 2 resources → trigger_refresh 冷却 → 未知工具 `-32602`；`mcporter` 0.7.3 `call mytoken.get_usage_summary` 返回 4 账户 |
| Antigravity / Claude Code 实机挂载 | **部分** | 本环境未安装/未配置上述客户端；已用官方 SDK + mcporter 完成同协议验证（见 §6 风险 1） |

### 3.3 `/metrics`

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| 开关关闭 → 404（JSON，不回退 SPA） | 通过 | 独立实例 `MYTOKEN_METRICS_ENABLED=false`：`404 {"error":{"code":"not_found",...}}` |
| 启用后匿名 401 / 错 scope 403 | 通过 | 启用实例：匿名 401；`read` Token 403；`metrics` Token 200 |
| Prometheus 文本与指标名 | 通过 | `Content-Type: text/plain; version=0.0.4`；`mytoken_usage_percent`、`mytoken_balance_amount`、`mytoken_credential_status`、`mytoken_last_refresh_timestamp_seconds`、`mytoken_cache_hits_total`；GLM 使用率 42.5、GLM 状态 1、Routin stale 0、DeepSeek 余额 438、`source="rest"/"mcp"` 命中数正确 |
| `MYTOKEN_METRICS_PUBLIC=true` 内网免密 | 通过 | 独立实例匿名 200 |

> 规范 §6.2 的表格里写的是 `mytoken_quota_used_ratio` / `mytoken_up_status`，
> 与 PRD（`mytoken_usage_percent` / `mytoken_credential_status`）及
> `API.md` 不一致。本实现以更详细的 PRD 与已交付契约命名为准，未在验收
> 阶段改名；建议后续统一规范措辞（见 §7 风险 10）。

### 3.4 读路径零上游与并发

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| 1000 次 summary/MCP 读取，上游增量 0 | 通过 | 500 次 `GET /api/v1/summary`（read Token）+ 500 次 MCP `get_usage_summary`，10 并发，全部 200，耗时 0.3s；stub 计数 `{}`（增量 0）；`cache_hit_daily` `rest` 4→504、`mcp` 0→500；`kpis.cacheHitRate` 98.5%（浏览器侧栏同值） |
| 1000 次读期间无定时采集干扰 | 通过 | 导入后把 GLM/New API `refreshIntervalSec` 设为 86400，调度器首轮只登记下次运行时间，不发请求 |

### 3.5 前端页面

| 验收项 | 状态 | 证据 |
| --- | --- | --- |
| 趋势页（账户/全部对比/24h/7d/30d、周期/余额图、ETA/触顶/可用率） | 通过 | 真实后端 + 注入历史；1440 浅/深与 390 手机截图；KPI 文本含「当前水位 / 近 7 天触顶 / 24h 可用率 / 最近异常」；SVG 图表与 80/95 参照线可见 |
| MCP & API 页（Token 列表/表单/接入片段/REST 表/Tool 调试） | 通过 | 真实后端截图；Token 创建后一次性明文展示、复制按钮写入剪贴板（长度 46 校验通过）、明文不写 localStorage、调试器预填并真实发送 `get_usage_summary`，显示 `content.text` 结果；撤销后行显示「已撤销」 |
| CSV 下载 | 通过 | 浏览器点击 `CSV` 触发下载 `mytoken-trends-7d-20261201.csv`，表头与 154 行数据正确 |
| 无横向溢出 | 通过 | 1440/390 全部页面 `scrollWidth == innerWidth` |
| 无 `<12px` 文本 | 通过 | 遍历可见文本节点，五个页面状态均为 0 个 offender |
| 无连续圆环 | 通过 | `svg[data-focus-ring]` 为 0（本轮页面不含仪表盘），圆形元素无 `stroke-dasharray`；趋势图仅虚线参照线（`line`），非圆环 |
| 无解释性副标题 / 装饰胶囊 | 通过 | h1/h2 后无长说明 `<p>`；无带文本的装饰性 `rounded-full` 元素 |
| 桌面 1440 浅/深、手机 390 | 通过 | 7 张截图，见 §4 |

> 截图中显示的 Token 明文已替换为 `mt_••••…` 占位后再截图（提交物不含任何
> 可用 Token）；截图前的自动化校验使用真实明文完成复制与调试器调用。

## 4. 截图

| 文件 | 视口 / 倍率 | 内容 |
| --- | --- | --- |
| `preview/phase2-integration-trends-desktop-light.png` | 1440×1000 @2x | GLM 账户、7 天锯齿、80/95 参照线、触顶 1 次、可用率 84.6%、最近异常 |
| `preview/phase2-integration-trends-desktop-dark.png` | 1440×1000 @2x | 同一页面 fjord 深色 |
| `preview/phase2-integration-trends-mobile-light.png` | 390×844 @2x | 单列、2×2 KPI、底部 5 项导航 |
| `preview/phase2-integration-mcp-desktop-light.png` | 1440×1400 @2x | Token 一次性展示（已脱敏）、Token 列表、MCP 接入片段、REST 端点、Tool 调试真实响应 |
| `preview/phase2-integration-mcp-desktop-dark.png` | 1440×1400 @2x | 同一页面 fjord 深色（含新建 Token 与调试响应） |
| `preview/phase2-integration-mcp-mobile-light.png` | 390×1000 @2x | 手机端 MCP 页顶部（标题、Token 列表/表单、接入片段） |
| `preview/phase2-integration-mcp-mobile-debugger.png` | 390×1000 @2x | 手机端 REST 表与 Tool 调试响应 |

截图数据：GLM/New API 快照由真实 Adapter 经本地 stub 采集；90 天历史与
DeepSeek 余额序列为写入临时 SQLite 的合成样本；未使用真实供应商密钥。

## 5. 本轮修复

| 问题 | 处理 | 证据 |
| --- | --- | --- |
| `cmd/mytoken-server/main.go` 未通过 `gofmt` | 仅格式化 `api.Deps` 字面量 | `e4b73305`；`gofmt -l .` 无输出 |
| `Mcp-Session-Id` 未绑定创建者的 Token，另一个 `mcp` Token 可复用会话 | 会话记录 `principalID`，POST/GET/DELETE 校验；不匹配按未知会话返回 404 | `580f7015`；e2e「A MCP session bound to token」404；`TestMCPAuthAndSessionHeaders` |
| `initialize` 协商 `2025-06-18` 时结果回显新版本，但响应头固定 `2025-03-26` | `MCP-Protocol-Version` 统一返回协商版本（含 GET SSE） | `580f7015`；e2e「A MCP protocol negotiation 2025-06-18」header=2025-06-18 |
| `API.md` 未说明会话绑定与协议版本头 | 补充契约段落 | `580f7015` |

未发现需要修改前端代码的集成问题；趋势页与 MCP 页在真实后端下按现有实现
工作。`docker/backend/dist` 由 `pnpm build` 生成（仅 `index.html` 入库，
`assets/` 仍按既有 `.gitignore` 忽略）。

## 6. 与 Phase 1 验收报告的关系

不重写历史，仅列出被本轮验证或改变的结论：

| Phase 1 结论 | 本轮状态 |
| --- | --- |
| §5「summary 缺 `cacheHitRate`」已补齐，但只统计 REST 读 | **已变化**：MCP 读工具与 resources 也写入 `source="mcp"` 命中；`/metrics` 与 `kpis.cacheHitRate` 均包含 MCP。e2e 500 次 MCP 读后 `mcp` 计数 0→500，浏览器侧栏缓存命中 98.5% |
| §3.4/§5 设置写接口与 summary 字段（`settings`、`nextRefreshAt`、`refreshIntervalSec`、`metadata`） | **复验通过**：`GET/PUT /api/v1/settings` 往返、summary 同步、非法枚举 400；本轮未改实现 |
| §3.4 首访初始化、登录、Cookie、`/healthz` | **复验通过**：独立实例 `needsSetup=true` → setup 200 → 二次 setup 409；Cookie 会话可读 summary |
| §7.6「`cacheHitRate` 只统计 REST 读，SSE/MCP 不计」 | **已变化**：MCP 计入；SSE 连接仍不计（设计如此） |
| §8「MCP、`/metrics`、趋势/rollup 未实现」 | **已实现**：见 `docs/docker/phase2-trends-report.md`、`phase2-mcp-report.md` 与本报告 |
| §7.7「`docker/backend/dist` 为占位页」 | 本轮 `pnpm build` 后内嵌真实前端；仓库仍只跟踪 `index.html`，镜像/CI 需先构建前端 |

## 7. 风险与限制

1. **Antigravity / Claude Code 未实机挂载**：环境未安装/未配置；已用官方
   MCP TypeScript SDK 1.32.2 与 mcporter 0.7.3 验证协议、工具与资源。
   SDK 完成 initialize 并接受服务端协商的 `2025-03-26`；服务端支持列表上限为
   `2025-06-18`，尚未声明支持更新的协议版本。
2. **未访问真实供应商**：e2e 仅经本地 stub 与夹具；固定域名供应商保持停用，
   代理指向黑洞。真实 429/401、区域差异与限流退避仍依赖单测和 Phase 1 结论。
3. **未使用真实 macOS 备份**：备份导入使用 `testdata/backup/` 的全假
   `ConfigurationBackupV1` 夹具；真实用户备份的历史版本/未知键未覆盖。
4. **Docker 镜像仍 blocked**：本机无 `docker`/`buildx`，多架构构建、distroless
   非 root 运行、Compose 健康检查与 `/healthz` 容器探针未实跑。
5. **`list_alerts` 无持久告警历史**：由最新快照 `warning/critical/auth_failed`
   派生，响应内含 Phase 2 说明 `note`；规范要求的「近期触发历史」属 Phase 3。
6. **MCP 会话为进程内存**：重启即失效（上限 256，无 TTL）；本轮已绑定
   Token，但 GET SSE 断线续传/事件回放未实现。
7. **截图数据为合成分支**：趋势历史与 DeepSeek 余额为 SQLite 注入样本，
   GLM/New API 快照由真实 Adapter 经 stub 生成；截图中的 Token 已脱敏。
8. **ETA 采样依赖**：充值判定基于相邻采样净差；若充值与消费落在同一采样
   间隔，净差仍会被判为充值，短暂低估消耗。<5% 误差结论基于采样点对齐的
   构造序列与独立模拟，而非真实噪声数据。
9. **管理员写接口仅接受会话 Cookie**：`/credentials`、`/settings`、`/backup`、
   `/tokens` 不接受 API Token。规范 §6.2 措辞为「管理员会话或管理员 Token」，
   当前实现更严格；未引入 admin scope 是有意的安全取舍。
10. **指标命名文档不一致**：规范 §6.2 的 `mytoken_quota_used_ratio` /
    `mytoken_up_status` 与 PRD、`API.md`、实现（`mytoken_usage_percent` /
    `mytoken_credential_status`）不一致；本轮按 PRD/已交付契约验收，建议统一
    规范文本。
11. **`trigger_refresh` 为异步**：e2e 只验证了接受后 stub 计数增长、冷却期不
    增长；未断言任务完成的精确时序。429 退避与 401 自动暂停沿用 Phase 1 单测。
12. **可用率/异常为注入的审计行**：真实的调度分布、SSE 断线重连与 PWA
    离线恢复本轮未复测。
13. **时区**：e2e 使用 `TZ=UTC`；生产本地时区的日/小时边界由单测覆盖，
    未在非 UTC 容器内重跑。
14. **e2e 脚本未入库**：脚本位于临时目录且包含一次性测试 Token；仓库仅保留
    截图与报告。复现步骤见 §8。

## 8. 复现要点

```bash
# 1) 前端 → Go embed
cd docker/web && pnpm install --frozen-lockfile && pnpm build

# 2) 后端静态检查与测试
cd ../backend
CGO_ENABLED=0 go build ./...
go vet ./...
go test ./... -race

# 3) 真实二进制（临时数据目录；不要让请求离开本机）
MYTOKEN_DATA_DIR="$(mktemp -d)" \
MYTOKEN_MASTER_KEY="$(openssl rand -hex 32)" \
MYTOKEN_ADMIN_PASSWORD='<test-password>' \
MYTOKEN_ALLOW_PRIVATE_UPSTREAM=true \
MYTOKEN_METRICS_ENABLED=true \
HTTPS_PROXY=http://127.0.0.1:9 HTTP_PROXY=http://127.0.0.1:9 \
NO_PROXY=127.0.0.1,localhost \
PORT=8080 go run ./cmd/mytoken-server
```

e2e 使用的关键请求：

```bash
# 登录 → Cookie
curl -c cookies.txt -H 'Content-Type: application/json' \
  -d '{"password":"<test-password>"}' http://127.0.0.1:8080/api/auth/login

# 导入夹具并采集
curl -b cookies.txt -H 'Content-Type: application/json' \
  --data-binary @testdata/backup/phase1-fjord-merge.json \
  'http://127.0.0.1:8080/api/v1/backup/import?mode=merge'
curl -b cookies.txt -X POST http://127.0.0.1:8080/api/v1/credentials/<id>/test

# Token → MCP initialize / tools/call / resources
curl -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}' \
  http://127.0.0.1:8080/mcp
```

## 9. 证据留存

- 单测：`docker/backend/internal/{api,analytics,storage,scheduler}/…_test.go`
  （`TestMCPAuthAndSessionHeaders`、`TestTokenCRUDReturnsPlaintextOnceAndStoresHash`、
  `TestMetricsRequiresScopeOrPublicFlag`、`TestTrendsBalanceETAAndCSV`、
  `TestBalanceETARechargeStepIsNotConsumption`、
  `TestThousandReadCallsNeverReachUpstream` 等）。
- 浏览器：Playwright（Chrome headless，2× DPR）真实后端；五个页面状态的
  溢出/字号/圆环/副标题/胶囊检查和 Token/调试器交互均已通过。
- e2e 原始 JSON/日志、临时 SQLite、一次性 Token 只留在临时目录，未入库。
