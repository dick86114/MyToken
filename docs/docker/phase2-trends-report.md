# MyToken Docker · Phase 2 历史趋势与分析交付报告

- 分支：`dick86114/docker-phase2-trends`（基于 Phase 1 集成分支顶端 `e61b0f58`）
- 实现提交：`105d4b7e2a2ea62ee61e6914412f829fef2babc7`（本报告为随后的文档提交，最终 HEAD 见 Dispatch 回执）
- 交付范围：`docker/backend/**`、`docker/web/**`、`docs/docker/preview/trends-*.png` 与本报告
- 未修改 `RoutinUsage/`、`android/`；未改动 MCP / tokens / metrics 实现，`MCP & API` 导航仍保持 Phase 2 占位；未 push、未创建 PR

## 1. 交付摘要

| 层 | 交付 |
| --- | --- |
| 采样 | 每次成功采集（调度器与连接测试）为快照内每个指标写一条 `usage_samples_raw`；失败路径不写样本 |
| 聚合 | 每日 00:15（进程 `TZ`）聚合已结束的自然日到 `usage_rollups_hourly` / `usage_rollups_daily`；启动 3 秒后补跑缺失聚合；水位线 + upsert 保证幂等 |
| 保留 | raw 7 天、hourly 90 天、daily 365 天、`sync_audit_logs` 14 天；每日清理后执行 `PRAGMA wal_checkpoint(TRUNCATE)` |
| 分析 | 24h/7d/30d/90d 降采样；80%/95% 参照；按 `(credential_id, metric_id, reset_at)` 去重的触顶计数；充值阶跃感知的 7 天加权日均消耗与 ETA；24h 可用率与最近异常；跨供应商水位 |
| API | `GET /api/v1/trends`、`GET /api/v1/trends/export.csv`（read scope 或登录态）；`API.md` 已更新 |
| Web | 「趋势」页替换占位；账户/全供应商对比、24h/7d/30d 切换、周期面积图、余额曲线 + 每日净消耗柱、ETA、触顶、可用率；SVG 图表、≥12px 刻度、空态 |

## 2. 后端实现

### 2.1 采样入库

- `internal/storage/samples.go`：`InsertUsageSamples` 在单个事务中为快照的每个 `NormalizedUsageMetric` 写入一行，`usedQuota → used_percent`、`balance → balance_value`、`value → raw_value`，并保存 `currency`、`reset_at`、`sampled_at`。
- `internal/scheduler/engine.go`：`fetchAndStore` 在 `UpsertLatestSnapshot` 成功后写入样本；拉取/解析/落快照失败时不写入。样本写入失败只记日志，不影响已成功的快照。
- `internal/api/handlers_credentials.go`：连接测试成功（`validate`）同样写入样本，保证手动验证产生的快照也进入历史。

### 2.2 聚合、保留与调度

- `internal/analytics/rollup.go`：
  - `RunMaintenance` 读取今日零点之前的全部 raw 样本，按 `(credential, metric)` 分组。
  - 每个分组用 `usage_rollups_daily` 的最大 `day_start` 作为水位线，只补缺失的完整自然日；没有水位线的分组从该指标最早的样本日开始。事后按 `(credential, metric, bucket)` upsert，重复执行不会重复计数。
  - 小时桶：`min/max/avg_percent`、`min/max/close_balance`、`sample_count`、`hit_count`；日桶：`min/max/avg_percent`、`open/close_balance`、`recharge_delta`、`consumed_amount`、`hit_count`。
  - 保留清理后执行 `wal_checkpoint(TRUNCATE)`；busy 的 checkpoint 不会导致任务失败。
  - `Start/Stop`：启动 3 秒后补跑一次，此后每分钟检查，本地时间 00:15（或之后的首个 tick）执行；同一自然日只执行一次。00:15 的 tick 即使被延迟也不会漏掉当天。
- 时区：小时/日边界统一使用 `time.Local`（容器 `TZ`），与 PRD 的“每日凌晨 / TZ”一致。

### 2.3 分析算法

