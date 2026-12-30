---
title: MyToken 多端供应商接入设计规范
version: v1.1
date: 2026-12-16
source: 首席架构师计划文件 ~/.orca/plans/mytoken/provider-integration-spec.md（v1.1）
reviewed: 2026-12-16 对照 master 代码
---

# MyToken 多端供应商接入设计规范 v1.1

日期：2026-12-16 · 依据：StepFun(#34-39) / MiniMax(#40-48) / OpenDesign(#51-59) / 显示一致性审计(#58-60) 三轮实战沉淀
定位：接入新供应商时的**决策参考与验收基线**。与代码冲突时以代码为准并回改本文。

## 0. 一页决策树：新供应商先答五个问题

1. **凭证形态**：一把 Key 还是多把？（MiniMax=订阅 Key+Admin Key 两条独立凭证；OpenDesign=单 Control Key 聚合）
2. **数据形态**：纯余额 / 纯百分比窗口 / 绝对额度窗口 / 混合？（决定卡片形态与 capabilities）
3. **有无模式变体**：同一供应商多种计费？（有→`usageKind`，参照 MiniMax/StepFun；无→不写 usageKind，参照 OpenDesign）
4. **额度换算**：额度是 token 数、credit 还是 USD？换算系数取不到时**报错不猜**（OpenDesign creditsPerUsd 先例）
5. **接口官方性**：官方文档 API 还是社区逆向？（逆向→防御性解析+夹具锁定+真实 Key 早验三件套）

## 1. 联动面与节奏（六处，缺一不可）

| 面 | 位置 | 关键改动 |
|---|---|---|
| shared 契约 | `provider-capabilities.json` + `transfer-schema-v1.json` + `wire-contract.md` + `currency-contracts/currency-format-v1.json` + `backup-schema/configuration-backup-v1.json` | providerId 枚举、capabilities 五布尔、variants、metadata 白名单；货币与紧凑格式 canon；ConfigurationBackupV1 schema 与 `fixtures/backup/` 样例；真实响应夹具只认 `docker/backend/testdata/provider-responses/` |
| macOS | `Providers/` + `Views/` + `WidgetShared/` + `Assets.xcassets` + 测试 | Provider 实现、注册、编辑器、卡片、Widget、Logo |
| Android | `android/{domain,provider,feature-*,core}/` + drawable | ProviderId 枚举、adapter、编辑器、卡片、告警、分享卡 Logo |
| Go 后端 | `docker/backend/internal/providers/`（含 `metadata.go`）+ `docker/backend/internal/model/model.go` + `docker/backend/testdata/` | adapter、注册、allowlist、能力矩阵、夹具 |
| Web | `docker/web/src/api/` + `components/` + `pages/credentials/` | providers.ts、表单、卡片、mock |
| 扩展 | `extension/src/` + manifest `host_permissions` / `optional_host_permissions` | types、metadata/capabilities、adapter、Logo；`defaultBaseURL` origin 必须被 `host_permissions` 或 `optional_host_permissions` 覆盖（`finalize-dist.mjs` 与 `extension/tests/domain/permissions.test.ts` 校验），未进 `host_permissions` 的源（如 StepFun `https://api.stepfun.com/*`）在设置页保存/测连时按需申请 `chrome.permissions.request` |

**节奏**：Phase 1 = shared + macOS 先行打磨（契约是其余端共同依赖）；Phase 2 = 四端并行（目录互斥、各自 PR）。计数/穷尽断言（provider 数 N→N+1、`ProviderCatalogTest` Logo 穷尽、wantProviders 有序列表）必须同 PR 更新，否则 CI 红。

**施工路由**：计划文件落 `~/.orca/plans/mytoken/`，handoff 施工执行官（不带 --chat），大块拆分由其自决。

## 2. 凭证与数据模型规范

- **credentialKind**：单 Key 用 `apiKey`；AK/SK 对用 `accessKeyPair`；Bearer 页面 Key 用 `bearerAPIKey`。不轻易新增 kind（动 transfer 枚举=跨端大改）。
- **多把 Key = 多条凭证**（MiniMax 先例）：同一 ProviderID 下按 `usageKind` 区分，各自独立刷新/告警/传输。**不要**用 secondarySecret 塞两把 Key。
- **metadata 白名单**（新增键需同步 schema+各端 allowlist）：`usageKind`（新供应商 `api`|`plan`；transfer schema 枚举另保留 Routin 遗留的 `periodic`|`tokenPack`）、`workspaceId`（OpenDesign）、`balanceWarningThreshold`（余额预警；带 `usageKind` 的 MiniMax/StepFun/小米仅 `api` 模式保存，OpenDesign/DeepSeek/NewAPI 直接保存）、`baseURL/userID/region/planType/websiteURL`（`planType` 仅火山方舟使用，取值 `agent`|`coding`）；另有 `accessKeyID`（火山引擎 AK，Go/扩展/本地备份 allowlist 收录；transfer schema v1 不含此 metadata 键，传输时放在 `secretEnvelope.entries[].accessKeyID`）。
- **缺省值（按供应商定义，六端必须一致）**：MiniMax 缺省 `plan`；StepFun/小米 缺省 `api`；Volcengine `planType` 缺省 `agent`（保留 `coding` 选项）；OpenDesign 无 usageKind（不读写）。无既有先例可抄的新供应商：显式要求用户选择，不留隐式缺省。
- **前缀校验**：官方公布前缀才做（小米 tp-/sk-、OpenDesign vela_ctrl_），未公布不硬校验。

## 3. 指标契约（NormalizedUsageMetric）

**metricID 惯例**（新供应商照用，UI/Widget/分享卡按此选择）：

| 形态 | metricID | 说明 |
|---|---|---|
| 5h/周百分比窗口 | `five-hour` / `weekly` | GLM/MiniMax/OpenDesign 惯例 |
| 月度/周期额度 | `plan-total` | StepFun 惯例；附加额度桶 `bonus-<type>` |
| 非标准时长窗口 | `period-<秒>` | 兜底不丢数据，标签「N 天/N 小时/N 秒用量」 |
| 主余额 | `balance`；明细 `cashBalance/voucherBalance/toppedUpBalance/grantedBalance/overdraftLimit/owedAmount` | 构成行按 ID 识别 |
| 状态 | `availability` / `plan-status` | boolean |

**命名族注意（历史事实）**：仓库存在两套窗口 metricID——**旧 camelCase 族**（`fiveHour`：routin / volcengine / opencode）与**新 kebab-case 族**（`five-hour`：glm / commandcode / minimax / opendesign）。**新供应商一律用 kebab 族**；旧族保留不改（改动=六端全量重命名，无收益）。另小米余额 id 叫 `account-balance`（非 `balance`），历史特例。

**铁律**：
1. **不伪造**：纯百分比接口不得显示绝对额度/订阅到期（used=percent, limit=100；网格隐藏金额明细；分享卡禁「已用 8/100」）。绝对额度型（StepFun credit、OpenDesign USD）才显示数量。
2. **换算缺失即报错**：creditsPerUsd 等系数取不到直接 providerMessage，不猜汇率。
3. **防御性解析**：未知字段忽略、窗口缺失容忍（status=3/无窗口→省略该指标）、字符串数字/带 % 解析、毫秒/秒/ISO 时间戳三兼容、`FlexibleDecimal` 模式。
4. **业务错误信封先于 HTTP**：MiniMax `base_resp`（0/1016/1003）；Admin 式标准 HTTP+error.code。402 特殊语义=「额度/资金不足，非凭证失效」；404=引导检查 workspace/id。
5. **网络头**：逆向接口带浏览器式 UA/Accept（Cloudflare 1010 先例）；超时 15s。

## 4. 显示规范（#58/#59/#60 审计后的最终口径）

**密度三档（仅 macOS 弹窗）**：极简 / 简洁 / 完整（弹窗分段控件自左至右、极简最左；持久化值仍为 minimal / compact / full）。极简档归属同一套两模式显示逻辑，仅密度不同：整卡单行（≈32pt；左侧 logo + 别名，右侧用量区整体右对齐、距卡片右边框 12pt；别名按可用宽度自然占用，不再用定宽名称列；不渲染状态点、分享按钮与独立刷新按钮），点击 logo 即刷新（24pt 透明点击/悬停热区、悬停手型光标 + tooltip、无障碍语义「刷新 <别名>」；热区外扩以负 padding 抵消，18pt 头像视觉与卡片布局不变；刷新中 logo 外圈环形进度不撑开卡片且禁用重复点击；失败态保留失败徽章，点击 logo 弹出刷新失败详情并复用其中「重试」按钮；原「点击 logo 打开官网/控制台」入口取消）；进度区总宽按当前弹窗可见（筛选后）凭证列表的**最长别名自适应**（`MinimalAliasLayout`，同一渲染帧所有卡共用同一布局，无过渡动画）：别名列宽 `M = clamp(ceil(maxAliasWidth + 1), 48, MAX_ALIAS(K))`，`maxAliasWidth` 取可见列表全部凭证别名（含余额卡）的 12pt semibold 自然宽最大值（按别名缓存测量，仅随别名 / 列表变化重算），`MAX_ALIAS(K) = 355 − progressMin(K)`，K = 可见列表内进度列数最大值（混合列表含 3 列卡即 K=3），`progressMin(3/2/1) = 272/240/200 → MAX_ALIAS(3/2/1) = 83/115/155`；进度区总宽 `remaining = 355 − M`，所有进度卡别名列封顶到 M，进度区左缘统一 `x = 12 + 18 + 5 + M + 10 = 45 + M`（右缘恒 400、距卡片右边框 12pt），n 列进度条各均分 `(remaining − 10×(n−1)) / n`（n=1 整条、n=2 各半、n=3 各 1/3，列距仍 10pt；列宽下限 MIN_COL=84 由 MAX_ALIAS 保证）；短别名列表进度区左移变宽（如全短别名 M=48 → 组 307pt、x=93），触上限时回到现状口径（M=83 → 272/131/84、x=128）；**纯余额 / 纯数值 / 空列表（无进度卡）回退现状常数**（M=83、remaining=272、x=128）；别名超长（> M 槽）沿用既有 0.78 缩字 + 尾截断，并始终以 `.help(完整别名)` 给出完整提示（VoiceOver 仍由卡片合并 label 朗读完整别名）；每列顶行采用 P2「图标前置·左簇」：左簇为 12pt 线性周期图标（次要色，与百分比间距 2.5pt）+ 9.5pt semibold 百分比读数，右侧为 9.5pt medium 去「剩」重置时间（`4h07m` / `5d03h` / `2d` / `3h` / `38m`，0 天省略、单值去前导零、复合保留两位小单位，`已结束` 原样）；图标映射为 5h `clock`、周 / 7d 自绘「7」日历页（不依赖 macOS 26+ 的 `7.calendar`）、月 `calendar`、加油 `flame`（火焰）、自定义周期（如 30 天）回退短字（`30天`）；图标对辅助功能隐藏，每列合并为一个可访问元素（如「5 小时，已用 22%，4 小时 7 分钟后重置」）并提供周期全称 `.help`/tooltip；进度条仍为 12 段 8pt（百分比只是读数，不替代进度条）；紧凑数值列（如 NewAPI 4 列 Token 统计）保持 54pt；余额型（DeepSeek / Grsai 等）总金额（14pt bold 绿）在卡片内容区**水平居中**、构成（10pt 次要色）贴内容区**右下角并整体右对齐**（trailing + bottom，保持 32pt 单行），Grsai 积分单位口径不变；余额态由自定义 `MinimalBalanceHeaderLayout` 让身份区、总额与构成三者协商宽度：总额按自然宽度精确居中，宽度上限 194pt（内容宽 388 − 2 ×（logo 18 + 头部间距 5 + 别名最小宽 64 + 间距 10）），大额余额时总额优先按既有 `minimumScaleFactor` 缩字 / 截断并保持居中、不贴右、不越界；身份区宽 = min(总额左缘 − 10pt 间距, 18 + 5 + M)（别名槽 = min(M, 余额可让出左槽)，≥ 64pt 最小保留宽由 `balanceAliasMinimumWidth` 保证；无进度卡回退现状时不封顶），长别名按既有 0.78 缩字 / 尾截断，不与总额重叠，总额位置（居中 206pt）与构成右下角不因 M 改变；构成可用宽 = 总额右缘 + 10pt 间距 → 内容区右缘（贴右下角、整体右对齐），自然宽超出时先按既有 `minimumScaleFactor` 缩字、再尾截断，与总额在水平方向恒有 ≥ 10pt 净距、绝不重叠，构成小字始终带 `.help` 完整构成；总额与构成各自合并为一个可访问元素（朗读顺序「余额 …」→「充值 … / 赠金 …」）；聚合型（OpenDesign 等）极简档不显示任何余额——去掉窗口列后的行尾余额与无障碍摘要中的余额，只显示周期指标列（未开通无窗口指标时仍回退余额行防空白）。完整/简洁档的三档布局、刷新入口与钱包余额展示均不受影响。

**按模式分两套逻辑，严禁混用**：

### 套餐/窗口模式（订阅卡形态）
- 完整卡：窗口进度(+状态+到期)；聚合型（OpenDesign）窗口为主+余额次级 tile
- 简洁卡：**聚焦环+窗口进度行**（Android `RingWithWindows` / macOS `verticalGauges`），**不显示余额**
- Web：inferKind percent 优先 → progress 卡（#58 修复后口径：显式 kind 早退 > percent 优先 > balance 兜底）
- 未开通（无窗口指标）→ 回退余额防空白卡

### 余额模式（DeepSeek 形态）
- 完整卡：主余额+构成行（macOS `BalanceCompositionPolicy` 统一口径 / Android 完整卡 `FullBalanceHero`（`CompactBalanceCompositionPolicy` 仅用于简洁卡）/ Web composition）
- 简洁卡：**单一主余额**，构成进附行（Android 曾三指标全铺，#60 已对齐）
- Web：显式 `kind=balance` → 余额块为钱数主视觉；**完整密度**含构成行（composition）与「预计可用 N 天」，**紧凑密度**仅钱数

### 扩展
按**指标形态**渲染（gauge 优先、余额条仅无 gauge 时），不依赖 snapshot.kind——这是免疫 #58 类误判的正确模式。

### 货币与紧凑数值（跨端 canonical）
以 `shared/currency-contracts/currency-format-v1.json` 为唯一事实来源（`node shared/currency-contracts/validate.mjs` 校验六端表格标记块与 canon 双向一致，各端测试读取 canon 跑表格向量）：
- **已知货币**：去空白后为符号/别名（`¥ ￥ $ US$ € £ 元 人民币 单位` 等）、`单位`，或大小写不敏感的 ISO-4217 三字母代码（GBP/JPY/HKD/AUD/CAD/CHF/SGD 等）→ 走货币格式（两位小数/单位）；无符号已知代码（如 `单位`）保留 `CODE amount` 前缀，不得退回紧凑格式。
- **未知单位**（如 `积分`）→ 紧凑格式 `k/M/B/T`（10^3/10^6/10^9/10^12，四舍五入；小于单位最多两位小数，达到单位一位小数并去尾零）；`999.95B → 1T`、`1000B → 1T`；舍入为 0 的负数显示 `"0"`；科学计数法禁用。
- **空串/null**：沿用各端 legacy（macOS 视为 `元`/`¥`，Web/扩展/Android/Go 显示无符号金额或占位符，不判为未知单位）。
- **单位去重**：上下文/标签已包含单位（trim + 忽略大小写，ASCII 字母数字按词边界，中文单位如 `分`（非 `积分`）按非字母邻接）时不再追加。
- **保留既有差异**：Web 已知符号货币沿用 `Intl zh-CN` 千分位与两位小数；扩展/Android/macOS/Go 已知货币无千分位；Web 无符号已知代码按 min0/max2 去尾零。各端 `WidgetPresentationBuilder` / 扩展 `domain/health.ts` / Android `WidgetMetricRanker` 的排名与显示差异（如 StepFun `plan-status`）需与 `shared/widget-contracts/widget-cases.json` 同步。

### Widget / 分享卡
- WidgetMetricRanker 优先级双端口径一致（窗口→主额度→加油包→余额→状态），`shared/widget-contracts/widget-cases.json` 必须覆盖 `provider-capabilities.json` 的每个 providerId
- 分享卡遵循「不伪造」：纯百分比套餐只显示百分比
- Web 进度卡等权瓦片（已知：加油包先到期会排前，双端均展示）

## 5. 测试与验证基线

- **每模式用例矩阵**（端 × 模式），至少覆盖：正常解析、窗口省略、兜底指标、超额>100%、未开通回退、错误码映射、前缀校验、传输 round-trip（usageKind/新 metadata 键不丢失）
- **mock 必须走真实推断路径**（#58 教训：手写 kind 的 mock 造成测试盲区）；12 家 canonical 响应夹具用 `docker/backend/testdata/provider-responses/<provider>.json`（扩展/Docker/macOS/Android 共用；`shared/fixtures/usage/` 仅保留指向 README）；备份与迁移样例分别在 `shared/fixtures/backup/` 与 `shared/transfer-schema/sample-transfer-package.json`
- 命令：macOS `scripts/test.sh`；Android `./gradlew test`；Go `go test ./...`；Web `pnpm test && pnpm build`；扩展 `pnpm test`；共享契约脚本 `node shared/transfer-schema/validate.mjs`、`node shared/backup-schema/validate.mjs`、`node shared/currency-contracts/validate.mjs`
- **真实 Key 验证流程**（owner 配合）：Key 放 `/tmp/<file>` 不进聊天 → curl 只读探测（current/preflight/summary 式链路）→ 核对字段名/时间戳/币种/多账号归属 → 再入 App。多账号坑：套餐与 Key 必须同账号（OpenDesign 三换 Key 教训）。
- **帮助文案**：写清 Key 真实来源（OpenDesign 教训：网页 api-keys 页≠Control Key）与两类 Key 区别。

## 6. 发版与运维注意

- Android versionCode 单调（流水线已强制拦截降级，#48）；stable 重发/preview 同 code 覆盖合法
- 扩展 release workflow run-name 已双事件安全（#47）
- docker 部署需重构建镜像才见新供应商/新显示（曾误判为 bug）
- CI 抖动识别：Robolectric Maven 下载失败/runner 容量 → 重跑即过，与代码无关

## 7. 全供应商展示方案总矩阵（v1.1 增补，2026-12-16 核对 master）

> 简洁卡清单 = macOS `UsageCardDensityPolicy.compactSpec` 与 Android `UsageCardCompactSpec`（两端一致，来源已逐家核对）；「余额回退」= 无窗口指标时简洁卡回退显示余额防空白。

| 供应商 | 模式/凭证 | 指标 id 族 | 简洁卡清单（两端一致） | Web 卡形态 | 接入模板 |
|---|---|---|---|---|---|
| Routin | plan Key；periodic/tokenPack | fiveHour/weekly/token（camel） | tokenPack→[token]；plan→[fiveHour, weekly] | periodic+percent→progress | 双模式元老 |
| DeepSeek | apiKey 纯余额 | balance（CNY）+构成 | [balance]（+构成回退） | 显式 balance | **纯余额模板** |
| GLM | apiKey 百分比窗口 | five-hour/weekly/zcode-mcp | [five-hour, weekly] | progress | **纯百分比窗口模板** |
| Volcengine | AK/SK；planType 默认 agent（保留 coding） | fiveHour/weekly/monthly（camel） | [fiveHour, weekly, monthly] | progress | 三窗口扩展 |
| New API | baseURL+userID+令牌 | today-token/1d/7d/30d-token（value） | 四 token 数值格 | valueGrid | **数值格模板** |
| CommandCode | Bearer | five-hour/weekly/credit-progress | [five-hour, weekly, credit-progress] | progress | 混合窗口+进度 |
| 小米 MiMo | usageKind：api/plan（tp-/sk- 前缀校验） | plan-total/plan-status；account-balance/cash-balance/gift-balance | plan→[plan-total]；api→[account-balance] | 按 kind | **usageKind 双模式模板** |
| OpenCode | Console Key | fiveHour/weekly/monthly（camel） | [fiveHour, weekly, monthly] | progress | 订阅三窗口 |
| 阶跃星辰 | usageKind：api/plan | balance/toppedUp/granted；plan-total/bonus-*（token 绝对值） | plan→[plan-total, bonus-bonus]；api→[balance] | 按 kind | **绝对额度+加油包桶模板** |
| MiniMax | usageKind：plan（订阅 Key）/api（Admin Key），**两把 Key 两条凭证** | five-hour/weekly（纯百分比）；balance/cash/voucher/overdraft/owed（CNY/USD，币种取接口，缺省 CNY） | plan→[five-hour, weekly]；api→[balance]+构成 | 按 kind | **双 Key 双凭证+纯百分比模板** |
| OpenDesign | 单 Control Key（vela_ctrl_）聚合+可选 workspaceId | five-hour/weekly（USD 绝对）+balance | [five-hour, weekly]（未开通回退余额） | progress（余额次级 tile） | **单凭证聚合+新 metadata 键模板** |
| Grsai | apiKey 纯余额（积分） | balance/key-remaining（value，限额 Key） | [balance] | 显式 balance | **纯余额模板** |

**选模板速查**：纯余额→DeepSeek；纯百分比窗口→GLM；数值格→New API；同 Key 双计费→小米/阶跃；双 Key→MiniMax；单 Key 聚合窗口+余额→OpenDesign；带加油包/多桶→阶跃。

## 8. 已知未修事项（备忘）

Web 真实快照余额构成行普遍缺失（normalizeBalance 仅识别 balance 对象）；Widget 对 MiniMax plan 仍显示「已用 8/100」伪额度（双端一致）；StepFun 加油包先到期排在主额度前。均记录于 item #143，需要时立项。
