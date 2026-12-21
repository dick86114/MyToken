# 选型指南（Selection Guide）数据包与推荐规则

MyToken Docker Web 的「选型指南」页（`#/guide`）提供两块**离线、可审计**的信息：

1. **平台档案**：当前已对接供应商的定位、计费方式、优点、缺点、适合场景与官网/价格链接；
2. **模型选型**：按任务 × 预算档给出 Top 3 确定性推荐，附带来源与日期；已配置 LLM 的 Docker 用户可选调用 `POST /api/v1/selection/advice` 生成个性化解读。

数据包只包含公开信息与编辑整理内容，**不包含任何用户数据、账户名、凭证、密钥或遥测数据**。

## 1. 文件位置

| 文件 | 说明 |
|---|---|
| `docker/web/src/data/selection-guide.json` | Canonical 数据包（schemaVersion 1），打包内置、离线可用 |
| `docker/web/src/selection/types.ts` | 数据包 TypeScript 类型定义 |
| `docker/web/src/selection/recommend.ts` | 确定性推荐纯函数（无网络、无副作用） |
| `docker/web/src/selection/advice.ts` | 构造 AI 建议请求的结构化摘要并限制体积 |
| `docker/web/src/data/selection-guide.test.ts` | 数据包结构、来源引用、数值有限性校验 |
| `docker/web/src/selection/recommend.test.ts` | 权重、缺失数据中性处理、任务过滤、确定性等单测 |
| `docker/web/src/pages/GuidePage.tsx` | Web 页面（平台档案 / 模型选型 / AI 个性化建议） |
| `docker/web/src/api/client.ts` → `getSelectionAdvice` | 对接后端 `POST /api/v1/selection/advice` |

注：`docker/.gitignore` 中的 `data/` 规则会匹配 `docker/web/src/data/`；在该目录新增文件时需 `git add -f`（已有 `SummaryProvider.tsx` 为强制入库文件）。

> 当前 canonical 位于 `docker/web/`；后续 macOS / Android / 扩展接入时，建议将 JSON + 类型迁移到 `shared/` 并保持条款不变，避免多端分叉。

## 2. Schema 说明（`schemaVersion: 1`）

```jsonc
{
  "schemaVersion": 1,
  "updatedAt": "2026-12-21",              // 数据包整体更新日期
  "sources": [
    { "id": "editorial", "name": "MyToken 编辑整理", "url": null, "accessedAt": "2026-12-21" }
  ],
  "platforms": [
    {
      "id": "deepseek",
      "providerIds": ["deepseek"],          // 映射到 shared/provider-capabilities.json 的 providerId；一个平台可对应多个
      "name": "DeepSeek",
      "category": "official",               // relay | official | plan
      "tagline": "…",                       // 一句话定位
      "billing": "…",                       // 计费方式
      "pros": ["…"], "cons": ["…"], "bestFor": ["…"],
      "taskFocus": ["chat", "coding"],       // 可选：编辑认为该平台常被用于的任务
      "website": "https://platform.deepseek.com",
      "pricingUrl": "https://api-docs.deepseek.com/quick_start/pricing", // 无统一价目时可为 null
      "sourceRefs": ["editorial"],
      "updatedAt": "2026-12-21"
    }
  ],
  "models": [
    {
      "id": "anthropic/claude-sonnet-5.5",  // 使用 OpenRouter 模型 id，稳定且可与快照核对
      "name": "Claude Sonnet 5.5",
      "vendor": "Anthropic",
      "modalities": ["text"],               // 模型输出/内容形态：text | image | video
      "tasks": ["coding", "chat", "writing", "reasoning"], // 引用 taskProfiles.id
      "contextK": 1000,                     // 上下文窗口（千 tokens，四舍五入）
      "price": {                            // 可缺省；缺省时推荐仍可入选但标注「价格未知」
        "inputPerM": 2.0, "outputPerM": 10.0, "currency": "USD",
        "sourceRef": "openrouter-models", "asOf": "2026-12-21"
      },
      "speed": {                            // 可缺省；没有公开依据时不填
        "tokensPerSecond": 153, "sourceRef": "artificial-analysis", "asOf": "2026-12-21"
      },
      "quality": {                          // 可缺省；没有公开依据时不填
        "score": 52.0, "scale": "Artificial Analysis Intelligence Index（0–100，经 OpenRouter Models API 快照）",
        "sourceRef": "openrouter-models", "asOf": "2026-12-21"
      },
      "notes": "…",
      "sourceRefs": ["openrouter-models", "artificial-analysis"]
    }
  ],
  "taskProfiles": [
    { "id": "coding", "label": "写代码", "description": "…" }
    // 可选：tierWeights 按任务覆盖某一档位的 { price, speed, quality } 权重
  ],
  "tiers": {
    "economy": { "label": "经济", "description": "…" },
    "balanced": { "label": "均衡", "description": "…" },
    "quality": { "label": "效果", "description": "…" }
  }
}
```

