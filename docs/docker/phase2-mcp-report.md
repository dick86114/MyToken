# MyToken Docker Phase 2 · MCP / API Token / Prometheus 交付报告

- 日期：2026-12-01
- 分支：`dick86114/sculpin`（基线 `dick86114/docker-phase2-trends` 顶端 `a03deab5`）
- 提交：
  - `f7f4494` `feat(docker): 实现 MCP Server、API Token 与 Prometheus 指标`
  - `17ac9ca` `feat(docker): 新增 MCP & API 管理页与在线 Tool 调试`
  - 本报告的 docs 提交（截图与文档）
- 改动范围：`docker/backend/`、`docker/web/`、`docs/docker/preview/`。未改
  `RoutinUsage/`、`android/`；未 push、未创建 PR。
- 契约文档：`docker/backend/API.md` 已补齐 Token、Metrics、MCP 全部端点与
  Scope、工具 schema。

## 1. 交付内容

### 1.1 后端

- **API Token**（`internal/api/handlers_tokens.go`、`internal/storage/tokens.go`）
  - `GET/POST/DELETE /api/v1/tokens`，仅管理员会话。
  - 创建时生成 `mt_` + 32 字节随机数的 base64url 明文，仅创建响应返回一次；
    库中只存 SHA-256、前缀（`mt_` + 8 字符）与元数据。
  - 支持 `name`、`scopes`、`expiresAt` / `expiresInDays`、
    `allowedCredentialIds`、`lastUsedAt`、撤销；列表不返回明文或哈希。
  - `last_used_at` 每 Token 每分钟最多写一次（内存节流），避免高频读把
    SQLite 写锁打满。
- **Schema v2**（`internal/storage/migrations.go`）：新增
  `api_tokens.allowed_credential_ids_json`，对既有 Phase 1 数据库执行
  `ALTER TABLE` 增量升级；v1 DDL 保持冻结。
- **Scope 鉴权**（`internal/api/auth.go`、`server.go`）
  - 401：无 Token、未知 Token、已撤销、已过期；403：Scope 不足
    (`insufficient_scope`) 或账户不在允许列表 (`account_forbidden`)。
  - `read` / `refresh` 路由接受会话或对应 Scope；`/mcp` 只接受 `mcp`
    Bearer；`/metrics` 接受 `metrics` Scope、管理员会话或公开开关。
  - 带 `allowedCredentialIds` 的 Token：summary/accounts 列表过滤；单账户、
    trends、refresh、MCP 工具均按列表校验；全量 refresh 被拒绝。
  - SSE（`/api/v1/events` 与 MCP GET）按账户过滤事件，限制 Token 不会收到
    未授权账户的 `snapshot_updated` / `sync_status` / `alert_fired`。
- **`/metrics`**（`internal/api/handlers_metrics.go`）
  - `MYTOKEN_METRICS_ENABLED=true` 才暴露，默认 404（JSON，不回退 SPA）；
    `MYTOKEN_METRICS_PUBLIC=true` 时内网免密，否则需 `metrics` Scope 或管理员
    会话。
  - Prometheus 文本 0.0.4：`mytoken_usage_percent`、
    `mytoken_balance_amount`、`mytoken_credential_status`、
    `mytoken_last_refresh_timestamp_seconds`、`mytoken_cache_hits_total`；
    仅读 `latest_snapshots` 与 `cache_hit_daily`。