- 降采样（`series.go`）：24h → 300s，7d → 3600s，30d → 21600s，90d → 86400s。24h/7d 读 raw；30d 读 hourly；90d 读 daily；今日始终用 raw 追加，避免长区间右端滞后。响应中的 `dataSource` 标明 `raw|hourly|daily|mixed`。
- 触顶（`hits.go`）：仅在 `usedQuota`、`reset_at > 0` 的样本上判断；同一 reset 周期第一次从 `<95%` 到 `>=95%` 计数一次，`(credential_id, metric_id, reset_at)` 去重。近 7 天窗口从 raw 计算；rollup 的小时/日 `hit_count` 复用同一判定。
- 余额（`eta.go`）：
  - 相邻余额差 `Δ > max(1.0, 5% × 前值)` 判为充值，计入 `recharge_delta`，不计入消耗；仅负向差计入消耗。
  - 按本地自然日汇总最近 7 天消耗：`dailyBurn = 0.65 × mean(最近 3 天) + 0.35 × mean(前 4 天)`。
  - `dailyBurn > 0.01` 时 `estimatedRemainingDays = floor(currentBalance / dailyBurn)`，否则为 `null`；当前余额优先取快照指标，缺失时回退到最后一条 raw 样本。
- 可用率/异常（`storage/audit.go`）：`ok / attempts`，排除 `skipped_cooldown`；无尝试时 `ratio: null`；异常为最近 5 条非 ok/非 skipped 的 `sync_audit_logs`。
- 读路径只访问 SQLite：`analytics.Service` 不持有 provider/registry，API handler 不触发刷新。

### 2.4 API 与鉴权

- 路由挂在既有 `requireRead` 分组下：`/api/v1/trends`、`/api/v1/trends/export.csv`；支持管理员会话或 `read` scope 的 `mt_...` token（集成测试覆盖 refresh-only token 返回 401）。
- 参数：`account_id` / `range=24h|7d|30d|90d` / `metric_id` / `compare=1`；无 `account_id` 时返回全供应商对比。非法 range → `400 invalid_request`；未知账户 → `404 not_found`；显式 metric 无快照且无历史 → `400 invalid_metric`。
- CSV 使用 `encoding/csv`，带 `Content-Disposition`；字符串单元格对 `= + - @` 前缀做公式注入防护；无历史时仅输出表头。
- 完整字段与示例见 `docker/backend/API.md` 的 “Trends” 章节。

## 3. 前端实现

- 路由与导航：`useHashRoute` 新增 `trends`；侧栏与手机底栏启用「趋势」；`AppShell` 渲染 `TrendsPage`。
- 页面（`src/pages/TrendsPage.tsx`）：
  - 账户选择：桌面左侧列表（含「全部供应商」），手机原生 select；切换账户重置指标。
  - 时间范围：24h / 7 天 / 30 天；周期账户多指标时提供指标切换。
  - 周期类 KPI：当前水位、近 7 天触顶、24h 可用率、最近异常；余额类 KPI：当前余额、日均消耗、预计可用、24h 可用率；对比视图：账户数、平均可用率、告警数。
  - 对比视图：每账户当前水位（百分比或金额）、24h 可用率、健康状态点。
  - CSV 导出：按当前账户/范围/指标下载；导出错误不会覆盖已有图表。
  - 空态：「暂无趋势数据」/「暂无对比数据」，不伪造数值。
- 图表（`src/components/TrendChart.tsx`）：响应式 SVG（矢量天然适配 HiDPI），无 canvas 依赖。
  - 周期类：利用率面积图；80%/95% 虚线；在 reset 掉点处断线，锯齿不会被画成斜坡。
  - 余额类：余额曲线（面积填充）+ 下方每日净消耗柱；y 轴金额按量级取整。
  - 所有刻度/标签 12px 等宽字体、`tabular-nums`；网格/文字/折线全部取当前主题 token。
- 数据层：`TrendsResponse` 类型、`normalizeTrends`（兼容 camel/snake 与包裹结构）、`api.getTrends` / `api.exportTrendsCsv`、mock 生成器（周期锯齿、余额下降 + 充值阶跃 + 每日柱）。
- 极简审查：无页面解释性副标题、无装饰胶囊；新增按钮均为功能控件；数值统一 `font-mono tabular-nums`。

## 4. 验证结果

| 命令 | 结果 |
| --- | --- |
| `CGO_ENABLED=0 go test -race ./...` | 235 个测试、12 个包全部通过 |
| `CGO_ENABLED=0 go build ./...` | 通过（零 CGO） |
| `go vet ./...` | 通过 |
| `pnpm lint`（`tsc --noEmit`） | 通过，0 error |
| `pnpm test`（`vitest run`） | 6 个文件、51 个测试全部通过 |
| `pnpm build` | 通过；`dist` 输出 JS 238.74 kB / gzip 74.15 kB |

