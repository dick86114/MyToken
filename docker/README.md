# MyToken Docker 版

MyToken 生态的 7×24 自托管服务端：单容器同时提供内嵌 Web 看板、REST API、SSE
实时推送与本地 SQLite 缓存。当前后端已包含 12 家供应商 Adapter 与真实采集调度器：
所有上游请求只由调度器或凭证连接测试发起，Web/API/SSE 读取路径只访问本地缓存。

- 后端：Go 1.23（`go.mod` 与 CI 测试工具链；Docker 镜像构建使用 `golang:1.27-alpine` 以包含安全修复）、chi v5、`modernc.org/sqlite`（纯 Go，`CGO_ENABLED=0`）
- 前端：`docker/web`（React + Vite）构建产物内嵌进 Go 二进制（`embed.FS`）
- 运行镜像：`gcr.io/distroless/static-debian12:nonroot`，UID `65532`
- API 契约与 DTO：[backend/API.md](backend/API.md)

> 仓库尚未声明开源许可证。本目录代码与镜像产物受仓库既有条款约束，请勿自行
> 发布或再分发。永远不要把真实密钥、Token、Cookie 或本地 `data/` 目录提交到
> 仓库。

## 目录

```text
docker/
├── Dockerfile              # node 构建前端 → golang 构建二进制 → distroless 运行
├── docker-compose.yml      # 本地开发：构建镜像、/data 卷、健康检查
├── docker-compose.prod.yml # 服务器部署：拉取 Docker Hub 镜像、仅绑定 127.0.0.1
├── .env.example            # 本地开发环境变量模板
├── .dockerignore
├── backend/
│   ├── go.mod              # module github.com/mytoken/server (Go 1.23; 镜像构建用 golang:1.27-alpine)
│   ├── cmd/mytoken-server/ # 入口、优雅退出、-healthcheck 子命令
│   ├── web_embed.go        # //go:embed all:dist（dist/index.html 为占位页）
│   ├── internal/           # config crypto storage model providers scheduler transfer api web
│   ├── testdata/           # provider 响应夹具、备份夹具、Swift Codable 兼容脚本
│   ├── API.md
│   └── Makefile
└── web/                    # React + Vite 前端源码（构建输出到 backend/dist）
```

## 快速开始（Docker Compose）

前置条件：Docker 20.10+（Compose v2）。`docker/web` 源码随仓库提供，镜像构建
会在 `node:22-alpine` 阶段通过 Corepack + `pnpm-lock.yaml` 自动执行
`pnpm install --frozen-lockfile && pnpm run build`。

```bash
cd docker

# 推荐自己生成并妥善保管 32 字节主密钥；也可留空让容器自动生成 /data/master.key
export MYTOKEN_MASTER_KEY="$(openssl rand -hex 32)"
export MYTOKEN_ADMIN_PASSWORD='请替换为强口令'

# 开发模板默认只绑定 127.0.0.1 且关闭私网出站；按需通过环境变量/.env 调整
docker compose up -d --build
docker compose logs -f mytoken
```

打开 `http://127.0.0.1:8080`（`docker-compose.yml` 默认只绑定本机回环；如需从局域网/
NAS 访问，请设置 `MYTOKEN_BIND_ADDRESS=0.0.0.0` 或指定网卡 IP，公网服务器请改用下方
`docker-compose.prod.yml` + HTTPS 反向代理）。本地需要访问同机或局域网 New API 时，设置
`MYTOKEN_ALLOW_PRIVATE_UPSTREAM=true`：

- 设置了 `MYTOKEN_ADMIN_PASSWORD`：启动时会用该口令创建默认实例管理员账号
  `admin`（个人 workspace「admin 的空间」），直接用用户名 `admin` + 该口令登录；
  旧版单用户客户端仅发送密码仍可登录只有 1 个账号的实例。
- 未设置：首次访问进入初始化流程（`POST /api/auth/setup`，可填写用户名，默认
  `admin`；旧版客户端只发密码同样兼容）。
- 多账号：实例管理员可在 Web「设置 → 账号」创建/禁用/重置其他用户；owner/admin
  可在「成员」中按用户名把已有账号加入当前 workspace 并分配 `owner/admin/member/viewer`
  角色。不同 workspace 的凭证/告警/Token/分享/偏好数据完全隔离；每个账号只看到
  自己所属 workspace，不能自助注册。

`MYTOKEN_MASTER_KEY` 未设置时，首次启动会在 `/data/master.key` 生成随机密钥
（权限 `0600`）并在日志中提醒备份；**密钥值永远不会写入日志**。丢失该文件
（或更换环境变量主密钥）会导致已加密的凭证无法解密。

### 数据卷权限

容器以 `65532:65532`（distroless nonroot）运行。开发与生产 Compose 模板都已内置
一次性 `mytoken-init` 服务自动修正 `./data` 属主。如手动 `docker run` 或跳过 init，
请先修正属主：

```bash
mkdir -p data
sudo chown -R 65532:65532 data
```

数据目录内容：

| 文件 | 说明 |
| --- | --- |
| `mytoken.db` (+ `-wal`/`-shm`) | SQLite（WAL 模式），含凭证密文、最新快照、设置与审计 |
| `master.key` | 自动生成的主密钥（仅在使用环境变量失败时）；不要提交或外传 |