- **MCP Server**（`internal/api/mcp.go`、`mcp_tools.go`、`mcp_resources.go`）
  - Streamable HTTP：`POST /mcp`（JSON 或 SSE 单帧响应）、`GET /mcp`（SSE
    事件流 + 15s 心跳）、`DELETE /mcp`（关闭会话）。
  - `initialize` 返回 `Mcp-Session-Id` 与协商版本（默认/回显
    `2025-03-26`）；未知会话 404；通知 202；批次数组与非法 JSON 按
    JSON-RPC `-32600/-32700` 拒绝。
  - 6 Tools + 2 Resources；能力矩阵通过 `go:embed` 内嵌
    `internal/api/provider_capabilities.json`，运行时零仓库依赖；单测与
    `shared/provider-contracts/provider-capabilities.json` 逐字节比对。
  - 所有读工具只读 SQLite，并计入 `mcp` 缓存命中；`trigger_refresh` 复用
    调度器 30s 冷却与 429 退避；工具输出不含 `keySuffix`、`maskedSecret`、
    `accessKeyID`、密钥或 metadata。
- **配置**：`MYTOKEN_METRICS_ENABLED`、`MYTOKEN_METRICS_PUBLIC`（默认
  false），启动日志打印开关状态；`main.go` 注入 API Server。

### 1.2 前端

- 新增 `#/mcp` 路由与「MCP & API」页（替换 Phase 2 占位；侧栏与手机底栏
  已启用）。
- Token 列表（名称、前缀、Scope、到期、最近使用、撤销）与新建表单
  （名称、Scope 多选、有效期、可选账户限制）；创建后一次性展示明文并可
  复制，明文只存在组件内存。
- MCP 接入片段：`/mcp` URL + `Authorization: Bearer`，一键复制；REST
  端点与 Scope 列表。
- 在线 Tool 调试：选择 6 个工具之一、粘贴 Token、编辑 JSON 参数，直接向
  `/mcp` 发送最小 `tools/call` JSON-RPC 请求，展示 `result` 或 JSON-RPC
  错误；不经过全局 401 登出逻辑，不写 localStorage。
- 复用既有主题/卡片/12 栅格布局；桌面左 5 / 右 7 双栏，手机单列；无标题
  副说明、无装饰胶囊、全站 `text-xs` 及以上、数值等宽。

### 1.3 主要变更文件

```text
docker/backend/API.md
docker/backend/cmd/mytoken-server/main.go
docker/backend/internal/api/{auth,server,handlers_read,handlers_refresh,handlers_trends}.go
docker/backend/internal/api/{handlers_tokens,handlers_metrics,mcp,mcp_tools,mcp_resources}.go
docker/backend/internal/api/provider_capabilities.json
docker/backend/internal/api/{tokens,metrics,mcp,zero_upstream,capabilities_embed}_test.go
docker/backend/internal/config/config.go
docker/backend/internal/storage/{db,migrations,audit,tokens}.go
docker/backend/internal/storage/tokens_test.go
docker/web/src/pages/mcp/*（页面、表单、调试器、配置片段及其测试）
docker/web/src/utils/clipboard.ts
docker/web/src/api/{client,mock,types}.ts
docker/web/src/{App.tsx 之外的}布局与路由改动（AppShell、Sidebar、MobileNav、useHashRoute）
docker/web/{README.md,vite.config.ts}
docker/backend/dist/index.html（内嵌前端构建产物）
docs/docker/preview/mcp-api-*.png
docs/docker/phase2-mcp-report.md
```

## 2. Scope 与端点

| 端点 | 会话 | Token Scope |
| --- | --- | --- |
| `GET /api/v1/summary`、`/accounts`、`/accounts/{id}`、`/trends`、`/trends/export.csv`、`/events` | ✓ | `read` |
| `POST /api/v1/refresh` | ✓ | `refresh` |
| `POST/GET/DELETE /mcp` | — | `mcp`（`trigger_refresh` 另需 `refresh`） |
| `GET /metrics`（启用后） | ✓ | `metrics` 或 `MYTOKEN_METRICS_PUBLIC=true` |
| `/api/v1/tokens`、`/credentials`、`/settings`、`/backup/*` | ✓ | — |
| `embed` | 预留 Phase 3 嵌入/分享 | — |

