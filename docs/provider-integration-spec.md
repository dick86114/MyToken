---
title: MyToken 多端供应商接入设计规范
version: v1.0
date: 2026-12-16
source: 首席架构师计划文件 ~/.orca/plans/mytoken/provider-integration-spec.md（v1.0）
reviewed: 2026-12-16 对照 master 代码
---

# MyToken 多端供应商接入设计规范 v1.0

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
| shared 契约 | `provider-capabilities.json` + `transfer-schema-v1.json` + `wire-contract.md` | providerId 枚举、capabilities 五布尔、variants、metadata 白名单 |
| macOS | `Providers/` + `Views/` + `WidgetShared/` + `Assets.xcassets` + 测试 | Provider 实现、注册、编辑器、卡片、Widget、Logo |
| Android | `android/{domain,provider,feature-*,core}/` + drawable | ProviderId 枚举、adapter、编辑器、卡片、告警、分享卡 Logo |
| Go 后端 | `docker/backend/internal/providers/`（含 `metadata.go`）+ `docker/backend/internal/model/model.go` + `docker/backend/testdata/` | adapter、注册、allowlist、能力矩阵、夹具 |
| Web | `docker/web/src/api/` + `components/` + `pages/credentials/` | providers.ts、表单、卡片、mock |
| 扩展 | `extension/src/` + manifest host_permissions | types、metadata/capabilities、adapter、Logo |

**节奏**：Phase 1 = shared + macOS 先行打磨（契约是其余端共同依赖）；Phase 2 = 四端并行（目录互斥、各自 PR）。计数/穷尽断言（provider 数 N→N+1、`ProviderCatalogTest` Logo 穷尽、wantProviders 有序列表）必须同 PR 更新，否则 CI 红。

**施工路由**：计划文件落 `~/.orca/plans/mytoken/`，handoff 施工执行官（不带 --chat），大块拆分由其自决。

## 2. 凭证与数据模型规范

- **credentialKind**：单 Key 用 `apiKey`；AK/SK 对用 `accessKeyPair`；Bearer 页面 Key 用 `bearerAPIKey`。不轻易新增 kind（动 transfer 枚举=跨端大改）。
- **多把 Key = 多条凭证**（MiniMax 先例）：同一 ProviderID 下按 `usageKind` 区分，各自独立刷新/告警/传输。**不要**用 secondarySecret 塞两把 Key。
- **metadata 白名单**（新增键需同步 schema+各端 allowlist）：`usageKind`（新供应商 `api`|`plan`；transfer schema 枚举另保留 Routin 遗留的 `periodic`|`tokenPack`）、`workspaceId`（OpenDesign）、`balanceWarningThreshold`（余额预警；带 `usageKind` 的 MiniMax/StepFun/小米仅 `api` 模式保存，OpenDesign/DeepSeek/NewAPI 直接保存）、`baseURL/userID/region/planType/websiteURL`；另有 `accessKeyID`（火山引擎 AK，Go/扩展/本地备份 allowlist 收录；transfer schema v1 不含此 metadata 键，传输时放在 `secretEnvelope.entries[].accessKeyID`）。
- **缺省值**：usageKind 缺省按 plan 处理的先例（MiniMax/OpenDesign）；**跨端必须一致**（六端同缺省，曾因文档笔误差点分叉）。
  > ⚠ 待议（2026-12-16 代码校对）：代码中只有 MiniMax 的 `usageKind` 缺省按 `plan` 处理（macOS `MiniMaxUsageProvider.swift:17`、Android `CredentialEditorViewModel.kt:356-357`、Web `credentialForm.ts:244`、扩展 `minimax.ts:35`、Go `minimax.go:23` 一致）；StepFun 与小米缺省为 `api`（`StepFunUsageProvider.swift:83`、`xiaomi.go:65-66`）；OpenDesign 在 `wire-contract.md:80` 明确「无 `usageKind`」，provider 与编辑器均不读写它。原句括号里的「OpenDesign」与代码/契约不符，是否改为「MiniMax（StepFun/小米缺省 api；OpenDesign 不用 usageKind）」或别的表述，请架构师拍板。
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