新增/更新的测试覆盖：

- Go：充值阶跃与加权消耗（误差 < 5%）、全充值无 ETA、无数据、触顶去重/无观测跨越/无 reset、时区桶对齐、raw/hourly 降采样、聚合值（小时/日、min/max/avg/close/consumed/recharge/hit）、聚合幂等、保留清理与 WAL checkpoint、调度器成功写样本/失败不写、趋势 API（登录态、read token、refresh token 拒绝、周期序列、参照线、触顶、uptime、异常、对比、余额 ETA、CSV、空数据、参数校验）。
- Web：趋势归一化（camel/snake/缺省集合/空标记）、CSV 查询串构造、锯齿分段（重置断线与空值断线）、ETA/可用率/日均消耗格式化、空态判定。

## 5. API 结构

`GET /api/v1/trends?account_id=...&range=7d&metric_id=fiveHour&compare=1`：

```json
{
  "account": {"id": "...", "name": "GLM Coding", "providerId": "glm", "healthStatus": "warning", "kind": "periodic"},
  "metric": {"id": "fiveHour", "label": "5 小时", "semantic": "usedQuota", "usedPercent": 96,
             "balanceValue": null, "value": null, "currency": "", "resetAt": 1796100000},
  "range": "7d", "from": 1795500000, "to": 1796100000, "bucketSec": 3600,
  "points": [{"t": 1795500000, "percent": 42.5, "minPercent": 40, "maxPercent": 45,
              "balance": null, "minBalance": null, "maxBalance": null, "count": 12}],
  "dataSource": "hourly",
  "referenceLines": [{"value": 80, "label": "80%"}, {"value": 95, "label": "95%"}],
  "hitCount": 2, "hitWindowDays": 7,
  "eta": null, "dailyBurn": [],
  "uptime": {"ratio": 0.9976, "successes": 2494, "attempts": 2500, "windowHours": 24},
  "anomalies": [{"at": 1796090000, "status": "rate_limited", "httpStatus": 429}],
  "compareRows": [{"accountId": "...", "name": "DeepSeek", "providerId": "deepseek",
                   "healthStatus": "normal", "metricId": "balance", "metricLabel": "余额",
                   "semantic": "balance", "percent": null, "balance": 42.5,
                   "currency": "CNY", "uptime24h": 1}],
  "empty": false
}
```

余额指标把 `eta` 填为 `{dailyBurn, estimatedRemainingDays, currentBalance, currency, rechargeDelta7d, consumed7d}`，`dailyBurn` 填为 `[{dayStart, consumed, recharge}]`。CSV 列为：

```
time,unix_time,account_id,account_name,provider_id,metric_id,metric_label,semantic,
used_percent,min_percent,max_percent,balance,min_balance,max_balance,samples
```

## 6. 截图

使用 `VITE_MOCK=1` 的本地 mock 构建（页面左下与底栏显示「演示数据」，不伪装真实连接），Playwright Chromium @2x：

| 文件 | 视口 | 内容 |
| --- | --- | --- |
| `docs/docker/preview/trends-desktop-light.png` | 1440×1000，fjord 浅色 | GLM 周期账户：利用率面积图、80/95 虚线、触顶与可用率 KPI |
| `docs/docker/preview/trends-desktop-dark.png` | 1440×1000，fjord 深色 | 同一账户与范围 |
| `docs/docker/preview/trends-mobile-light.png` | 390×844，fjord 浅色 | DeepSeek 余额账户：余额曲线、充值阶跃、每日净消耗柱、日均消耗与 ETA |

自动化审查：三个视口均无横向滚动；可见文本与 SVG 刻度无 `< 12px`；桌面为 180px 侧栏 + 4/8 栅格（账户列表 + 图表）；390 宽下为单列、2×2 KPI、底部 5 项导航。

## 7. Phase 2 趋势验收项逐条结果