401/403 语义：缺少/未知/撤销/过期 Token → 401 `invalid_token`；有效 Token
Scope 不足 → 403 `insufficient_scope`；账户不在允许列表 → 403
`account_forbidden`。

## 3. MCP 工具与资源

| 工具 | 参数 | 说明 |
| --- | --- | --- |
| `get_usage_summary` | `provider?`, `account_id?` | 缓存指标、健康态、路由顺序、`upstreamCallsSavedToday` |
| `get_account_detail` | `account_id` | 完整指标、`allowedModels`、重置倒计时、24h 可用率 |
| `get_usage_trend` | `account_id`, `range=24h\|7d\|30d`, `metric_id?` | 现有 analytics 降采样序列、触顶次数、ETA/日消耗 |
| `list_alerts` | `status?`, `limit?` | 由 warning/critical/auth_failed 快照派生；附 Phase 2 无历史说明 |
| `get_provider_capabilities` | — | 内嵌 8 家能力矩阵 |
| `trigger_refresh` | `account_id?` | 需 `refresh`；冷却返回 `accepted:false` + `cooldownRemainingSeconds` |

| 资源 | 内容 |
| --- | --- |
| `mytoken://summary` | 全量摘要 + settings |
| `mytoken://alerts/active` | 活跃快照告警 |

## 4. 测试与验收证据

### 4.1 命令结果

| 命令 | 结果 |
| --- | --- |
| `CGO_ENABLED=0 go test ./...` | 274 passed，12 packages |
| `go test -race ./...` | 274 passed，12 packages |
| `CGO_ENABLED=0 go vet ./...` | 无输出 |
| `CGO_ENABLED=0 go build -trimpath ./cmd/mytoken-server` | 成功 |
| `pnpm exec tsc --noEmit` | 通过 |
| `pnpm test` | 74 passed，10 files |
| `pnpm build` | 成功，写入 `docker/backend/dist` |

新增测试覆盖：

- Token：一次性明文、SHA-256 存储、列表不泄露、Scope 拒绝（无 Token/错
  Scope/过期/撤销）、管理员写接口拒绝、`last_used_at` 节流、账户限制过滤、
  v1→v2 迁移。
- Metrics：默认关闭 404、开关/公开标志、Scope 401/403、文本格式与标签转义、
  `credential_status` 正常/异常映射、缓存命中计数。
- MCP：initialize/会话头、通知 202、tools/list 6 个、resources/list/read、
  未知资源 `-32602`、标准错误码、SSE 单帧与 GET 流、DELETE 会话、工具输出
  无密钥字段、`trigger_refresh` Scope 与冷却、能力矩阵嵌入一致性。
- **1000 次读 0 上游**：`TestThousandReadCallsNeverReachUpstream` 用真实
  `scheduler.Engine`（不启动周期循环）+ 计数 Provider，20 并发发起 500 次
  `GET /api/v1/summary` 与 500 次 MCP `get_usage_summary`；全部 200，
  `provider.calls == 0`，缓存命中 `rest=500`、`mcp=500`。

### 4.2 真实进程 curl / JSON-RPC 冒烟

`MYTOKEN_METRICS_ENABLED=true` 启动真实二进制（临时数据目录），实测：

```text
token prefix=mt_4uhi5_gb plaintext_len=46 scopes=["mcp","metrics","read","refresh"]
list leaks plaintext? 0
initialize protocol=2025-03-26 server=mytoken session_len=36
tools=6
summary accounts=0 routing=0
refresh1={"accepted":true,"accountId":"","cooldownRemainingSeconds":0,"reason":"accepted"}
refresh2={"accepted":false,"accountId":"","cooldownRemainingSeconds":30,"reason":"cooldown_active"}
rest summary status=200
metrics anonymous status=401
metrics token status=200
# TYPE mytoken_cache_hits_total counter
mytoken_cache_hits_total{source="mcp"} 1
mytoken_cache_hits_total{source="rest"} 1
sse first line=retry: 3000
revoked summary status=401
```

