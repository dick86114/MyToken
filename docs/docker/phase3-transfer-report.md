# MyToken Docker Phase 3 · `mytoken-transfer://v1` 局域网拉取交付报告

- 日期：2026-12-01
- 分支：`dick86114/docker-phase3-transfer`（基于 `dick86114/docker-phase2-e2e` 顶端
  `c13decac`）
- 提交：
  - `35cf838` `feat(docker): 实现 mytoken-transfer://v1 局域网拉取与两段式确认`
  - `f88f245` `feat(docker): 迁移页新增从 Mac 局域网拉取`
  - `51647ff` `fix(docker): 确认阶段禁止修改迁移链接`
  - 本报告的 docs 提交（截图与文档）
- 改动范围：`docker/backend/`、`docker/web/`、`docs/docker/preview/`。未修改
  `RoutinUsage/`、`android/`；未 push、未创建 PR。
- 契约依据：`shared/transfer-schema/wire-contract.md`、
  `shared/transfer-schema/transfer-schema-v1.json`，并以
  `RoutinUsage/Transfer/` 与 `android/feature-transfer/` 的实际实现为准。

## 1. 交付内容

### 1.1 后端 `internal/transfer`（新增 7 个文件）

| 文件 | 职责 |
| --- | --- |
| `lan_uri.go` | 解析 `mytoken-transfer://v1` URI：6 个 query key 精确匹配、大写 UUID、IPv4/hostname、端口、43 字符无填充 base64url 公钥、带毫秒 ISO-8601、6 位码 |
| `lan_address.go` | SSRF 地址策略：仅回环 / RFC 1918 IPv4；拒绝 link-local（含 `169.254.169.254`）、CGNAT、组播、公网与 ULA；先解析再直连校验过的 IP，避免 DNS rebinding |
| `lan_wire.go` | 行分隔 JSON 消息与 `TransferPackageV1` 严格校验，64 KiB 行上限 |
| `lan_crypto.go` | X25519 + HKDF-SHA256 + AES-256-GCM；Data 字段使用带填充标准 Base64，URI / secret 使用无填充 base64url |
| `lan_import.go` | 按 credentialKind 解码 secret、合并预览、按 UUID upsert 入库、跳过/冲突统计 |
| `lan_receiver.go` | `LANReceiver.Pull` / `Confirm` 两段式状态与内存 pending 会话 |
| `lan_errors.go` | 稳定错误码 |

`internal/api` 新增 `POST /api/v1/transfer/pull`（管理员会话）与错误码映射；
`API.md` 补齐协议、两段式请求/响应与错误表。

### 1.2 两段式 API

第一次调用（只连接、只读、不写库）：

```json
{"uri":"mytoken-transfer://v1?..."}
```

返回 `{sessionId, confirmCode, expiresAt, summary}`。`confirmCode` 来自 URI 的
`code`（6 位连接码），页面展示后与 Mac 屏幕核对；`summary` 给出
`total/importable/added/updated/conflicts/skipped/skippedWithoutSecret` 与逐条
`action`（`add|update|conflict|skip`）。

第二次调用：

```json
{"uri":"mytoken-transfer://v1?…","confirmCode":"482193"}
```

校验确认码后导入内存中的包，返回
`{imported, added, updated, conflicts, skipped, skippedWithoutSecret}`。

macOS 的会话是一次性的：服务端在握手后立即发送整包并关闭，因此第一次调用必须
完成完整握手；确认阶段不再重连。解密后的包只保存在进程内存中
`min(URI expiry, 5 分钟)`，单次使用，进程重启即丢失；不落盘明文。

### 1.3 协议字段（严格按 wire contract）

| 步骤 | 方向 | 消息 | 字段 |
| --- | --- | --- | --- |
| 1 `hello` | Docker → Mac | `TransferConnectionRequest` | `sessionID`, `connectionCode`, `macEphemeralPublicKey` |
| 2 `helloAck` | Mac → Docker | Ack | `ok`, `protocolVersion` |
| 3 `transferRequest` | Docker → Mac | `TransferHandshake` | `sessionID`, `androidEphemeralPublicKey` |
| 4 `transferPayload` | Mac → Docker | `TransferEncryptedMessage` | `protocolVersion`, `sessionID`, `nonce`, `ciphertext`, `authenticationTag` |

- 步骤 1/3/4 的 Data 字段为**带填充标准 Base64**；URI 的 `publicKey` 与
  `secretEnvelope.entries[].*` 为**无填充 base64url**。