## 环境变量

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `MYTOKEN_MASTER_KEY` | 空 | 32 字节主密钥，Hex 或 Base64；空则读取/生成 `/data/master.key` |
| `MYTOKEN_ADMIN_PASSWORD` | 空 | 默认管理员 `admin` 的启动引导密码（8–72 字节）。仅库中没有任何账号时创建 `admin` + 默认 workspace；已有账号时默认保留库中密码（除非同时设置 `MYTOKEN_FORCE_RESET_PASSWORD=true`）。不符合密码策略时启动失败并明确报错 |
| `MYTOKEN_FORCE_RESET_PASSWORD` | `false` | 设为 `true` 时启动允许用非空 `MYTOKEN_ADMIN_PASSWORD` 覆盖库中 `admin` 账号的密码哈希（并递增 `session_version` 使旧会话失效）。同样先校验 8–72 字节密码策略，不合格时拒绝启动且不覆盖原密码 |
| `MYTOKEN_COOKIE_SECURE` | `auto` | 会话 Cookie `Secure` 策略：`auto`（识别直接 TLS 或反代 `X-Forwarded-Proto: https`）、`true`、`false` |
| `MYTOKEN_TRUSTED_PROXIES` | 空 | 可信反向代理 CIDR 列表（英文逗号分隔，如 `127.0.0.1/32` 或 Docker 网桥网段）。仅当直连对端命中这些网段时才解析 `X-Forwarded-For` 可信链取真实客户端 IP（用于登录锁定与匿名限流）；默认空表示忽略 XFF、按直连对端地址 |
| `MYTOKEN_EXTENSION_ORIGINS` | 空 | 允许通过同源写守卫的浏览器扩展完整 Origin 白名单（英文逗号分隔，如 `chrome-extension://<扩展ID>`、`moz-extension://<UUID>`、`safari-web-extension://<ID>`；非法条目拒绝启动）。默认空表示不再放行任意扩展 Origin，与跨站请求同等拒绝（403）。仓库未固定 MyToken 扩展 ID；使用扩展 Docker 模式的 `POST /api/v1/refresh` 时需在扩展管理页查看扩展 ID 并填入 `chrome-extension://<ID>`（只读 `GET /api/v1/summary` 不受影响） |
| `MYTOKEN_EMBED_ENABLED` | `false` | 是否启用公开 `/embed`、`/api/v1/embed/summary` 与 `/badge/*.svg`；关闭时统一返回 `404`（不影响 `/share/{token}`） |
| `MYTOKEN_EMBED_REQUIRE_TOKEN` | `false` | 开启后嵌入与徽章接口要求具备 `embed` Scope 的 Token 并按白名单过滤 |
| `MYTOKEN_EMBED_FORCE_HIDE_BALANCE` | `true` | 开启后服务端强制忽略 `?hideBalance=false`，剥离所有余额与金额文本 |
| `MYTOKEN_EMBED_FRAME_ANCESTORS` | `'self'` | 嵌入页 `Content-Security-Policy: frame-ancestors` 策略（严格校验禁止注入，最长 512 字节、最多 16 个来源，与 Web 设置常量一致；可在 Web 设置持久化覆盖） |
| `MYTOKEN_MCP_QUERY_TOKEN` | `false` | 是否允许 `/mcp`（仅 `POST/GET/DELETE /mcp`）在缺少 Bearer 时通过 `?token=mt_...` 回退认证。默认 `false`：任何带 `token` 查询参数的 `/mcp` 请求一律 `401`（不校验、不回显，带有效 Bearer 也不接受）；设为 `true`/`1` 开启后 Bearer 仍优先，header 无效不回退 query。仅建议在 HTTPS 反代后给无法设置请求头的客户端使用：URL 凭证会进入代理/访问日志与浏览器历史，请使用仅含 `mcp` scope 的专用短有效期 Token，并在反代层关闭或脱敏 query 日志（见「反向代理与 HTTPS」） |
| `MYTOKEN_REFRESH_COOLDOWN_SEC` | `30` | 手动刷新全局/单账户冷却秒数，`0` 表示关闭 |
| `MYTOKEN_SYNC_WORKERS` | `4` | 采集并发数，范围 `1..8` |
| `MYTOKEN_ALLOW_PRIVATE_UPSTREAM` | `false` | 是否允许 Adapter 与告警 Webhook/SMTP 访问 RFC1918 / Docker 内网（开发与生产 Compose 默认均为 `false`；本地访问同机/局域网 New API 时显式设为 `true`；无论真假恒定拦截云元数据（含 `192.0.0.0/24`）与链路本地地址）。AI 趋势分析的 LLM 路径恒定放行本机回环、`host.docker.internal` 与 RFC1918 私网（自建 Ollama/局域网模型），同时恒定拦截云元数据/链路本地，不受此变量影响 |
| `MYTOKEN_LAN_ALLOW_LOOPBACK` | `false` | 迁移拉取（`mytoken-transfer://v1`）是否允许回环目标（`127.0.0.0/8`、`::1`、`localhost`）。默认拒绝回环、只允许 RFC 1918 局域网地址；仅本机开发或测试需要回环目标时设为 `true`。每个 workspace 10 次/60 秒、并发每 workspace 1 个、进程级并发 4 个，超限返回 `429 rate_limited`；该接口仅面向可信 workspace 成员 |
| `MYTOKEN_BIND_ADDRESS` | `127.0.0.1` | 仅 `docker-compose.yml`（开发模板）使用的端口绑定地址。默认只绑定回环；需要局域网/NAS 访问时设为 `0.0.0.0` 或指定网卡 IP。生产模板固定绑定 `127.0.0.1` |
| `MYTOKEN_UPDATE_IMAGE` | `dick86114/mytoken` | Docker Hub 仓库（`namespace/repo`），用于左上角版本提醒；查询缓存 ≥1 小时、超时 3 秒，失败静默 |
| `MYTOKEN_LLM_PROVIDER` | 空 | 可选兜底：AI 趋势分析供应商。推荐在网页「系统设置 → AI 分析」配置；仅当网页未保存配置时生效。可选 `deepseek` / `glm` / `xiaomi` / `volcengine` / `newapi` / `openai` / `anthropic` / `gemini` / `moonshot` / `qwen` / `ollama` / `custom` |
| `MYTOKEN_LLM_API_KEY` | 空 | 可选兜底 Key；网页配置优先。网页保存的 Key 以 AES-256-GCM 加密写入 SQLite，只回传掩码；环境变量 Key 只存在于进程环境。两者都不会写日志 |
| `MYTOKEN_LLM_MODEL` | 预设默认 | 可选兜底模型名；网页配置优先。`glm` / `xiaomi` / `volcengine` / `newapi` / `custom` 必填 |
| `MYTOKEN_LLM_BASE_URL` | 预设默认 | 可选兜底 Base URL；网页配置优先。仅允许 `http`/`https`，禁止 URL 内嵌用户名密码；恒定拒绝云元数据/链路本地地址与 metadata 主机名，放行本机回环、`host.docker.internal` 与 RFC1918 私网 |
| `MYTOKEN_LLM_TIMEOUT_SECONDS` | `120` | 环境变量兜底路径的单次模型 HTTP 请求超时（秒），范围 `1..300`；网页配置路径固定 120 秒。一次分析最多两次调用，整体上限 240 秒；解析失败或思考占满输出上限都会自动重试一次 |
| `MYTOKEN_LLM_MAX_TOKENS` | `4096` | 环境变量兜底路径的模型输出 token 上限，范围 `64..32000`。思考模型占满上限时内部翻倍重试一次（最高 `32000`） |
| `MYTOKEN_DATA_DIR` | `/data` | SQLite 与主密钥所在目录 |
| `PORT` | `8080` | HTTP 监听端口 |