### 4.3 Phase 2 验收项逐条

| 验收项（spec §10 Phase 2） | 结果 | 证据 |
| --- | --- | --- |
| Antigravity / Claude Code 挂载 `/mcp` 并调用 `get_usage_summary`、`get_usage_trend`、`trigger_refresh`（冷却返回 `cooldown_active`） | **部分通过**：本环境未安装上述客户端；已用 curl 完成真实 JSON-RPC `initialize` → `tools/list` → `tools/call` 全链路，`trigger_refresh` 第二次返回 `cooldown_active`/30s；`get_usage_trend` 由单测覆盖（含触顶计数与序列） | §4.2、`mcp_test.go` |
| 余额充值阶跃后 ETA 误差 < 5% | 沿用上一交付的 analytics 实现，本轮全量测试（含 `analytics/eta_test.go`）通过；本轮未修改算法 | `go test ./internal/analytics` |
| 高并发压测 `/api/v1/summary` 与 `/mcp` 1000 次，上游 HTTP 请求增量 0 | **通过**：1000 并发读，计数 Provider 调用 0 | `zero_upstream_test.go` |
| API Token 一次性明文、哈希存储、过期/撤销拒绝 | **通过** | `tokens_test.go`、§4.2 |
| Scope 401/403、`last_used_at` 更新 | **通过** | `tokens_test.go`、`mcp_test.go` |
| `/metrics` 开关、Scope 与文本格式 | **通过** | `metrics_test.go`、§4.2 |
| MCP 6 Tools + 2 Resources、能力矩阵内嵌 | **通过** | `mcp_test.go`、`capabilities_embed_test.go` |
| Token 管理与在线调试前端、复制接入配置 | **通过** | 74 个前端测试、截图 |
| 桌面 1440 浅/深 + 手机 390 截图 | **通过** | §5 |

## 5. 截图

截图使用 mock 数据构建（`VITE_MOCK=1`），页面与交互与真实后端一致；桌面
视口 1440×1400 @2x，手机 390×844 @2x。

- `docs/docker/preview/mcp-api-desktop-light.png`（2880×2800）
- `docs/docker/preview/mcp-api-desktop-dark.png`（2880×2800）
- `docs/docker/preview/mcp-api-mobile-light.png`（780×1688）

页面内容：Token 列表与新建表单、MCP 接入片段、REST 端点表、Tool 调试器
（已发送一次 `get_usage_summary` 并显示响应）。

## 6. 已知限制

- Phase 2 没有告警引擎持久化：`list_alerts` / `mytoken://alerts/active` 从
  最新快照健康态派生，响应内含 `note` 说明；历史告警属 Phase 3。
- MCP 会话保存在进程内存（上限 256），重启后需重新 `initialize`；无会话
  请求按无状态处理。
- `mytoken_cache_hits_total` 按 UTC 当日汇总，跨日归零。
- `embed` Scope 已接受并存储，但 `/embed`、`/share` 路由仍在 Phase 3。
- Token 明文无法二次读取；调试器需粘贴 Token（新建后会在本次会话内存中
  预填）。
- 未在 Antigravity / Claude Code 实机挂载（环境未安装）；curl 已验证协议
  兼容性与工具调用。
- MCP 实现放在 `internal/api`（复用同包的 `buildSummary` / `resolveTrendTarget`
  与鉴权），未单列 `internal/mcp` 包；对外契约与工具 schema 以 API.md 为准。
- `docker/backend/dist/assets` 沿用既有 `.gitignore`（仅 `dist/index.html` 被
  跟踪），Docker/CI 会重新构建前端；本地 `go build` 前需先 `pnpm build`。
- 提交位于 `dick86114/sculpin`（基线 `a03deab5`）；如协调方要求直接落在
  `dick86114/docker-phase2-trends`，需 cherry-pick 本轮三个提交。