- Docker 在协议中承担 Android 的客户端角色，因此第 3 步沿用共享字段名
  `androidEphemeralPublicKey`（放入 Docker 的临时公钥）。
- 密钥：X25519；HKDF-SHA256，salt = 大写 UUID 字符串，info =
  `mytoken-transfer/v1/hkdf-sha256`，输出 32 字节；AES-256-GCM，AAD =
  `mytoken-transfer/v1|{SESSION}`。
- `secretEnvelope` 顶层的 `nonce/ciphertext/tag/ephemeralPublicKey` 是惰性
  占位值（`"AA"`），只做词法校验，不做二次解密；保密性由外层 AEAD 提供，
  与 Swift 实现一致。
- 导入映射：`bearerAPIKey → bearerToken`、`apiKey → apiKey`、
  `accessKeyPair → secretAccessKey`（作为加密 secret）+ `accessKeyID`（写入
  metadata，供 Docker 的 volcengine adapter 使用）。
- 无 secret entry 的凭证计为 `skippedWithoutSecret`，不会写入空密钥；供应商
  元数据不满足 Docker 规则时计为 `invalid_metadata` 跳过。

### 1.4 错误码

| code | HTTP | 触发 |
| --- | --- | --- |
| `invalid_json` | 400 | 请求体不是 JSON |
| `invalid_uri` | 400 | scheme/authority/6 个参数/UUID/端口/公钥/过期时间/确认码词法不合法 |
| `public_address_rejected` | 400 | 主机解析到公网 / metadata / link-local / CGNAT 等非内网地址 |
| `code_mismatch` | 409 | 第二次提交的确认码与 URI 不一致 |
| `expired` | 410 | URI 或 pending 会话超过 `expiry`（默认 5 分钟） |
| `unreachable` | 502 | 连接失败、超时、Mac 提前断开 |
| `handshake_rejected` | 502 | ack 非 `{"ok":true,"protocolVersion":1}` 或消息畸形 |
| `decrypt_failed` | 422 | X25519 / AEAD 校验失败（含篡改密文） |
| `invalid_payload` | 422 | 解密后的包不符合 `TransferPackageV1` schema |
| `internal_error` | 500 | 存储等内部错误 |

### 1.5 前端「迁移」页

- 左栏新增「从 Mac 局域网拉取」卡片：粘贴/输入 URI；本地词法预检给出克制提示
  （格式、参数、会话/主机/端口/公钥/过期、确认码），无效时禁用「连接」。
- 连接后展示 **6 位确认码**（24px 等宽、0.3em 字距）与待导入摘要
  （总数/新增/更新/冲突/跳过 + 逐条凭证与动作），确认后导入并展示
  `已导入 N 个凭证` 与计数。
- 错误在卡片内以单行 12px 文本展示；无解释性副标题、无装饰胶囊。
- 保留原有 `ConfigurationBackupV1` 导入、完整/脱敏导出、覆盖确认与已托管凭证
  列表。

## 2. 测试与验证

### 2.1 后端

```bash
cd docker/backend
gofmt -l .                                   # 无输出
CGO_ENABLED=0 go vet ./...                   # 通过
CGO_ENABLED=0 go build -trimpath ./...       # 通过
CGO_ENABLED=0 go test ./...                  # 326 passed / 12 packages
CGO_ENABLED=1 go test -race ./...            # 326 passed / 12 packages
                                             # （transfer 74、api 69 单包复跑）
```

测试覆盖：

- 本地 Go stub 模拟 macOS `TransferServer`，按 wire contract 完成 4 步握手、
  ack、X25519/HKDF/AES-GCM 封包；验证：
  - 预览不写库、确认码错误返回 `code_mismatch` 且保留 pending、正确确认后
    `added/updated/conflicts/skipped` 与入库 secret 正确；
  - 过期 URI、公网 / `169.254.169.254` 拒绝、不可达端口、篡改密文
    `decrypt_failed`、pending 5 分钟过期；
  - volcengine `accessKeyPair` 的 AK 入 metadata、SK 入加密 secret；
  - no-secret / plan- 名称 / Docker 不接受的 metadata 计入跳过。