环境变量非法（如主密钥长度错误、worker 超范围）时进程拒绝启动，错误信息不会
回显密钥内容。

## AI 趋势分析（可选）

「趋势统计」页顶部有一个只读的 **AI 分析** 面板：它把当前筛选窗口的聚合数据
交给大模型，生成总结、关键要点和可执行建议。建议只会提示人工操作，**不会自动
修改配置、不会自动切换账号，也不会写回任何数据**。

未配置时接口返回 `{"enabled":false,"reason":"not_configured"}`，页面展示配置
提示，功能完全禁用。

### 启用

推荐直接在网页配置，**无需改 compose、无需重启容器**：

1. 打开「系统设置 → AI 分析」；
2. 启用总开关，按 **供应商 → Base URL → API Key → 模型 → 分析刷新间隔** 的
   顺序填写；模型输入框旁的 **「获取可用模型」** 会调用供应商的模型列表接口，
   列出当前 Key/套餐真正可用的模型，点击即可填入（也可手动填写）。列表只在
   页面内使用，不会保存；
3. 选择「分析刷新间隔」：5 / 10 / 30 / 60 分钟，或「手动」（只有点击 AI 分析
   面板的「刷新」才重新生成）；
4. 填好 API Key（Ollama 可留空）后先点「测试连接」确认可用，最后保存；
5. 保存后立即生效，旧的分析缓存会被清空。

> 页面不再硬编码任何供应商的「可用模型」推荐。预设模型名只作为初始值，
> 是否在套餐内、是否额外计费，请以「获取可用模型」返回的列表和服务商账单为准。
> GLM、小米 MiMo、火山方舟和 New API 不预填模型：套餐、endpoint id 与网关差异
> 较大，请用当前 Key 获取可用模型或手动填写。

API Key 由管理员会话提交后，使用独立 HKDF 派生密钥以 AES-256-GCM 加密保存在
SQLite 中；`GET /api/v1/settings/llm` 只返回掩码（如 `sk-****abcd`），留空保存
表示保持现有 Key 不变。

环境变量保留为**可选兜底**：只有当网页从未保存过 AI 配置时才读取。优先级为
「网页配置 > 环境变量」；在网页关闭总开关后，即使环境变量仍配置，AI 分析也会
停用。需要继续用环境变量时，取消 `docker-compose.prod.yml` 中对应的
`MYTOKEN_LLM_*` 注释即可：

```dotenv
MYTOKEN_LLM_PROVIDER=deepseek
MYTOKEN_LLM_API_KEY=sk-...
MYTOKEN_LLM_MODEL=deepseek-chat
# 可选：MYTOKEN_LLM_BASE_URL / MYTOKEN_LLM_TIMEOUT_SECONDS / MYTOKEN_LLM_MAX_TOKENS
```

### 供应商预设

设置页按 MyToken 自身的供应商顺序分组：**MyToken 供应商** 在前，**其他** 在后。
`CommandCode` / `OpenCode` / `Routin` 只有用量读取接口、没有对话接口，因此不在
LLM 供应商列表中；需要时可用「自定义」接任意 OpenAI 兼容网关。

| 分组 | 供应商 | 默认 Base URL | 默认模型 | 协议 |
| --- | --- | --- | --- | --- |
| MyToken | `deepseek` | `https://api.deepseek.com/v1` | `deepseek-chat` | OpenAI 兼容 |
| MyToken | `glm` | `https://open.bigmodel.cn/api/paas/v4` | 无默认，需填写或获取 | OpenAI 兼容 |
| MyToken | `xiaomi` | `https://api.xiaomimimo.com/v1` | 无默认，需填写或获取 | OpenAI 兼容 |
| MyToken | `volcengine` | `https://ark.cn-beijing.volces.com/api/v3` | 无默认，需填写或获取 | OpenAI 兼容 |
| MyToken | `newapi` | 必填 Base URL | 无默认，需填写或获取 | OpenAI 兼容 |
| 其他 | `openai` | `https://api.openai.com/v1` | `gpt-4o-mini` | OpenAI 兼容 |
| 其他 | `anthropic` | `https://api.anthropic.com` | `claude-haiku-5-5` | Anthropic Messages |
| 其他 | `gemini` | `https://generativelanguage.googleapis.com` | `gemini-2.0-flash` | Gemini generateContent |
| 其他 | `moonshot` | `https://api.moonshot.cn/v1` | `moonshot-v1-8k` | OpenAI 兼容 |
| 其他 | `qwen` | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` | OpenAI 兼容 |
| 其他 | `ollama` | `http://host.docker.internal:11434/v1` | `llama3.1` | OpenAI 兼容 |
| 其他 | `custom` | 必填 Base URL | 必填模型 | OpenAI 兼容（任意网关） |

- 小米 MiMo 的 token-plan 变体使用
  `https://token-plan-cn.xiaomimimo.com/v1`，选择 `xiaomi` 后手动改 Base URL 即可。
- 火山方舟常用 endpoint id（形如 `ep-...`）作为模型名，请手动填写或获取。
- New API / One API 网关没有默认地址，必须填写自己的 Base URL。旧的 `custom`
  配置与已有保存值完全兼容。

Linux 主机使用 Ollama 时，还需给服务增加
`extra_hosts: ["host.docker.internal:host-gateway"]`（Compose 注释中已给出）。

「获取可用模型」按供应商协议调用模型列表接口：OpenAI 兼容供应商走
`GET {base}/models`（Ollama 失败时回退 `/api/tags`）；Anthropic 走
`GET {base}/v1/models`；Gemini 走 `GET {base}/v1beta/models` 并只保留支持
`generateContent` 的模型。请求超时 15 秒，结果在内存缓存 60 秒（保存配置即
失效），Key 不落盘、不回传、不写日志。空列表会提示「该 Key/套餐没有返回可用
模型」；上游失败沿用「测试连接」的可读错误分类。

### 行为与成本

- 只汇总**当前筛选范围**内的凭证：名称、供应商、类型、主指标、当前值、窗口
  最小/最大值、日均消耗、重置时间与剩余时间、是否越过 80%/95%、余额起止与
  变化、24h 可用率，以及全局在用/停用数、同步成功率、活跃告警数和数据窗口。