规则：

- `platforms[].providerIds` 必须覆盖 `shared/provider-contracts/provider-capabilities.json` 中的全部 `providerId`，并额外预置 `grsai`（#173 在途；该供应商合入后无需改数据，仅需保持 providerId 一致）。校验测试会断言两者并集全部被覆盖且没有未知 providerId。
- 所有 `sourceRefs` / `sourceRef` 必须指向 `sources` 中已声明的 `id`。每条 `price` / `speed` / `quality` 数值必须有限，并带 `sourceRef` 与合法日期 `asOf`。
- 缺失的 `speed` / `quality` **直接省略**，不得编造；UI 与推荐理由会显示「数据不足」。
- 图片/视频模型同样只引用同一套任务 id（`image` / `video`），过滤时同时看 `tasks` 与 `modalities`。
- `cross-provider availability`（平台 × 模型可用性矩阵）一期**不维护**；「只看我已对接的平台」只会置顶已对接平台档案并在推荐理由中提示以平台实际模型列表为准。

## 3. 来源清单（快照日期 2026-12-21）

| `id` | 名称 / 链接 | 用途 | `accessedAt` |
|---|---|---|---|
| `editorial` | MyToken 编辑整理（无外链） | 平台定位、计费、优缺点、适合场景 | 2026-12-21 |
| `openrouter-models` | [OpenRouter Models API](https://openrouter.ai/api/v1/models) | 模型输入/输出价格（USD/百万 tokens）、上下文、模态；经响应中的 `benchmarks.artificial_analysis.intelligence_index` 字段取 Artificial Analysis 智能指数作为质量分 | 2026-12-21 |
| `artificial-analysis` | [Artificial Analysis](https://artificialanalysis.ai/models) | 模型输出速度（`Output speed N tok/s`） | 2026-12-21 |
| `openrouter-rankings` | [OpenRouter Rankings](https://openrouter.ai/rankings) | 热门模型榜单，供人工更新数据包时参考（当前数据包未结构化引用） | 2026-12-21 |

当前数据包规模（2026-12-21）：

- **12 个平台**：deepseek、glm、volcengine、xiaomi、stepfun、minimax、opendesign、opencode、commandCode、routin、newAPI、grsai；按 `official`（官方直连）、`plan`（订阅套餐）、`relay`（中转/聚合）分类。
- **37 个模型**：32 个文本/代码/推理模型 + 5 个图像/视频代表模型（`google/gemini-3-pro-image`、`google/gemini-3.1-flash-image`、`google/gemini-2.5-flash-image`、`openai/gpt-5.4-image-2`、`google/gemini-omni-1.2-flash`）。
- 全部 37 个模型有公开价格快照；31 个有 Artificial Analysis 输出速度；20 个在 OpenRouter 快照中有 Artificial Analysis 智能指数作为质量分；其余字段缺失并按「数据不足」处理（未编造）。`qwen/qwen3.8-flash` 的 Artificial Analysis 模型页不存在，因此未填速度。

已知口径限制：

- OpenRouter 价格为路由聚合快照，具体路由供应商报价可能略有差异；图像生成模型的按张输出费（`image_output`）记录在 `notes` 中，不参与每百万 tokens 的价格分计算。
- Artificial Analysis 输出速度为模型页快照，推理档位不同数值会有差异；`quality.scale` 明确标注为 Artificial Analysis Intelligence Index。
- 平台官网与价格链接在 2026-12-21 人工探测；`newAPI` 为自建/第三方中转、没有统一价目，`routin` 与 `stepfun` 未探测到独立公开价格页，因此这三者的 `pricingUrl` 置为 `null`，页面只展示官网链接。
- 平台档案的 `pros` / `cons` / `billing` 以本仓库已有的供应商接入规范与实现事实为依据（如 `docs/provider-integration-spec.md`、各端 capability 描述），不使用夸大营销语。

## 4. 确定性推荐规则

实现：`docker/web/src/selection/recommend.ts`（纯函数、无网络、无副作用，相同输入始终相同输出）。

### 4.1 候选过滤

- 文本任务（`coding` / `chat` / `writing` / `reasoning`）：`models[].tasks` 包含所选任务。
- 媒体任务（`image` / `video`）：`models[].tasks` 包含该任务，或 `models[].modalities` 包含该任务。
- 缺 `price` 的模型仍可入选，但价格为 `null`、价格分记 0，并在理由与数据缺口里标注「价格未知」。

### 4.2 归一化评分（0–100）

- **价格分**：有效价 = `0.3 × inputPerM + 0.7 × outputPerM`（USD/百万 tokens）。以**当前任务候选集**中的最低有效价为基准：`100 / (1 + ln(有效价 / 最低价))`，越便宜越高；免费模型 100；缺价记 0（缺价模型不参与最低价计算，也不抬高他人的最低价）。因此同一模型在不同任务的候选集里价格分会不同。
- **速度分**：`min(100, tokensPerSecond / 200 × 100)`；缺速度记中性分 50。`200 tok/s = 100 分` 是编辑设定的归一化标尺（用于把 tok/s 映射到 0–100，不是公开数据）。
- **质量分**：直接使用 `quality.score`（0–100 截断）；缺质量记中性分 50。

### 4.3 档位权重与综合分

| 档位 | 价格 | 速度 | 质量 |
|---|---|---|---|
| `economy` 经济 | 0.60 | 0.25 | 0.15 |
| `balanced` 均衡 | 0.40 | 0.30 | 0.30 |
| `quality` 效果 | 0.15 | 0.20 | 0.65 |

- `taskProfiles[].tierWeights` 可按任务覆盖某档权重，并按三项之和归一化。
- 综合分 = 加权平均，四舍五入到 1 位小数；同分时按质量分、价格分、`model.id` 字典序稳定排序，取前 3。
- 每条推荐回报模型名、厂商、输入/输出价、速度、质量分、各维分值、中文可解释理由、数据缺口与来源 `sourceRefs`；来源与 `asOf` 原样透出到 UI。

### 4.4 平台排序

- `recommendPlatforms(guide, { connectedProviderIds, task })`：根据 `SummaryProvider` 中当前 accounts 的 `providerId`（大小写不敏感、去重）标记 `connected` 与匹配到的 `matchedProviderIds`，已对接平台排在前面、组内保持数据包顺序；`task` 用于标记 `recommendedForTask`（不改变排序）。

### 4.5 连接状态与「只看我已对接的平台」

- 页面从现有聚合数据 `SummaryProvider` 的 `accounts[].providerId` 推导已对接平台，命中平台 `providerIds` 即显示「你已对接」徽标。
- 开关开启时：推荐模型集合**不裁剪**（无平台×模型可用性矩阵），在推荐理由与提示条中追加口径说明，并在请求 AI 建议时仅发送已对接平台档案（若无已对接平台则回退发送全部）。

## 5. 更新步骤（手工，不进 CI、不联网测试）

1. 拉取最新 OpenRouter 快照到仓库外的临时目录：
   ```sh
   curl -sS https://openrouter.ai/api/v1/models -o /tmp/selection-data/openrouter-models.json
   ```
2. 对照 `docker/web/src/data/selection-guide.json` 中的 `models[].id`，逐一核对 `pricing.prompt` / `pricing.completion`（乘以 1,000,000 得 USD/百万 tokens）、`context_length`、`architecture.input_modalities`；`benchmarks.artificial_analysis.intelligence_index` 存在时更新 `quality.score`，为 `null` 时保持缺省（不要用其他模型的值补齐）。如新增/替换模型，确认 `tasks` 与 `modalities` 归类合理。
3. 访问 Artificial Analysis 对应模型页（如 `https://artificialanalysis.ai/models/<slug>`）核对页面 `Output speed N tok/s`；页面不存在或未给出速度时省略 `speed`。同时核对 [OpenRouter Rankings](https://openrouter.ai/rankings) 确认热门模型是否仍在清单内（当前仅作人工参考，不需写回字段）。
4. 核对 12 个平台的官网/价格链接、计费与优缺点是否仍与 `docs/provider-integration-spec.md` 和各端实现一致；新接入供应商（含 #173 grsai 正式合入）时更新平台 `providerIds` 并运行校验测试确认覆盖。
5. 统一更新日期：数据包 `updatedAt`、`sources[].accessedAt`、修改过的平台 `updatedAt`、每条 model 的 `price/speed/quality.asOf` 均改为实际访问日期（`YYYY-MM-DD`）。
6. 本地验证：
   ```sh
   cd docker/web && pnpm lint && pnpm test && pnpm build
   ```
   `selection-guide.test.ts` 会校验 providerId 覆盖、来源引用、数值有限性与日期合法性。
7. 未来可添加 `docker/web/scripts/refresh-openrouter.mjs` 生成价格草稿供人工合并（一期未实现，仍以手工核对为准）。

注意：应用运行时与测试均**不联网**；更新数据包只能通过人工核对 + 提交 JSON 完成。

## 6. 免责声明与 AI 口径

- 页面顶部固定文案：「价格为公开数据快照，以平台实际账单为准；不含实时在线数据。推荐结果由确定性规则基于公开快照计算，缺失的速度/质量数据不编造，仅按中性分参与计算。」
- 缺失维度：`dataGaps` 明确标注「价格未知 / 速度数据不足 / 质量数据不足」，不以 0 或估算值冒充真实数据。
- AI 个性化建议（`POST /api/v1/selection/advice`）：
  - 请求体仅包含当前 `task`、`tier`、Top 3 `modelIds`、平台摘要（名称、最多 3 条优点/缺点、计费说明，均截断）与模型事实文本；总大小受 32 KiB 上限约束（发送上限：task 500 字符、platformFacts 30 条、modelFacts 50 条；本页实际发送 12 条平台摘要与 3 条模型事实），不含账户名、密钥或用量数据。
  - 后端未配置 LLM 时返回 `200 { "enabled": false, "reason": "not_configured" }`，页面显示禁用态并引导至 `#/settings?section=llm`；成功返回 `{ enabled: true, provider, model, generatedAt, cached, sections: { summary, reasons[], caveats[] } }`（无 `cacheTtlMinutes` 字段）；「重新生成」按钮以 `?refresh=1` 绕过后端缓存；失败沿用 insights 的 502 `llm_*` 错误形态；请求校验失败为 `413 request_too_large` 与 `400 invalid_request / invalid_json`，页面展示对应可读文案与重试。
  - 结果固定展示「AI 生成，仅供参考」并回显本页数据来源与数据包更新日期；缓存命中显示「缓存」。
  - Web 端未做 `sessionStorage` 本地缓存：切换任务/档位会自动携带当前请求重发（后端按请求指纹缓存兜底），切回原选项会重新进入加载态。
- 平台档案与模型推荐不构成购买建议，不包含返佣或导流链接。

## 7. 后续端与平台×模型可用性矩阵（预留）

- **macOS / Android / 扩展**：建议在数据包稳定后迁移到 `shared/selection-guide/`，由各端复用 JSON 与推荐规则（规则为纯函数，不依赖 DOM/网络）；Web 端先行的页面区块与视觉可参考 `GuidePage.tsx`。首期明确**不做**这些端的 UI。
- **平台×模型可用性矩阵**：后续如需要真正按「已对接平台」过滤模型，可在 `selection-guide.json` 新增可选字段（例如 `platformModels: { [platformId]: { supportedModelIds: string[], notes?: string, updatedAt: string, sourceRefs: string[] } }` 或单独 `availability.json`），由人工依据各平台公开模型列表维护，并让 `recommendModels` 按 `platformIds` 过滤；在此之前保持「仅提示、不裁剪」的保守行为，避免错误隐藏可用模型。
- **众包/遥测受欢迎度**：一期明确不做；如需后续引入，需单独评估用户同意、匿名化与防刷。
- 后端接口实现见 `docker/backend/API.md`（`POST /api/v1/selection/advice`）；本仓库 Web 端不直接调用任何外部数据源。