- 固定向量：
  - Apple CryptoKit（与 Android `CryptoSessionInteropTest` 共用）的 X25519
    公私钥、session key、nonce/tag/ciphertext 固定值：Go 端派生同一密钥并
    成功解密（`testdata/cryptokit-transfer-vector.json`）；
  - RFC 5869 HKDF-SHA256 Test Case 1；
  - AES-256-GCM 全零经典向量；
  - seal/open 往返、错误 AAD/会话、篡改密文失败。
- 兼容性：额外接受 Docker spec §8.2 简写的 HKDF info
  `mytoken-transfer-v1`（AEAD 认证不变）；主路径仍为 wire contract 的
  `mytoken-transfer/v1/hkdf-sha256`。

### 2.2 前端

```bash
cd docker/web
pnpm lint     # tsc --noEmit，通过
pnpm test     # 110 passed / 11 files
pnpm build    # tsc + vite build，通过
```

新增 33 个测试：URI 解析提示（格式/版本/参数/重复参数/大小写 UUID/主机/端口/
公钥/过期/过期时间/确认码）、状态机（连接→确认→导入、取消、连接失败、确认失败、
忙碌时忽略重复动作）、错误码文案、动作/跳过原因文案；normalize 增加 3 个
transfer 响应测试。

> 本机 pnpm 12 在 `pnpm install` 阶段会因 esbuild 构建脚本报
> `ERR_PNPM_IGNORED_BUILDS`；依赖已就绪后 `pnpm lint` / `test` / `build`
> 均通过（`pnpm lint` 的真实退出码为 0，日志中的 ESLint JSON 提示来自本地输出
> 处理器）。Dockerfile 使用 npm 构建前端，不受该环境差异影响。

### 2.3 页面审查

Playwright（Chrome headless，2× DPR，`VITE_MOCK=1`）实测：

- 1440 / 390 宽度 `scrollWidth == innerWidth`，无横向溢出；
- 全页最小计算字号 **12px**，无 `<12px`；
- 标题下无解释性副标题（`h2 + p` / `h3 + p` 数量为 0）；
- 确认码、摘要与按钮在浅/深色下均可见。

## 3. 截图

`docs/docker/preview/`：

| 文件 | 尺寸 | 内容 |
| --- | --- | --- |
| `phase3-migration-desktop-light.png` | 2880×2800（1440×1400 @2x） | fjord 浅色；确认码 `482193`、4 条凭证摘要（新增/更新/跳过） |
| `phase3-migration-desktop-dark.png` | 2880×2800（1440×1400 @2x） | 同一页面 fjord 深色 |
| `phase3-migration-mobile-light.png` | 780×2000（390×1000 @2x） | 单列布局、底部 5 项导航 |
| `phase3-migration-input-light.png` | 2880×2000（1440×1000 @2x） | 粘贴 URI 后的输入态与「连接」按钮（补充） |

截图使用 mock 数据构建，凭证名称与密钥后缀均为伪造；确认码固定为 `482193`。
真实后端 API 已按相同响应结构接线，截图不包含真实局域网会话。

## 4. Phase 3 迁移验收项

| 验收项 | 结果 | 证据 |
| --- | --- | --- |
| `transfer` 包实现 `mytoken-transfer://v1` 4 步 TCP + X25519 + HKDF-SHA256 + AES-256-GCM 客户端 | **通过** | Go stub 端到端测试、CryptoKit 固定向量 |
| URI 解析、仅内网/回环地址、metadata IP 拒绝、5 分钟过期 | **通过** | 表驱动 URI 测试、地址策略测试、API 错误码测试 |
| 两段式确认：第一次返回确认码与摘要且不写库；第二次按确认码导入 | **通过** | `TestLANPullPreviewThenConfirmImports`、API 测试 |
| 按 `id` upsert、secret 用现有 AES-256-GCM 加密入库、不落盘明文 | **通过** | 入库断言、pending 内存态与过期测试 |
| 确认码错误 / 过期 / 公网地址 / 不可达 / 篡改密文错误码 | **通过** | 后端与 API 测试 |
| 迁移页 URI 输入、确认码与摘要、确认导入、错误展示；保留备份导入导出 | **通过** | 前端 110 测试、截图 |
| 桌面 1440 浅/深 + 手机 390 截图 | **通过** | §3 |
| **真实 Mac 端到端拉取** | **未执行** | 本环境没有可用的 macOS 迁移会话（二维码/局域网 Mac），无法完成实机握手；协议由 Swift 源码、共享 CryptoKit 向量与本地 stub 固定 |