- 原始点位、凭据密文、Cookie、Token 和 API Key 都不会进入 prompt 或响应。
- `scope` 仅接受 `all` / `account`（省略时按是否携带 `account_id` 归一），其他值
  返回 `400 invalid_request`，不会进入缓存 key 或提示词。
- 结果按 `(workspace, 时间窗口, 规范化 scope, account_id, 供应商, 模型, Base URL)`
  在内存中缓存，容量上限 256 条（LRU 淘汰）；TTL 取设置里的「分析刷新间隔」
  （5/10/30/60 分钟，默认 10 分钟）。「手动」模式最长保留 7 天，期间只有面板
  「刷新」传 `refresh=1` 才重新生成；保存 AI 设置会清空缓存。运行中的分析不随
  浏览器断开而取消：离开页面后仍会完成并写入缓存，回来时直接命中。
- 只有未命中缓存的生成调用（含 `refresh=1`）才计费限流：每个 workspace 每 60 秒
  最多 10 次、同时最多 2 次生成，超限返回 `429 rate_limited`（带 `Retry-After`），
  不发起模型请求；缓存命中的轮询不受限。选型建议接口共用同一额度，其缓存同样
  按 workspace 隔离并做 256 条 LRU。
- 面板还会按筛选条件把上次结果写入浏览器 `sessionStorage`：重新进入页面或切换
  标签回来时先立即显示上次结果，并按同一 TTL 判断是否在后台刷新；「手动」模式
  不会自动刷新。页面会保留上次的时间范围，避免 key 无谓变化。
- 每次结果附带生成指标：`stats.durationMs`、输入/输出/合计 tokens、实际
  `provider`/`model`、`cached` 与 `generatedAt`；面板底部展示耗时、tokens 和
  「缓存 · X 分钟前生成」。缓存命中沿用原 stats。
- 每次未命中缓存会消耗一次模型请求，网页配置与环境变量兜底路径默认输出上限
  都是 `4096`（环境变量可用 `MYTOKEN_LLM_MAX_TOKENS` 覆盖）。思考模型（如
  `glm-5.3` / `glm-5.3-flash`）先输出思考内容、再输出最终答案；若思考占满上限
  （`finish_reason=length` 或只有 `reasoning_content`），服务端会自动把
  `max_tokens` 翻倍重试一次（最高 `32000`），仍失败才返回可读提示。请求不会
  给 GLM 发送 `thinking` 参数，避免 `glm-5.3` 因 `thinking.type=disabled` 返回
  HTTP 400。窗口短于 24 小时时，百分比日均消耗按窗口内变化换算为每日速率（波动
  较大），余额型账户不估算日均消耗；提示词中会明确要求模型说明该局限。
- 「测试连接」使用 `max_tokens=1024` 的单轮请求，给思考模型留出思考与作答空间，
  超时保持 20 秒（获取模型列表 15 秒）。
- 分析请求每次独立 120 秒（网页配置）或 `MYTOKEN_LLM_TIMEOUT_SECONDS`（环境变量
  兜底，默认 120 秒）；首次回答 + 一次纠错重试的整体上限为 240 秒，该上限与
  浏览器连接无关：客户端断开不会取消已开始的分析。服务端不设
  `WriteTimeout`，但反向代理默认读超时通常是 60 秒，经 nginx/Caddy/Traefik
  暴露时请把上游读超时调到 ≥ 250 秒（nginx `proxy_read_timeout 300s`）。
- 超时与连接失败分开：模型太慢返回 `llm_timeout`（「模型响应超时」），只有
  DNS、连接被拒、TLS 等真正的连接问题才返回 `llm_unreachable`。
- 模型输出会被解析、裁剪和校验（要点/建议各最多 5 条，枚举与长度受限）；
  解析失败自动要求「只输出 JSON」重试一次，仍失败返回 `502` 可读错误。
  模型名错误、Key 无效、限流、无法连接和上游异常都会映射为具体提示
  （`llm_invalid_model` 等），并附脱敏后的上游原因；不会再推荐任何具体模型名，
  请用「获取可用模型」查询当前 Key/套餐的模型列表。空响应不会
  默认提示「检查模型名称」；模型名提示只出现在上游明确返回 404/400
  model not found 时。思考占满输出上限时会明确提示 `max_tokens` 与重试建议。
  面板固定标注「AI 生成，仅供参考」。

### 隐私

分析所需的**聚合数据会发送到所选模型服务**，请据此选择供应商：
账户名、供应商和指标名可能包含业务信息；对隐私敏感时建议使用本机/内网
Ollama，或经自建 New API 网关转发，并遵守对应服务的数据保留政策。网页保存的
API Key 以 AES-256-GCM 加密保存在 SQLite；环境变量兜底 Key 只存在于进程环境。
两种方式都不会在日志或接口响应中出现明文，接口只返回掩码。

## 本地开发与测试

```bash
cd docker/web
pnpm install --frozen-lockfile && pnpm run build   # 输出 ../backend/dist（真实前端）

cd ../backend
CGO_ENABLED=0 go build ./...        # 纯 Go 静态构建（先构建前端才会内嵌真实页面）
CGO_ENABLED=0 go test ./...         # 全部单元测试
go test ./... -race                 # 竞态检测（需要 CGO）
go vet ./...
make build                          # 输出 backend/bin/mytoken-server
```

测试覆盖：主密钥解析/生成与权限、AES-256-GCM 往返与篡改检测、日志脱敏、SQLite
WAL/Schema 迁移、凭证与快照 CRUD、`ConfigurationBackupV1` 解析/预检/合并/覆盖/
完整与脱敏导出及 Swift 必需字段、管理员初始化/登录/5 次失败锁定、30 秒刷新冷却、
`/healthz`、空库 summary、API Token scope、SSE 初始帧、静态 SPA fallback、
设置读写与枚举校验、summary 扩展字段（metadata 脱敏/refreshIntervalSec/
nextRefreshAt/cacheHitRate）与缓存命中统计。

CI（GitHub Actions）：`.github/workflows/docker-ci.yml` 在 PR/push 命中
`docker/backend/**`、`docker/web/**`、`shared/**` 或相关 workflow 时运行 Go
`go vet ./...` + `go test -race ./...`（在 `docker/backend`）与 Web
`pnpm install --frozen-lockfile && pnpm lint && pnpm test && pnpm build`（在
`docker/web`）。`.github/workflows/docker-publish.yml` 的 `build` / `merge` 依赖
`test` job，手动发布镜像前必须先通过同一组测试门禁。本地可用相同命令复现
（见上方「本地开发与测试」）。

