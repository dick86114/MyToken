# AI 分析错误提示与统计口径修复报告

分支：`feat/docker-ai-insights-diagnostics`
范围：`docker/backend/`、`docker/web/`、`docs/docker/`（未改 macOS / Android）。

## 问题 1：模型与供应商错误不可读

### 现象

- 把 DeepSeek 模型写成不存在的 `deepseek-flash` 时，
  `POST /api/v1/settings/llm/test` 只返回
  `{"ok":false,"message":"llm: provider returned empty content"}`。
- 趋势页面板只显示「AI 分析服务暂时不可用，请稍后重试」。
- 用户无法判断是模型名、Key、限流、网络还是上游故障。

### 根因

`internal/llm` 把所有上游失败折叠成两种结果：

1. 非 2xx 时返回通用 `llm: provider returned HTTP <status>: <message>`；
2. 2xx 但没有 `choices` / 内容时返回 `llm: provider returned empty content`。

`llmconfig.Test` 和 `handlers_insights` 都直接透传这段英文文本，面板再用
通用 502 文案覆盖。尤其是网关把上游 400「Model Not Exist」包装成 200 空
内容时，原始的模型错误信息完全丢失。

### 修复

- `internal/llm` 新增带分类的 `Error{Kind, StatusCode, Message}`：
  - 400/404 且错误文本/param/code 指向 model（`Model Not Exist`、
    `model_not_found`、Gemini `not found`、Anthropic `not_found_error` 等）
    → `llm_invalid_model`，提示 `模型不存在或不可用：<model>`，并附预设可用
    模型（DeepSeek 为 `deepseek-chat / deepseek-reasoner`）。
  - 401/403 → `llm_unauthorized`，提示 `API Key 无效或无权限`。
  - 429 → `llm_rate_limited`，提示 `触发限流，请稍后重试`。
  - `http.Client.Do` 的 DNS / 连接 / 超时失败 → `llm_unreachable`，提示
    `无法连接 Base URL（地址或网络问题）`，不回显可能含 Key 的 URL。
  - 2xx 但无可用内容 → `llm_invalid_response`，提示会点名当前模型并给出可用
    模型，覆盖网关把 400 包成 200 的情况。
  - 其他非 2xx → `llm_unavailable`，携带截断（240 rune）后的上游 message，
    并移除 Key 与 URL。
- 2xx 响应体若仍带 `error` 对象，也按上游错误分类，而不是当作空内容。
- `POST /api/v1/settings/llm/test` 返回 `{ok, code, message}`；`code` 新增、
  `message` 保持原有字段名。
- `GET /api/v1/insights` 的 502 保留 `error.code` / `error.message` 旧字段，
  同时增加顶层 `code` / `message`，错误码：
  `llm_invalid_model`、`llm_unauthorized`、`llm_rate_limited`、
  `llm_unreachable`、`llm_invalid_response`、`llm_unavailable`。
- 设置页在模型输入框下增加「预设模型（点击填入）」：DeepSeek 同时给出
  `deepseek-chat` / `deepseek-reasoner`，其他预设给出各自默认模型；`custom`
  提示必须与服务商文档完全一致。
- 趋势页面板按错误码显示具体标题（模型配置有误 / 模型认证失败 / 模型触发
  限流 / 无法连接模型服务 / 模型返回内容异常），正文显示后端可读 message，
  并保留「重试」。

## 问题 2：insights 统计与 summary KPI 不一致

### 现象

线上 insights 聚合告诉模型 `criticalAccounts=2`，但 `/api/v1/summary` 的 KPI
是 `critical=0`、`warning=0`，且账号 health 都是 `normal` / `disabled`。模型
据此写出「2 个 critical 账户」的错误结论。

### 根因

`buildInsightsPayload` 在遍历可见凭证时直接读取 `snapshot.HealthStatus` 累加
warning / critical，没有：

- 排除停用账号（停用账号在 `/summary` 和账号明细里是 `disabled`）；
- 使用 `buildAccount` 的健康归一化规则（无快照或非法状态 → `stale`）；
- 区分「被跳过、没有可分析主指标」的账号。

因此一个「停用 + 上次快照 critical」的账号会同时出现在 insights 的
`criticalAccounts` 和 `accounts[].health="disabled"` 中，而 summary 不计数。

### 修复

- `model.EffectiveHealth(enabled, snapshot)` 成为唯一健康状态来源：
  停用 → `disabled`；启用且有合法快照 → 快照状态；否则 → `stale`。
  `/summary` 的 `buildAccount` 与 insights 聚合都调用它。
- insights 的 `warningAccounts` / `criticalAccounts` / `staleAccounts` 只在
  遍历 `accounts` 时累加，计数与每个账户的 `health` 字段严格一致；停用账号
  永远不会计入 warning / critical。