| # | 验收项 | 结果 |
| --- | --- | --- |
| 1 | 成功采集后按指标写 `usage_samples_raw`；失败不写 | ✅ 调度器与连接测试均写入；单测覆盖成功 1 条、失败 0 条 |
| 2 | 00:15（TZ）聚合前一日；启动补跑；幂等 | ✅ 定时循环 + 3 秒启动补跑；水位线 + upsert；重复执行行数与值不变 |
| 3 | raw 7d / hourly 90d / daily 365d / audit 14d 清理 + WAL checkpoint | ✅ 保留单测验证四类删除；checkpoint 调用不报错（busy 不作失败） |
| 4 | 24h/7d/30d/90d 降采样序列 | ✅ 300s/1h/6h/1d；短区间 raw、长区间 rollup + 今日 raw |
| 5 | 周期类爬坡/重置锯齿、80%/95% 参照、近 7 天触顶去重 | ✅ SVG 分段断线；`(credential, metric, reset_at)` 去重单测 2 次触顶、重复样本只计 1 次 |
| 6 | 充值阶跃不计消耗；加权日均消耗与 ETA | ✅ 构造 7 天序列（8/天 ×4 天、12/天 ×3 天 + ¥100 充值），日均 10.6、误差远小于 5% 测试阈值，消耗 68、ETA 21 天 |
| 7 | 24h 可用率与最近异常 | ✅ `ok/attempts`（排除冷却跳过），无尝试为 null；最近 5 条异常 |
| 8 | 跨供应商水位对比 | ✅ `compareRows`（当前水位 + 24h 可用率），API 测试覆盖 2 账户 |
| 9 | `GET /trends` + `export.csv`，read scope 或登录态 | ✅ 会话与 read token 通过，refresh-only token 401；CSV 表头/数据/空数据/公式注入防护 |
| 10 | 读路径只查 SQLite，不触发上游 | ✅ analytics 无 provider 依赖；read handler 不调用 scheduler |
| 11 | 趋势页（账户/全部对比/范围切换） | ✅ 桌面账户列表 + 手机 select；24h/7d/30d 分段 |
| 12 | 周期图/余额图/对比视图 | ✅ 面积图 + 虚线 + 触顶；余额曲线 + 每日柱 + 日均/ETA；对比行 |
| 13 | HiDPI 图表、≥12px 刻度、数值等宽、克制空态 | ✅ SVG；Playwright 审查无 <12px；`font-mono tabular-nums`；两种空态文案 |
| 14 | 只复用 Phase 1 布局/主题/组件，极简 | ✅ 仅用 Segmented/ThemeControls/ProviderBadge/StatusDot/Icon 与既有卡片样式；无解释性副标题/装饰胶囊 |
| 15 | 前端变换/ETA/空态测试；lint/build/test | ✅ 51 个 Web 测试通过；lint/build 通过 |
| 16 | 1440 浅/深 + 390 截图 | ✅ 三张已提交，路径见上 |
| 17 | 不修改 RoutinUsage/android/MCP/tokens/metrics | ✅ 改动仅限 `docker/backend`、`docker/web`、`docs/docker/preview` |

## 8. 风险与限制

1. **截图来自 mock**：三张趋势截图使用 `VITE_MOCK=1`，页面明确标注「演示数据」；真实后端的字段契约由 API 集成测试与归一化测试覆盖，未用真实供应商密钥跑截图。
2. **ETA 采样间隔依赖**：充值判定基于相邻采样净差；若充值与随后消费发生在同一个采样间隔内，净差仍是正阶跃，这段时间的消费会被并入充值、短暂低估消耗。默认 5/15 分钟采样下影响有限；报告中的 <5% 误差基于采样点对齐的构造序列。
3. **触顶需要观测到跨越**：某周期第一条样本已 ≥95% 时无法确认“从下方跨越”，不计触顶；这是规范中“首次跨越”定义的边界。
4. **历史上限**：首次部署当天是部分自然日；早于 raw 保留期且从未聚合的日期无法补回。服务停机超过 7 天会丢失停机期间的 raw。
5. **长区间右端**：30d/90d 的今日数据来自 raw；若恰好在启动后 3 秒补跑完成前请求，昨日 rollup 可能短暂缺失，补跑后恢复。
6. **UI 范围**：页面提供 24h/7d/30d 切换，API 已支持 90d，但未在 UI 暴露。
7. **Mock 日桶**：mock 余额柱使用 UTC 日界，真实后端使用进程 `TZ`；仅影响演示数据。
8. **连接测试也写样本**：`POST /api/v1/credentials/{id}/test` 成功后会追加一组样本，频繁点击「测试连接」会让 24h 序列的桶均值/`count` 包含额外点。这是“每次成功采集都写样本”的直接结果，未对测试连接额外限流。
9. **构建产物**：`docker/backend/dist` 的占位 `index.html` 已恢复，未提交前端构建产物（与 Phase 1 一致，`dist/` 在 `.gitignore` 中）。