12 家供应商的 canonical 响应夹具位于 `backend/testdata/provider-responses/`
（Docker 后端黄金测试与 Chrome 扩展适配器契约测试共同读取，扩展 CI 监听该路径）。
共享契约位于 `shared/provider-contracts/`、`shared/transfer-schema/` 与
`shared/backup-schema/`；`shared/fixtures/usage/` 仅保留指向说明。

本地直接运行（不构建前端时使用占位 `dist/index.html`）：

```bash
MYTOKEN_DATA_DIR="$(mktemp -d)" \
MYTOKEN_MASTER_KEY="$(openssl rand -hex 32)" \
MYTOKEN_ADMIN_PASSWORD='local-dev-password' \
PORT=8080 go run ./cmd/mytoken-server
```

## Docker 构建

构建上下文是 `docker/` 目录：

```bash
cd docker
docker build -t mytoken:dev .
# 多架构
docker buildx build --platform linux/amd64,linux/arm64 -t mytoken:dev .
```

三个阶段：

1. `node:22-alpine`（digest 固定）：通过 Corepack 与 `web/pnpm-lock.yaml` 执行 `pnpm install --frozen-lockfile && pnpm run build`，将 Vite 产物输出到 `backend/dist`（工程规范锁定）。pnpm 版本 `12.25.1` 在 `web/package.json` 的 `packageManager`、Dockerfile 与 CI 三处对齐；
2. `golang:1.27-alpine`（digest 固定）：`CGO_ENABLED=0` 静态编译，`-trimpath -ldflags "-s -w"`。工具链镜像带当前 Go 安全修复，`go.mod` 声明的语言版本与 CI 的 `setup-go` 行为不变；
3. `gcr.io/distroless/static-debian12:nonroot`（digest 固定）：只含二进制，非 root、无 shell。

基础镜像（含 Compose 的 `busybox` init 镜像）均按 digest 固定以保证可复现构建；升级时同步更新 tag 注释与 digest。

distroless 没有 `wget`/`curl`，因此健康检查使用二进制自带的子命令：

```bash
/mytoken-server -healthcheck   # GET http://127.0.0.1:$PORT/healthz，成功退出 0
```

`docker-compose.yml` 已将 `HEALTHCHECK` 指向该命令（30s 间隔、5s 超时、3 次
重试、10s start period）。

## 发布镜像

GitHub Actions 工作流 [`.github/workflows/docker-publish.yml`](../.github/workflows/docker-publish.yml)
负责把多架构镜像发布到 Docker Hub，镜像名为 `<DOCKERHUB_USERNAME>/mytoken`。

触发方式：

- **仅手动发布**：在 GitHub Actions 中运行「发布 Docker 镜像」，填写 `version`
  （例如 `0.1.0`，可带 `v` 前缀）。手动触发时请在「Use workflow from」选择
  要构建的 tag 或分支，构建内容以所选 ref 为准。

工作流只由 `workflow_dispatch` 触发，不再随应用 `v*` 标签推送自动发布；Docker 镜像
版本线为 `0.1.x`，与应用 `v6.x` 标签解耦。输入的 `version` 即镜像版本号。

标签规则：

| 版本 | 推送的镜像标签 |
| --- | --- |
| `0.1.0`（正式版） | `0.1.0`、`latest` |
| `0.2.0-rc.1`（预发布） | `0.2.0-rc.1`（不更新 `latest`） |

构建平台为 `linux/amd64` 与 `linux/arm64`：两个架构分别在原生 runner
（`ubuntu-latest` 构建 amd64、`ubuntu-24.04-arm` 构建 arm64）上并行构建并推送单架构
镜像，再由独立的 merge 任务用 `docker buildx imagetools create` 合并成多架构
manifest，因此不再使用 QEMU 模拟。层缓存使用 GitHub Actions 缓存（`type=gha`，
按架构区分 scope）。

首次发布前需要：

1. 在 Docker Hub 创建 `mytoken` 仓库（仓库尚未声明开源许可证，建议设为 private，
   至少不要公开再分发）；
2. 在 GitHub 仓库的 Settings → Secrets and variables → Actions 中添加：
   - `DOCKERHUB_USERNAME`：Docker Hub 用户名；
   - `DOCKERHUB_TOKEN`：Docker Hub Access Token，权限需包含 **Read & Write**。

发布完成后可直接拉取：

```bash
docker pull <DOCKERHUB_USERNAME>/mytoken:latest
```

## 服务器部署

面向 7×24 运行的 Linux 服务器：直接拉取 Docker Hub 上已发布的镜像，不在服务器
本地构建。`docker-compose.prod.yml` 只把端口绑定到 `127.0.0.1:8080`，由本机
反向代理（Caddy/Nginx）对外提供 HTTPS，不直接暴露公网。

前置条件：

- Docker 24+ 与 Compose v2（`docker compose version` 验证）；
- 镜像仓库为 private 时先 `docker login`（Docker Hub 账号 + Access Token，需有
  该仓库的读取权限）；
- 反向代理已放行 80/443 端口。

### 目录与 .env

在服务器上准备部署目录，`docker-compose.prod.yml` 从仓库 `docker/` 复制：

```text
~/mytoken/
├── docker-compose.prod.yml
├── .env            # 权限建议 600，绝不提交到仓库
└── data/           # 首次启动时自动创建并修正属主（SQLite + master.key）
```

`.env` 示例（占位符替换为真实值，不要写进仓库、工单或聊天记录）：

```bash
# 完整镜像名：<DOCKERHUB_USERNAME>/mytoken:<版本号>
# 推荐固定版本号，升级/回滚只需改这一行；latest 仅用于尝鲜。
MYTOKEN_IMAGE=<DOCKERHUB_USERNAME>/mytoken:6.3.3

# 32 字节主密钥，生成一次后保持不变；必须与 data/ 一起备份。
# 生成命令：openssl rand -hex 32
MYTOKEN_MASTER_KEY=<openssl rand -hex 32 的输出>

# 管理员密码（至少 8 字符）。留空则使用首次访问的初始化流程。
# 已设置的密码会保留在数据库中；如需用该值强制覆盖请另设 MYTOKEN_FORCE_RESET_PASSWORD=true。
MYTOKEN_ADMIN_PASSWORD=<强口令>

# 公开嵌入与徽章安全策略（默认关闭，不影响 /share/{token}）
MYTOKEN_EMBED_ENABLED=false
MYTOKEN_EMBED_REQUIRE_TOKEN=false
MYTOKEN_EMBED_FORCE_HIDE_BALANCE=true
MYTOKEN_EMBED_FRAME_ANCESTORS='self'
MYTOKEN_COOKIE_SECURE=auto
```