- 新增 `analyzedAccounts`、`skippedAccounts` 和 `skipped[]`：
  没有可分析主指标或趋势序列读取失败的账号单独列出，附原因，不计入健康
  计数，并在 `notes` 中说明。
- 提示词增加约束：健康计数只对应 `accounts` 数组，`skipped` 不能推断为
  critical；计数为 0 时不得编造告警账户。
- 当所有可见账号都可分析时，insights KPI 与 `/summary` KPI 完全一致
  （测试覆盖 total / enabled / warning / critical / stale）。

## 接口与错误码

### `POST /api/v1/settings/llm/test`

```json
{
  "ok": false,
  "code": "llm_invalid_model",
  "message": "模型不存在或不可用：deepseek-flash（可用模型：deepseek-chat / deepseek-reasoner）"
}
```

### `GET /api/v1/insights`（502）

```json
{
  "error": {
    "code": "llm_invalid_model",
    "message": "模型不存在或不可用：deepseek-flash（可用模型：deepseek-chat / deepseek-reasoner）"
  },
  "code": "llm_invalid_model",
  "message": "模型不存在或不可用：deepseek-flash（可用模型：deepseek-chat / deepseek-reasoner）"
}
```

| code | 提示 |
| --- | --- |
| `llm_invalid_model` | `模型不存在或不可用：<model>（可用模型：…）` |
| `llm_unauthorized` | `API Key 无效或无权限` |
| `llm_rate_limited` | `触发限流，请稍后重试` |
| `llm_unreachable` | `无法连接 Base URL（地址或网络问题）` |
| `llm_invalid_response` | `模型未返回有效内容：请检查模型名称「<model>」是否正确，或稍后重试` / 分析 JSON 无法解析 |
| `llm_unavailable` | `上游返回 HTTP <status>：<脱敏截断文本>` |

所有 message 均由服务端生成并脱敏，不含 API Key、URL 或原始响应中的密钥。

## 测试结果

- 后端：`cd docker/backend && go test ./...` → **533 passed / 18 packages**；
  `go vet ./...` → 无输出。
- 前端：`cd docker/web && pnpm lint` → 通过（`tsc --noEmit`）；
  `pnpm test` → **272 passed / 40 files**；
  `pnpm build` → 通过，并更新内嵌入口 `docker/backend/dist/index.html`。
- 新增后端测试：
  - 模型不存在（400）、OpenAI 404、Gemini / Anthropic 的 not-found 错误、
    200 包装错误、401、403、429、其他 5xx、空内容、非法 JSON 的分类与脱敏；
    连接拒绝与超时 → `llm_unreachable`；Base URL 路径写错的通用 404 不会误判
    为模型错误。
  - 测试连接端点对五类错误的 `code` / message 映射。
  - insights 502 对六类错误的顶层与嵌套 error 字段。
  - KPI 与账号 health 一致性；停用 + critical 快照不计入 critical；
    无指标账号进入 `skipped`；全部可分析时与 `/summary` KPI 相等。
- 新增前端测试：面板按错误码显示标题与可读 message、重试；设置页预设模型
  提示与点击填入；测试连接失败文案。

## 截图

均来自本地 `VITE_MOCK=1 pnpm dev`（Orca 内嵌浏览器，CSS 像素视口）：

| 文件 | 内容 |
| --- | --- |
| `docs/docker/preview/ai-insights-model-presets-dark.png` | 设置页模型输入框下的预设模型提示（DeepSeek 两个模型） |
| `docs/docker/preview/ai-insights-test-error-dark.png` | 测试连接失败：`模型不存在或不可用：deepseek-flash（可用模型：deepseek-chat / deepseek-reasoner）` |
| `docs/docker/preview/ai-insights-panel-error-dark.png` | 趋势页面板错误态：标题「模型配置有误」+ 具体原因 + 重试 |

## 兼容性与限制

- 旧客户端继续读取 `error.code` / `error.message`；顶层 `code` / `message`
  是新增字段，不改变成功响应。
- `llmconfig.Test` 新增的 `code` 字段为可选；成功时省略。
- `llm_invalid_model` 依赖上游错误文本或错误 param/code 识别；如果自定义网关
  把模型错误改写成完全无关的 200 空内容，仍会进入 `llm_invalid_response`，
  但 message 会明确提示检查模型名称并给出预设可用模型。
- 聚合 KPI 的 health 计数范围是「本次实际分析的 accounts」，不是全部可见
  凭证；无指标账号只在 `skipped` 中单独呈现。该口径已写入 API.md 和
  `docs/docker/ai-insights.md`。