**铁律**：
1. **不伪造**：纯百分比接口不得显示绝对额度/订阅到期（used=percent, limit=100；网格隐藏金额明细；分享卡禁「已用 8/100」）。绝对额度型（StepFun credit、OpenDesign USD）才显示数量。
2. **换算缺失即报错**：creditsPerUsd 等系数取不到直接 providerMessage，不猜汇率。
3. **防御性解析**：未知字段忽略、窗口缺失容忍（status=3/无窗口→省略该指标）、字符串数字/带 % 解析、毫秒/秒/ISO 时间戳三兼容、`FlexibleDecimal` 模式。
4. **业务错误信封先于 HTTP**：MiniMax `base_resp`（0/1016/1003）；Admin 式标准 HTTP+error.code。402 特殊语义=「额度/资金不足，非凭证失效」；404=引导检查 workspace/id。
5. **网络头**：逆向接口带浏览器式 UA/Accept（Cloudflare 1010 先例）；超时 15s。

## 4. 显示规范（#58/#59/#60 审计后的最终口径）

**按模式分两套逻辑，严禁混用**：

### 套餐/窗口模式（订阅卡形态）
- 完整卡：窗口进度(+状态+到期)；聚合型（OpenDesign）窗口为主+余额次级 tile
- 简洁卡：**聚焦环+窗口进度行**（Android `RingWithWindows` / macOS `verticalGauges`），**不显示余额**
- Web：inferKind percent 优先 → progress 卡（#58 修复后口径：显式 kind 早退 > percent 优先 > balance 兜底）
- 未开通（无窗口指标）→ 回退余额防空白卡

### 余额模式（DeepSeek 形态）
- 完整卡：主余额+构成行（macOS `BalanceCompositionPolicy` 统一口径 / Android 完整卡 `FullBalanceHero`（`CompactBalanceCompositionPolicy` 仅用于简洁卡）/ Web composition）
- 简洁卡：**单一主余额**，构成进附行（Android 曾三指标全铺，#60 已对齐）
- Web：显式 `kind=balance` → 余额块只显示钱数
  > ⚠ 待议（2026-12-16 代码校对）：`docker/web/src/components/AccountCard.tsx:203-227` 的 `kind === 'balance'` 分支在完整密度（`!compact`）下除金额外还会渲染 `balance.composition`（构成行，如「现金 ¥70.00 · 代金券 ¥16.50」）和「预计可用 N 天」；仅紧凑密度隐藏构成行。若要求严格「只显示钱数」需改 Web 代码，或明确此处仅指紧凑密度，请架构师确认。

### 扩展
按**指标形态**渲染（gauge 优先、余额条仅无 gauge 时），不依赖 snapshot.kind——这是免疫 #58 类误判的正确模式。

### Widget / 分享卡
- WidgetMetricRanker 优先级双端口径一致（窗口→主额度→加油包→余额→状态）
- 分享卡遵循「不伪造」：纯百分比套餐只显示百分比
- Web 进度卡等权瓦片（已知：加油包先到期会排前，双端均展示）

## 5. 测试与验证基线

- **每模式用例矩阵**（端 × 模式），至少覆盖：正常解析、窗口省略、兜底指标、超额>100%、未开通回退、错误码映射、前缀校验、传输 round-trip（usageKind/新 metadata 键不丢失）
- **mock 必须走真实推断路径**（#58 教训：手写 kind 的 mock 造成测试盲区）；夹具用共享 `docker/backend/testdata/provider-responses/<provider>.json`（扩展复用，#45 模式）
- 命令：macOS `scripts/test.sh`；Android `./gradlew test`；Go `go test ./...`；Web `pnpm test && pnpm build`；扩展 `pnpm test`
- **真实 Key 验证流程**（owner 配合）：Key 放 `/tmp/<file>` 不进聊天 → curl 只读探测（current/preflight/summary 式链路）→ 核对字段名/时间戳/币种/多账号归属 → 再入 App。多账号坑：套餐与 Key 必须同账号（OpenDesign 三换 Key 教训）。
- **帮助文案**：写清 Key 真实来源（OpenDesign 教训：网页 api-keys 页≠Control Key）与两类 Key 区别。

## 6. 发版与运维注意

- Android versionCode 单调（流水线已强制拦截降级，#48）；stable 重发/preview 同 code 覆盖合法
- 扩展 release workflow run-name 已双事件安全（#47）
- docker 部署需重构建镜像才见新供应商/新显示（曾误判为 bug）
- CI 抖动识别：Robolectric Maven 下载失败/runner 容量 → 重跑即过，与代码无关

## 7. 已知未修事项（备忘）

Web 真实快照余额构成行普遍缺失（normalizeBalance 仅识别 balance 对象）；Widget 对 MiniMax plan 仍显示「已用 8/100」伪额度（双端一致）；StepFun 加油包先到期排在主额度前。均记录于 item #143，需要时立项。