### 数据卷权限

`./data` 由 Docker 在首次启动时以 root 身份创建。镜像基于 distroless nonroot，
容器内进程以 UID/GID `65532` 运行，对 root 属主的目录没有写权限，SQLite 会以
`SQLITE_CANTOPEN`（错误码 14，日志通常表现为 `ping sqlite: unable to open
database file`）启动失败。

`docker-compose.prod.yml` 已内置一次性 init 服务 `mytoken-init`（`busybox`，以
root 运行）：主服务通过 `depends_on` 的 `service_completed_successfully` 条件，
等待它执行完 `chown -R 65532:65532 /data` 后再启动。该命令幂等，只在首次部署或
`data/` 重建后实际改动文件，之后每次启动只是一次瞬时 chown 后立即退出，服务
不会常驻。

如需手动兜底（例如手动 `docker run`、不使用 Compose 或 init 被跳过），执行：

```bash
mkdir -p data
sudo chown -R 65532:65532 data
```

SELinux 主机（CentOS/RHEL/Fedora 等）还需要给绑定挂载加 `:Z` 标签，否则容器
仍然无法写入：把卷改为 `./data:/data:Z`。替代方案各有取舍：named volume（如
`mytoken-data:/data`）省去宿主目录的权限管理，但备份与迁移要改用
`docker volume` 命令，属主仍取决于卷的初始化方式；让容器以 root 运行最省事，
但削弱了 distroless nonroot 的隔离收益。生产环境推荐保持默认的 init + 65532。

### 启动

```bash
cd ~/mytoken
docker compose -f docker-compose.prod.yml pull
docker compose -f docker-compose.prod.yml up -d
docker compose -f docker-compose.prod.yml logs -f mytoken
```

首次访问 `http://127.0.0.1:8080`（或已配好的域名）完成初始化（用户名默认 `admin`），并在导入页上传
Mac 端导出的 `ConfigurationBackupV1` 备份。导入后调度器按各账户的
`refreshIntervalSec` 开始采集，也可调用 `POST /api/v1/refresh` 立即触发。

> 端口绑定在回环地址，无法直接用 `http://<公网IP>:8080` 访问。请先按下一节配置
> 反向代理，或临时使用 SSH 隧道：`ssh -L 8080:127.0.0.1:8080 <server>`。

### 反向代理与 HTTPS

公网部署必须在前面放一层 HTTPS 反向代理。Caddy 示例（`/etc/caddy/Caddyfile`）：

```caddyfile
mytoken.example.com {
    reverse_proxy 127.0.0.1:8080
}
```

重载 Caddy 后会自动申请并续期证书，且 Caddy 默认转发 `X-Forwarded-Proto: https`，
后端 `MYTOKEN_COOKIE_SECURE=auto` 会自动为管理员会话 Cookie 加上 `Secure` 属性
（若使用自定义 Nginx 反代，请确保配置 `proxy_set_header X-Forwarded-Proto $scheme;`
和 `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`）。

反代后直连对端是代理本身，请把代理来源地址加入 `MYTOKEN_TRUSTED_PROXIES`（例如
生产模板中本机 Caddy/Nginx 到容器的连接通常来自 Docker 网桥网关，可用
`docker network inspect` 查到精确网段后填写，如 `172.18.0.0/16`；若使用 host 网络
则填 `127.0.0.1/32`）。只有命中可信网段的请求才会解析 `X-Forwarded-For` 可信链取
真实客户端 IP，用于登录锁定（`username + clientIP`，5 次失败锁 5 分钟）与匿名
embed/share/badge 限流；`/api/auth/login` 另有按客户端 IP 的 30 次/分钟限速。
默认留空时忽略 `X-Forwarded-For`，此时所有经反代客户端会共享代理地址的限流/锁定
额度，因此公网部署务必配置该变量，且不要把 `0.0.0.0/0` 加入可信列表。
云主机上 `MYTOKEN_ALLOW_PRIVATE_UPSTREAM` 保持 `false`（生产模板已固定），以拒绝
Adapter、告警 Webhook 与 SMTP 访问内网，同时无论该变量真假，统一 SSRF 防护都会
恒定拦截云元数据与链路本地地址（`169.254.0.0/16`、`fe80::/10`、`100.100.100.200` 等）；
只有上游 New API 等实例确实位于同一内网时，才把 `docker-compose.prod.yml` 中的
`MYTOKEN_ALLOW_PRIVATE_UPSTREAM` 改为 `true` 并重建容器。

如果开启 `MYTOKEN_MCP_QUERY_TOKEN=true` 允许 `/mcp?token=...`，含 token 的查询串
可能被反向代理、APM 或边缘网关记录：Nginx 默认 `$request`/`$request_uri` 包含完整
query，请改用不含 query 的 `$uri` 或自定义 `map` 脱敏 `token` 参数（例如 `log_format`
只记录 `$request_method $uri $server_protocol`，不要写入 `$args`/`$request_uri`）；
Caddy 若启用 `log`，请关闭访问日志或过滤 `request.uri` 中的 query/token；Cloudflare、
WAF、APM 同理。更稳妥的做法是保持默认关闭并继续使用 `Authorization: Bearer`；
必须使用 URL 时仅限 HTTPS 反代、专用且仅含 `mcp` scope 的短有效期 Token，不要把带
token 的 URL 放到浏览器地址栏、聊天或工单里。MCP 客户端配置文件与系统剪贴板/
Universal Clipboard 也可能留存带 token 的 URL，用完请撤销该 Token。

### 升级与回滚

修改 `.env` 中的 `MYTOKEN_IMAGE` 版本号，然后执行：

```bash
docker compose -f docker-compose.prod.yml pull
docker compose -f docker-compose.prod.yml up -d
```

回滚同理：把版本号改回旧版本，再执行同样两条命令。SQLite 数据保存在
`./data`，镜像替换不影响数据；重启期间看板会短暂不可用。