Phase 3 其他交付（alerts、embed/share、多架构镜像构建）不在本 worker 范围，
未改动、未验证。

## 5. 风险与已知差异

1. **真实 Mac 未连**：未在真机 macOS 上执行一次实际拉取。若实机失败，优先核对
   局域网可达性（Docker 容器到 Mac 的 LAN IP）、二维码是否过期，以及
   wire-contract 的 HKDF/AAD 字符串。
2. **HKDF info 文案冲突**：任务/`mytoken-docker-spec.md` §8.2 写作
   `mytoken-transfer-v1`，而 Swift、Android 与 `wire-contract.md` 均为
   `mytoken-transfer/v1/hkdf-sha256`。实现以 Swift/共享契约为准，并对简写
   info 做一次 AEAD 认证后的兼容重试；AAD 仅支持共享契约形式。
3. **任务文案与 wire contract 命名差异**：任务中的 `token` 对应 URI 的 `code`；
   `hello/helloAck/transferRequest/transferPayload` 对应
   `TransferConnectionRequest/Ack/Handshake/EncryptedMessage`；Docker 使用
   `androidEphemeralPublicKey` 字段承载自己的临时公钥。
4. **secretEnvelope 为惰性占位**：顶层四字段只做 base64url 词法校验，真正的
   机密性来自外层 AEAD；未按“二次解密 secretEnvelope”实现，因为当前 Swift
   实现不这样做。若未来 Mac 改为真实二次加密，需要同步升级。
5. **volcengine 元数据差异**：迁移包 metadata 白名单不含 `accessKeyID`，
   Docker 侧从 envelope entry 取出并写入 metadata；schema 允许的
   `planType=personal` 被 Docker provider 规则（`agent|coding`）拒绝，会计为
   `invalid_metadata` 跳过，而不是整包失败。
6. **preferences 未应用**：包内 `preferences` 已做完整校验，但本阶段只导入
   credentials；主题、阈值、排序等仍通过 `ConfigurationBackupV1` 导入。PRD
   的“全量迁移”如包含这些偏好，需要后续补充映射。
7. **64 KiB 行上限**：按 wire contract/Android 客户端实现；凭据极多、密钥极长
   的包可能超过限制而报 `unreachable`。真实 Mac 常见用量远低于上限。
8. **导入后未立即刷新**：导入只写库，不主动触发 scheduler；新凭证会等下一次
   调度周期。备份导入同样如此，未在本阶段改变。
9. **pending 仅在内存**：服务重启或超过 5 分钟后需要重新在 Mac 上生成二维码；
   pending 上限 8 条，单次消费。
10. **Docker 网络**：容器必须能路由到 Mac 的 RFC 1918 地址；仅 `localhost`
    指向容器自身。截图与测试未覆盖桥接/NAT 失败场景。
11. **截图数据**：均为 mock 数据（`VITE_MOCK=1`），不代表真实后端响应；真实
    API 响应由后端测试覆盖。
12. **`dist/index.html` 与 hashed assets**：仓库只跟踪
    `docker/backend/dist/index.html`，`dist/assets/*` 被 `.gitignore` 忽略（与
    既有约定一致）；本次更新了 index.html 的 bundle 引用。全新 checkout 需要先
    构建前端再 `go build`，Dockerfile 已按此顺序执行。
13. **HTTP 成功路径覆盖**：完整的两段式成功导入在 `LANReceiver` 层用 Go stub
    端到端测试；API 层测试覆盖鉴权、两段式分发与全部错误码，没有在 HTTP 层
    重复一次完整成功导入（避免在 API 测试包复制一套 Mac stub）。

## 6. 复现

```bash
# 后端
cd docker/backend
CGO_ENABLED=0 go test ./...
CGO_ENABLED=1 go test -race ./internal/transfer ./internal/api

# 前端
cd docker/web
pnpm install --frozen-lockfile
pnpm lint && pnpm test && pnpm build

# 页面截图（mock）
VITE_MOCK=1 pnpm dev --host 127.0.0.1 --port 5199
# 浏览器打开 http://127.0.0.1:5199/?theme=fjord&mode=light#/migration
```

真实 Mac 联调：macOS「设置 → 迁移到其他设备」生成二维码后复制其
`mytoken-transfer://v1?...` 内容，粘贴到 Docker「迁移」页，确认 Docker 主机
可访问二维码中的 `host:port`，比对 6 位确认码后点击「确认导入」。
