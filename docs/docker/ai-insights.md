# AI 趋势分析部署说明

「趋势统计」页顶部的 AI 分析是可选的只读能力：把当前筛选窗口的聚合数据发送给
运维者选择的模型服务，返回总结、关键要点和可执行建议。它不会修改任何配置，也
不会自动切换账号；所有输出都只是建议。

完整供应商预设与面板行为见 [`docker/README.md`](../../docker/README.md#ai-趋势分析可选)，
接口契约见 [`docker/backend/API.md`](../../docker/backend/API.md#ai-insights-read-scope)。

## 配置

推荐在网页中配置，不需要修改 compose，也不需要重启容器：

1. 登录后打开「系统设置 → AI 分析」；
2. 打开「启用 AI 分析」总开关；
3. 按 **供应商 → Base URL → API Key → 模型 → 分析刷新间隔** 的顺序填写。
   供应商列表按 MyToken 分组：「MyToken 供应商」包含 DeepSeek、智谱 GLM、
   小米 MiMo、火山方舟、New API；「其他」包含 OpenAI、Anthropic、Gemini、
   Moonshot、Qwen、Ollama、自定义（OpenAI 兼容）。Base URL 与模型会自动填入
   预设值，可手动修改；点击模型输入框旁的 **「获取可用模型」** 会调用供应商的
   模型列表接口，列出当前 Key/套餐真正可用的模型，点击即可填入；
4. 选择「分析刷新间隔」：5 / 10 / 30 / 60 分钟，或「手动」（只有点击 AI 分析
   面板的「刷新」才重新生成）；
5. 填好 API Key（Ollama 可留空）后先点「测试连接」做一次最小模型调用，最后保存；
6. 保存后立即生效，旧的分析缓存会被清空。

页面不再展示静态「可用模型：glm-4-flash」之类的推荐；预设模型名只是初始值，
是否在套餐内、是否单独计费，以「获取可用模型」的返回和服务商账单为准。

MyToken 供应商的预设细节：

- `deepseek`：`https://api.deepseek.com/v1`，预填模型 `deepseek-chat`。
- `glm`：`https://open.bigmodel.cn/api/paas/v4`，不预填模型（套餐差异大）。
- `xiaomi`：`https://api.xiaomimimo.com/v1`，不预填模型；提示「获取可用模型或
  手动填写（如 mimo-v2.5-pro）」。token-plan 变体由用户把 Base URL 改为
  `https://token-plan-cn.xiaomimimo.com/v1`。
- `volcengine`：`https://ark.cn-beijing.volces.com/api/v3`，不预填模型（Ark
  常用 `ep-...` endpoint id 作为模型名），请手动填写或获取。
- `newapi`：没有默认 Base URL，必须填写自己的 New API / One API 网关地址
  （OpenAI 兼容），模型不预填。旧的 `custom` 配置和已保存的 provider 值保持
  兼容。

`CommandCode` / `OpenCode` / `Routin` 只有用量读取接口、没有对话接口，因此不
列入 LLM 供应商；需要时可用「自定义」接任意 OpenAI 兼容网关。

API Key 由管理员会话提交后，使用独立的 HKDF 派生密钥以 AES-256-GCM 加密保存在
SQLite（`system_settings` 的 `llm.api_key`）；`GET /api/v1/settings/llm` 只返回
掩码（如 `sk-****abcd`），留空保存表示保持现有 Key 不变。Key 不会回传明文，
也不会写入日志。

### 环境变量兜底（可选）

环境变量仍然可用，但只在**网页从未保存过 AI 配置**时生效。优先级为
「网页配置 > 环境变量」；在网页关闭总开关后，即使环境变量仍配置，AI 分析也会
停用。需要兜底时，取消 `docker/docker-compose.prod.yml` 中对应注释：

| 变量 | 必填 | 默认 | 说明 |
| --- | --- | --- | --- |
| `MYTOKEN_LLM_PROVIDER` | 是 | 空（禁用） | `deepseek` / `glm` / `xiaomi` / `volcengine` / `newapi` / `openai` / `anthropic` / `gemini` / `moonshot` / `qwen` / `ollama` / `custom` |
| `MYTOKEN_LLM_API_KEY` | 除 Ollama 外 | 空 | 只存在于进程环境；留空即不启用 |
| `MYTOKEN_LLM_MODEL` | `glm` / `xiaomi` / `volcengine` / `newapi` / `custom` 必填 | 供应商预设 | 例如 `deepseek-chat`、`moonshot-v1-8k`、`qwen-plus`；GLM 等套餐制供应商请先在网页用「获取可用模型」确认套餐内模型 |
| `MYTOKEN_LLM_BASE_URL` | `newapi` / `custom` 必填 | 供应商预设 | 必须为 `http(s)://host`，不能带用户信息、查询串或片段 |
| `MYTOKEN_LLM_TIMEOUT_SECONDS` | 否 | `120` | 单次模型 HTTP 请求超时（秒），`1..300`；网页配置路径固定 120 秒，不受此变量影响 |
| `MYTOKEN_LLM_MAX_TOKENS` | 否 | `4096` | 输出上限，`64..32000` |

兜底配置错误（未知供应商、`custom` 缺少 Base URL/模型、超时或 token 越界）会让
进程在启动时失败；缺少 API Key 则视为未配置，服务正常启动，页面显示「去设置」。
网页保存的配置会在保存时校验，非法值返回 `400 invalid_llm_settings`。

### 常用示例

DeepSeek（网页中选择预设后默认即为此配置）：

```dotenv
MYTOKEN_LLM_PROVIDER=deepseek
MYTOKEN_LLM_API_KEY=sk-...
MYTOKEN_LLM_MODEL=deepseek-chat
```

自建 New API / One API 网关：在网页中选择 `newapi`（或 `custom`），填写网关
Base URL、模型与 Key；等价的兜底环境变量为：

```dotenv
MYTOKEN_LLM_PROVIDER=newapi
MYTOKEN_LLM_BASE_URL=https://gateway.example.com/v1
MYTOKEN_LLM_API_KEY=sk-...
MYTOKEN_LLM_MODEL=gpt-4o-mini
```

本机 Ollama（Linux 主机还需给容器加
`extra_hosts: ["host.docker.internal:host-gateway"]`）：在网页中选择 `ollama`，
API Key 留空即可；等价兜底环境变量为：

```dotenv
MYTOKEN_LLM_PROVIDER=ollama
MYTOKEN_LLM_MODEL=llama3.1
```

### 接口

均要求管理员会话：

- `GET /api/v1/settings/llm` →
  `{enabled, provider, baseUrl, model, apiKeyMasked, cacheTtlMinutes, source}`，
  `source` 为 `db` / `env` / `none`；`cacheTtlMinutes` 为 5/10/30/60 或
  `0`（手动）；
- `PUT /api/v1/settings/llm` → 保存并立即生效；`apiKey` 可省略或留空表示保持
  现有 Key；`cacheTtlMinutes` 可省略（保持原值，默认 10），保存会清空分析
  缓存；
- `POST /api/v1/settings/llm/test` → 用请求参数（未传 Key 时复用已保存 Key）
  做一次最小模型调用，返回 `{ok, code?, message}`，不落库；
- `POST /api/v1/settings/llm/models` → 按供应商协议拉取当前 Key/套餐的模型
  列表，返回 `{ok, models: string[], message?}`；未传 Key 时复用已保存 Key，
  再回退环境变量 Key。请求不落库，未保存的新 Key 只在本次请求中使用。

「获取可用模型」的协议差异：

| 供应商 | 请求 | 解析 |
| --- | --- | --- |
| OpenAI 兼容（`openai` / `deepseek` / `glm` / `xiaomi` / `volcengine` / `newapi` / `moonshot` / `qwen` / `custom`） | `GET {base}/models`，`Authorization: Bearer <key>` | `data[].id` |
| Ollama | 先 `GET {base}/models`；失败回退 `GET {base 去掉 /v1}/api/tags` | `data[].id` / `models[].name` |
| Anthropic | `GET {base}/v1/models`，`x-api-key` + `anthropic-version: 2023-06-01` | `data[].id` |
| Gemini | `GET {base}/v1beta/models?key=...` | `models[].name`（去掉 `models/` 前缀），仅保留 `supportedGenerationMethods` 含 `generateContent` 的模型 |

结果会去空、去重并按字母序排序；空列表返回 `ok:true` 并提示
「该 Key/套餐没有返回可用模型」。请求超时 15 秒，成功结果按
provider + Base URL + Key 哈希在内存缓存 60 秒，保存配置或重启即失效；Key 不
落盘、不回传、不写日志。401/403、限流、网络不可达等失败返回 HTTP 200 +
`ok:false` 和与「测试连接」相同的可读、脱敏错误。

### 错误提示

「测试连接」和趋势页 AI 面板使用同一套错误分类。失败时接口返回可读、脱敏的
`message`；趋势页的 `502` 还会带机器可读的 `code`（旧的 `error.code` /
`error.message` 字段保留）：

| code | 提示 | 原因 |
| --- | --- | --- |
| `llm_invalid_model` | `模型不存在或不可用：deepseek-flash；请在「系统设置 → AI 分析」中获取可用模型` | 模型名不存在或不可用；不再推荐具体模型名 |
| `llm_unauthorized` | `API Key 无效或无权限` | 上游返回 401/403 |
| `llm_rate_limited` | `触发限流，请稍后重试` | 上游返回 429 |
| `llm_unreachable` | `无法连接 Base URL（地址或网络问题）` | DNS、连接被拒、TLS 等真正的连接失败；不会回显 URL |
| `llm_timeout` | `模型响应超时（超过 120 秒），请稍后重试或换用更快的模型` | 单次请求超过超时预算（`context.DeadlineExceeded` / `net.Error.Timeout`）；思考模型慢不再误报为「无法连接」 |
| `llm_invalid_response` | `模型未返回有效内容，请稍后重试` | 上游 2xx 但没有可用内容，或输出不是要求的分析 JSON |
| `llm_unavailable` | `上游返回 HTTP 500：…` | 其他非 2xx；上游文本会截断并脱敏，不含 API Key |

### 超时与重试

- 每次模型 HTTP 请求独立计时 **120 秒**：网页配置路径固定 120 秒；环境变量兜底
  路径由 `MYTOKEN_LLM_TIMEOUT_SECONDS` 控制（默认 120 秒，`1..300`）。
- 一次分析最多调用模型两次（首次回答 + 一次 JSON 纠错重试），整体上限为
  **2 × 单次超时 = 240 秒**。思考模型内部因输出上限被思考占满而翻倍
  `max_tokens` 的重试也计入这 240 秒。该上限从分析开始时独立计时，**不随
  浏览器断开而取消**：用户离开页面后分析仍会完成并写入缓存，回来时直接复用。
- 「测试连接」保持 20 秒；「获取可用模型」保持 15 秒。
- 服务端未设置 `WriteTimeout`，不会在 240 秒前主动断开；但反向代理的读超时
  常默认为 60 秒。若通过 nginx / Caddy / Traefik 暴露服务，请把上游读超时调高
  到 **≥ 250 秒**（例如 nginx `proxy_read_timeout 300s`、Caddy
  `reverse_proxy` 配 `transport http { read_timeout 300s }`）。浏览器 `fetch`
  默认没有总超时，长请求会一直等待结果。
- 超时与连接失败已分开归类：只有 DNS、连接被拒、TLS 等真正的连接问题才返回
  `llm_unreachable`；模型太慢返回 `llm_timeout`。

常见排查：

- 模型名不确定时不要猜：在「系统设置 → AI 分析」点击「获取可用模型」，从当前
  Key/套餐实际返回的列表中选择；GLM Coding Plan 等套餐可能不包含
  `glm-4-flash` 之类的通用模型，选错会单独计费。
- 401/403 先检查 Key 是否复制完整、是否与所选供应商匹配；429 稍后重试或
  降低分析频率；`llm_unreachable` 检查 Base URL、容器 DNS/代理与网络；
  `llm_timeout` 可稍后重试或换用更快的非思考模型，并确认反向代理读超时
  不低于 250 秒。

## 数据与隐私

发送给模型服务的只有聚合字段：

- 凭证名称、供应商 ID、快照类型、健康状态、是否启用；
- 主指标名称与语义、当前值、窗口最小/最大值、日均消耗；
- 重置时间与剩余分钟、是否越过 80%/95%；
- 余额窗口起止与变化、24h 可用率；
- 全局 KPI（总数、在用/停用数、已分析/跳过数、健康计数、同步成功率、
  活跃告警数）与数据窗口。健康计数只统计 `accounts` 数组中、与该账户
  `health` 字段一致的账户；停用账户记为 `disabled`，不会计入 warning /
  critical。当前窗口没有可分析主指标（配额或余额）的账户会单独列入
  `skipped` 和 `skippedAccounts`，不会被当作 critical 账户。

**不会发送**原始采样点位、凭据密文、Cookie、API Token、模型 API Key 或供应商
响应内容。网页保存的模型 Key 以 AES-256-GCM 加密保存在 SQLite，环境变量 Key
只存在于进程环境；日志和错误信息会脱敏 Key，接口只返回掩码。

注意：账户名和指标名可能含有业务信息，聚合数据会离开你的服务器。对隐私敏感的
部署建议使用本机/内网 Ollama，或经自建网关转发，并遵守所选服务的数据保留政策。

## 缓存、成本与稳定性

- 服务端按 `(时间窗口, scope, account_id, 供应商, 模型, Base URL)` 在内存缓存，
  TTL 取「分析刷新间隔」：5/10/30/60 分钟，默认 10 分钟。「手动」模式下缓存
  不会自动过期，只有面板「刷新」（`refresh=1`）才重新生成；保存 AI 设置会
  清空缓存。响应中的 `cacheTtlMinutes` 让前端无需再次读取设置即可判断何时
  后台刷新。
- 生成中的分析不随浏览器断开而取消（`context.WithoutCancel` + 独立超时），
  完成后照常写入缓存。
- 浏览器按同一筛选条件把上次结果写入 `sessionStorage`：面板重新挂载时先立即
  显示，TTL 未到不重复请求，TTL 到期或手动刷新才后台重新生成。趋势页同时
  记住上次的时间范围，避免返回页面时 key 变化导致重新生成。
- 结果带 `stats`：`{durationMs, inputTokens, outputTokens, totalTokens,
  provider, model, cached, generatedAt}`。tokens 由三种协议解析并归一化
  （OpenAI `usage.prompt_tokens/completion_tokens/total_tokens`、Anthropic
  `usage.input_tokens/output_tokens`、Gemini `usageMetadata.*`）；重试时
  tokens 与耗时累加。缓存命中沿用原 stats，只把 `cached` 置为 `true`。
  面板底部展示 provider · model · 耗时 · tokens（输入/输出）· 生成时间与
  「缓存 · X 分钟前生成」。
- 每次未命中缓存消耗一次模型请求；输出受 `MYTOKEN_LLM_MAX_TOKENS` 限制。
- 模型输出会经过枚举归一化、条数上限（要点/建议各 ≤5）和长度裁剪；解析失败
  会自动要求「只输出 JSON」重试一次，仍失败返回 502 可读错误，页面可重试。
- 窗口短于 24 小时时，百分比日均消耗按窗口内变化换算为每日速率（波动较大），
  余额型账户不估算日均消耗；prompt 会要求模型在 caveats 中说明。
- 面板固定显示「AI 生成，仅供参考」。模型结论可能不准确，不能替代供应商账单。

## 验证

```bash
# 未配置态
curl -s -b cookies.txt http://127.0.0.1:8080/api/v1/insights?range=24h
# {"enabled":false,"reason":"not_configured"}

# 读取网页配置（只返回掩码）
curl -s -b cookies.txt http://127.0.0.1:8080/api/v1/settings/llm
# {"enabled":true,"provider":"deepseek","baseUrl":"...","model":"deepseek-chat","apiKeyMasked":"sk-****abcd","cacheTtlMinutes":10,"source":"db"}

# 测试连接（不落库）
curl -s -b cookies.txt -H 'Content-Type: application/json' \
  -d '{"provider":"deepseek","apiKey":"sk-..."}' \
  http://127.0.0.1:8080/api/v1/settings/llm/test
# {"ok":true,"message":"连接成功，模型已响应"}

# 测试连接失败（模型名错误；不落库）
curl -s -b cookies.txt -H 'Content-Type: application/json' \
  -d '{"provider":"deepseek","model":"deepseek-flash","apiKey":"sk-..."}' \
  http://127.0.0.1:8080/api/v1/settings/llm/test
# {"ok":false,"code":"llm_invalid_model","message":"模型不存在或不可用：deepseek-flash；请在「系统设置 → AI 分析」中获取可用模型"}

# 获取当前 Key/套餐可用的模型（不落库；返回示例，非真实套餐列表）
curl -s -b cookies.txt -H 'Content-Type: application/json' \
  -d '{"provider":"glm","apiKey":"sk-..."}' \
  http://127.0.0.1:8080/api/v1/settings/llm/models
# {"ok":true,"models":["glm-4.5","glm-4.6"]}
```

已配置但供应商不可达时，趋势页面板会显示「无法连接模型服务」及具体原因，
并提供「重试」按钮；其他错误（认证、限流、模型名、返回内容）会显示对应的
标题与可读 message。

本地可在 `docker/web` 使用 `VITE_MOCK=1 pnpm dev` 查看 demo 数据；真实联调需要
至少一个可用的模型 Key。

## 界面预览

- 设置表单按「供应商 → Base URL → API Key → 模型（+获取可用模型）→ 分析刷新间隔 → 测试连接 → 保存」排列，供应商按 MyToken 与其他分组：
  ![AI 设置顺序](preview/ai-insights-settings-order-dark.png)
- 趋势页面板底部展示 provider · model · 耗时 · tokens（输入/输出）· 生成时间与缓存标记：
  ![AI 分析生成指标](preview/ai-insights-stats-dark.png)