### 备份

`./data` 下的 SQLite（`mytoken.db` 及 `-wal`/`-shm`）与 `master.key` **必须
一起备份**：凭证以 AES-256-GCM 密文存入数据库，丢失 `master.key`（或在 `.env`
中更换了 `MYTOKEN_MASTER_KEY`）会导致已存密钥永久不可读。建议定期把二者放入
同一个加密归档；在线备份可用 `sqlite3 mytoken.db ".backup backup.db"` 保证
一致性。恢复时把 `data/` 与 `master.key` 一并放回原位置再启动容器。

## 已实现（后端）

- 配置加载、主密钥环境变量/文件回退与 `0600` 自动生成；
- HKDF-SHA256 派生 + AES-256-GCM 凭证加解密，`sk-****xxxx` 脱敏，API Token
  SHA-256，全局日志脱敏；
- SQLite WAL + `busy_timeout=5000` + `foreign_keys=ON`，规范 §5.2 全部表与
  `schema_migrations`；
- 多账号与多租户：v4 迁移新增 `users`/`workspaces`/`workspace_members`/`workspace_settings`，
  旧单管理员库升级时自动把旧数据/偏好/Token/分享/告警归入默认 `admin` 账号与固定
  workspace「默认空间」；实例管理员账号管理（`/api/v1/admin/users*`）、workspace 成员
  与角色（`owner/admin/member/viewer`）、按 workspace 隔离的会话与 Bearer Token、公开
  share/embed/badge 按各自 workspace 解析；
- 初始化/登录（用户名+密码；单账号实例兼容仅密码）/切换 workspace/退出/修改密码
  （`POST /api/v1/auth/password`），bcrypt（登录/改密校验共享并发信号量）、按用户名+IP
  5 次失败锁 5 分钟、登录按 IP 30 次/分钟限速、HMAC Cookie
  （HttpOnly + SameSite=Lax，含 `sub/ws/sv/iat/exp/jti`，改密/禁用/重置后旧会话失效、
  当前会话自动续签；同一浏览器重复登录/切换 workspace 会撤销旧 jti），登出仅撤销当前
  会话（`revoked_sessions` 表持久化并清理过期项，撤销写不随请求取消而丢失，数据库失败
  返回 500 且不清 Cookie 以便重试；其他设备会话继续有效）；
- `ConfigurationBackupV1` 导入预检（added/updated/conflicts）、merge/overwrite、
  7 套主题与密度/阈值/排序/单账户偏好映射、完整与脱敏导出；
- 只读缓存 API：`/healthz`、`/api/v1/summary`、`/accounts`、`/accounts/:id`、
  SSE `/api/v1/events`；summary 账户含脱敏 metadata 与 `refreshIntervalSec`，
  KPI 含 `nextRefreshAt` 与按 `cache_hit_daily`/`sync_audit_logs` 估算的
  `cacheHitRate`（无数据时为 `null`）；
- 只读 AI 趋势分析（`GET /api/v1/insights`）：支持 OpenAI 兼容、Anthropic、
  Gemini 协议与 12 类供应商预设，可配置刷新间隔（5/10/30/60 分钟或手动）、
  断开连接仍完成并缓存、生成指标（耗时/tokens）、严格 JSON 校验与一次纠错重试；
  配置在网页「系统设置 → AI 分析」中保存（`GET/PUT /api/v1/settings/llm`、
  `POST /api/v1/settings/llm/test` 与 `POST /api/v1/settings/llm/models`，管理员
  会话），环境变量仅作兜底；保存后清空缓存并立即生效。「获取可用模型」按供应商
  协议拉取当前 Key/套餐的模型列表（OpenAI 兼容 / Anthropic / Gemini，Ollama
  回退 `/api/tags`），15 秒超时、60 秒内存缓存，不落库。只发送聚合数据，不写
  配置、不切换账号；
- 设置 API：`GET/PUT /api/v1/settings`（管理员会话），持久化 `ui.theme` /
  `ui.appearance` / `ui.density`，与备份导入导出共用同一组键（Web 只有
  `compact`/`full`；备份兼容的 `minimal` 在写入/读取/embed 参数中归一为
  `compact`）；AI 配置保存在
  `system_settings` 的 `llm.config` 与 `llm.api_key`（加密密钥）中；
- 12 家供应商 Adapter（routin、deepseek、glm、volcengine、newAPI、
  commandCode、xiaomi、opencode、stepfun、minimax、opendesign、grsai），含火山方舟 HMAC-SHA256 签名、15s 超时
  （CommandCode `/subscriptions` 30s）与 401/403、429、5xx 统一错误映射；
- 凭证 CRUD 与 `POST /credentials/:id/test`；连接测试走真实 Adapter，成功写入
  快照并广播 SSE，失败信息经脱敏返回；
- Web 凭证管理页（`#/credentials`）：新增、编辑、上移/下移排序、启用/停用、
  删除与连接测试，覆盖 12 家供应商及其专属 metadata 校验，桌面侧栏与手机
  「更多」菜单均可进入；
- Web 支持页（`#/support`）：主导航「系统设置」之后的「支持」入口（手机「更多」
  菜单末项），仿 macOS 设置支持页展示静态微信赞赏二维码与 GitHub 点星入口
  （新标签打开 `https://github.com/dick86114/MyToken`，`rel="noopener noreferrer"`）。
  二维码原图取自 macOS `RoutinUsage/Assets.xcassets/DonationQRCode.imageset/`
  并原样复制到 `docker/web/public/donation-qr-code.png`；纯静态展示，不接支付 SDK、
  不调用 API、不埋点，除同源二维码图片外不发起其它请求；
- 真实采集调度器：全局 `1..8` Worker（默认 4）、单凭证 singleflight、定时采集
  ±10% jitter、按凭证 `refreshIntervalSec` 覆盖、429 尊重 `Retry-After` 或
  2m→5m→15m→30m 指数退避并保留上次成功快照、401/403 立即 `autoPaused`；
- `POST /api/v1/refresh` 的 30 秒全局/单账户冷却、异步采集与 SSE
  `snapshot_updated`/`sync_status`；冷却或退避期间绝不穿透上游；
- 读路径（Web/API/SSE）严格只读 SQLite 与最新快照缓存；
- 静态资源服务与 SPA fallback。

## Adapter 与调度器扩展点

- `internal/model.Provider` 是唯一的 Adapter 扩展点：实现 `ID()` 与
  `Fetch(ctx, cred, secret)`，在 `internal/providers.RegisterDefaultsWithDependencies`
  注册即可；
- `internal/scheduler.Engine` 实现 `Start/Stop/TriggerRefresh/SnapshotUpdated`；
  `NoopScheduler` 仅保留给单元测试；
- Phase 3 功能：历史趋势与 rollup、MCP Server 与 API Token 管理 UI、
  Prometheus `/metrics`、九渠道告警引擎与告警管理页、匿名
  `/embed`/`/share`/`/badge`、`mytoken-transfer://v1` 局域网拉取均已实现；
  真实通知渠道与真实 Mac 迁移仍需在部署环境联调。

## 安全说明

- 凭证只以 AES-256-GCM 密文进入 SQLite；任何常规读接口只返回 `keySuffix` /
  `maskedSecret`。完整导出包含明文密钥，请按机密文件处理。
- 所有日志经全局 `LogScrubber`：`Authorization`、`Bearer`、`Cookie`、
  `X-Api-Key`、`SecretAccessKey`、URL query token，以及
  `sk-`/`tp-`/`rt-`/`oc-`/`mt_`/`plan-` 前缀均被遮蔽。
- `/mcp` 的 `?token=` 认证回退默认关闭（`MYTOKEN_MCP_QUERY_TOKEN=true` 才开启，
  仅 `/mcp` 的 `POST/GET/DELETE` 生效）；开启后 Bearer 仍优先且 header 无效不回退
  query，服务端提取后移除请求 URL 中的 `token` 参数（仅保护下游 handler 与应用侧
  日志，反向代理/APM traces/浏览器历史/剪贴板仍可能看到原始 URL）、为 `/mcp` 响应加
  `Referrer-Policy: no-referrer`、为 401 加 `WWW-Authenticate: Bearer`，错误响应与
  应用日志不含 token。URL 凭证仍可能被反代/浏览器历史记录，优先使用 Bearer 与专用
  `mcp` scope 短有效期 Token；反代访问日志请关闭或脱敏 query。
- 公开嵌入（`/embed`、`/api/v1/embed/summary`、`/badge/*.svg`）默认关闭（返回
  `404`），高熵分享链接 `/share/{token}` 独立工作；开启嵌入时默认服务端强制
  `hideBalance=true` 并仅通过 CSP `frame-ancestors` 约束嵌入来源。
- 登录失败锁定与 `HttpOnly; SameSite=Lax` + `MYTOKEN_COOKIE_SECURE=auto` Cookie
  降低爆破/CSRF 与明文窃听面；公网部署请在前方放置 Nginx/Caddy/Cloudflare
  Tunnel 并启用 HTTPS（转发 `X-Forwarded-Proto: https`）。登录失败表达到上限时只淘汰
  未锁定或锁定已过期的条目，全部生效锁定时拒绝新键，避免高基数键位挤掉真实账号锁定。
- 写请求同源守卫对浏览器扩展 Origin 默认拒绝（与跨站请求一致），仅放行
  `MYTOKEN_EXTENSION_ORIGINS` 中配置的完整扩展 Origin；无 `Origin`/`Sec-Fetch-Site`
  的 CLI、Bearer Token 与 MCP 请求不受影响。使用 MyToken 扩展 Docker 模式刷新
  （`POST /api/v1/refresh`）时需把扩展管理页显示的 `chrome-extension://<ID>` 加入白名单。
- `mytoken-transfer://v1` LAN 拉取仅面向可信 workspace 成员：默认只允许 RFC 1918
  IPv4，回环需显式 `MYTOKEN_LAN_ALLOW_LOOPBACK=true`，link-local/metadata（含
  `192.0.0.0/24`）、CGNAT 与公网地址恒定拒绝。该接口按设计允许成员连接任意 RFC1918
  地址/端口，仍存在受速率与超时归一化约束的内网端口探测面：每 workspace 10 次/60 秒、
  每 workspace 并发 1、进程级并发 4，超限 `429 rate_limited`；不要向不可信用户开放
  member 及以上角色。
- 统一 SSRF 防护（`netguard`）在 Adapter、告警 Webhook、SMTP、AI 趋势分析 LLM
  以及模型列表请求拨号前解析全部 A/AAAA IP 并直接连接校验后 IP，恒定阻断云元数据
  （含 `192.0.0.0/24`）与链路本地地址（无论 `MYTOKEN_ALLOW_PRIVATE_UPSTREAM` 真假，并额外拒绝
  `metadata.google.internal` / `metadata.goog` / `instance-data` 等 metadata 主机名
  与 IPv4 映射 IPv6 形式）；当 `MYTOKEN_ALLOW_PRIVATE_UPSTREAM=false` 时 Adapter /
  告警额外阻断 RFC1918 / ULA / CGNAT / 回环，并禁用 Webhook HTTP 重定向。LLM 路径恒
  定放行本机回环、`host.docker.internal` 与 RFC1918 私网（自建 Ollama 与局域网模型
  网关可用），同时恒定拒绝云元数据/链路本地，不受该变量影响。
- 仓库尚未声明开源许可证；Docker Hub 仓库由维护者创建并控制可见性（建议设为
  private），未经维护者许可请勿公开再分发镜像或源码。

## 常见问题

- **容器反复重启 / 健康检查失败**：`docker compose logs mytoken`；健康检查可用
  `docker exec mytoken /mytoken-server -healthcheck` 手动验证。
- **忘记管理员密码**：同时设置 `MYTOKEN_ADMIN_PASSWORD` 与
  `MYTOKEN_FORCE_RESET_PASSWORD=true` 后重启容器重置 `admin` 账号密码（之后记得把
  `MYTOKEN_FORCE_RESET_PASSWORD` 改回 `false`；默认保留数据库内已改密码）；其他账号
  由任意实例管理员在「账号」页或 `POST /api/v1/admin/users/{id}/reset-password` 重置。
- **导入备份后看不到数据**：新增、重新启用或通过备份/LAN 导入的已启用凭证会自动
  入队执行一次非阻塞后台采集（通常数秒内更新，不消耗手动刷新冷却）；也可手动
  调用 `POST /api/v1/refresh` 触发（受 30 秒冷却限制）。
- **主密钥丢失**：已加密凭证无法恢复，只能重新录入；请从备份恢复
  `master.key` 或环境变量。
