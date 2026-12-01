# MyToken Docker · Phase 1 Web 前端交付报告

- 分支：`dick86114/feat-docker-web-phase1`
- 实现提交：`0cf42064`（本报告为随后的文档提交；最终 HEAD 见 Dispatch 回执）
- 交付范围：`docker/web/**`，以及 `docs/docker/preview/` 下 3 张验收截图与本报告
- 未修改 `RoutinUsage/`、`android/`、`docker/backend/**`、Dockerfile 或 compose；未 push、未创建 PR

## 验证结果

| 命令 | 结果 |
| --- | --- |
| `pnpm lint` (`tsc --noEmit`) | 通过，0 error |
| `pnpm test` (`vitest run`) | 4 个文件、38 个测试全部通过 |
| `pnpm build` | 通过；输出 `../backend/dist`（index 1.37 kB、CSS 16.29 kB、JS 218.93 kB / gzip 68.72 kB） |

测试覆盖：`FocusRingGauge` 几何（12 段、135° 起始、270° 扫描、点亮公式、三层顺序、告警配色）、7 套主题 token 完整性/关键色值/配色混合、API 归一化（API.md 的 snake_case/KPI/settings/0 时间戳）、嵌套错误与 401 归一化。

## 截图与自动化审查

- `docs/docker/preview/dashboard-desktop-light.png`（1440×1000，fjord 浅色，2×）
- `docs/docker/preview/dashboard-desktop-dark.png`（1440×1000，fjord 深色，2×）
- `docs/docker/preview/dashboard-mobile-light.png`（390×844，fjord 浅色，2×）

Playwright 实测（mock 构建、页面标注「演示数据」）：

- 320 / 390 / 768 / 1024 / 1280 / 1440 宽度均无横向滚动，无 `< 12px` 计算字号。
- 1440 详情栏展开 2 列、收起 3 列；左侧栏 180px、详情栏 300px。
- 390 手机为 1 列卡片、KPI 2×2、底部 5 项导航；抽屉实测 358px = `min(420px, calc(100vw - 2rem))`。
- 每张卡片/详情栏中的 FocusRingGauge 均渲染 12 个 segment，无连续进度圆环；点亮段数与 `max(1, round(p/100*12))` 一致。
- 迁移页、设置页、登录页同样通过字号与横向滚动审查。

## 与后端契约的对齐

实现期间读取了后端 worker 的 `docker/backend/API.md`（只读，未修改其 worktree），并按该文档对齐；随后把 `/tmp` 中的后端副本与前端 `dist` 一起构建，在 8099/8100 端口做了真实联调：

- 登录、错误密码提示、首次 `needsSetup` 初始化密码、会话保持：通过。
- `GET /api/v1/summary` 真实 DTO：3/6 个 stale 账户、KPI `total/enabled/warning/critical/stale`、`settings{theme,appearance,density}`、`refreshedAt`：通过；导入后主题强制切换为备份内的 sand/light/full：通过。
- SSE `/api/v1/events`：浏览器显示「实时已连接」；`ready`/`snapshot_updated`/`sync_status` 已监听，断线后指数退避重连并在恢复时补拉 summary。
- `POST /api/v1/refresh`：真实返回 `accepted:true` 后按钮进入 30s 冷却：通过。
- `ConfigurationBackupV1`：真实 dryRun → 预览新增/更新/冲突 → merge 导入 → 再导出 full/masked：通过；masked 的 `secret` 为空，full 含密钥且下载前有确认弹窗。
- 嵌套错误体 `{"error":{"code","message"}}` 与 `Retry-After`：解析并通过（含错误密码 401）。
- PWA：manifest 200，service worker 注册成功，缓存仅包含 `/`、`/manifest.webmanifest`、`/icon.svg`，`/api` 与 SSE 不入缓存。
- 未测试：Safari/WebKit、实际 PWA 安装、强制断网 SSE 恢复、真实供应商数据（后端 Phase 1 未注册 adapter）。

### 契约假设与 Phase 1 缺口

- 后端 summary 不含 `nextRefreshAt`，所以真实后端下底栏显示「下次同步 —」；mock 数据有倒计时。未伪造倒计时。
- 后端 summary 不含 `cacheHitRate`，KPI「缓存拦截」与侧栏「缓存命中」在真实后端下显示「—」。
- 后端 summary 账户不含 `metadata` 与 `refreshIntervalSec`，详情栏隐藏缺失行、卡片仅在字段存在时显示刷新周期；`keySuffix` 渲染为 `****9f2a`。
- Phase 1 无 settings 写接口：设置页每次仍尝试 `PUT /api/v1/settings`（`TODO(backend)`），404/405/501 时回退 localStorage 并提示「已保存到本地」。启动时 summary.settings 仅在浏览器无本地偏好时应用一次；备份导入后强制应用导入的主题/外观/密度。
- 导入确认请求为 `POST /api/v1/backup/import?mode=merge|overwrite`，body 为原始 `ConfigurationBackupV1` JSON（与 API.md 一致）。
- 设计稿与 `AppTheme.swift` 的 default 深色 accent 不同（HTML `#3B82F6` vs Swift `#0A84FF`），按最高优先级的设计稿取值；其余 token 逐项取自设计稿。FocusRingGauge 的 bezel 填充使用设计稿的 `tileSolid`（即不透明 metric surface），未点亮刻度按 spec 用 accent 42% 叠在主题 card 色上。
- 容器查询阈值保持 spec 的 860px：1440 展开 2 列/收起 3 列；受该常量约束，1024 收起时中心宽度不足 860px，仍为 2 列。

## Phase 1 前端验收项

1. **脚手架**：package.json、Vite（`outDir=../backend/dist`、`emptyOutDir`）、Tailwind、tsconfig、vitest 配置齐全；lint/build 通过。✅
2. **主题层**：7 套主题 × 浅/深完整 token（含 gauge 用的 tileSolid），CSS 变量注入，system/light/dark 跟随系统；单测覆盖。✅
3. **布局**：桌面 180/300 三段式与容器查询、详情栏可收起；手机底部 5 项导航、卡片抽屉；320–1440 无横向滚动。✅
4. **组件**：270° 12 段 FocusRingGauge、三种形态/两档密度卡片、InspectorPanel（桌面常驻 + 手机抽屉）、顶部筛选/密度/刷新/主题外观、SSE 状态与倒计时底栏。✅
5. **页面**：登录/初始化（真实后端实测）、总览（summary/SSE/断线重连/刷新冷却）、迁移备份（dryRun/合并/覆盖/双模式导出）、设置（主题/外观/密度 + 本地回退）。✅
6. **API 客户端**：按 API.md 实现并容错 camel/snake/Envelope；401 全局登出；开发 mock 明确标注「演示数据」，不伪造连接。✅
7. **PWA**：manifest + 仅静态外壳的 service worker/注册逻辑；实测注册与缓存范围。✅
8. **极简审查**：页面无整行解释性副标题、无装饰性状态胶囊、无供应商前缀重复、无 `< 12px` 文字；数值等宽 tabular-nums。✅
9. **测试**：gauge 几何 + 主题 token + 归一化 + 错误处理，共 38 项通过；lint/build 通过。✅
10. **截图**：3 张已提交；无横向滚动、无小字、无连续圆环，每环 12 段。✅
11. **本报告**：提交、文件、命令结果、截图、契约差异与验收项。✅

## 限制

真实供应商快照未出现在联调中（后端 Phase 1 无 adapter），因此三种卡片形态与 valueGrid 的实际数据仅由 mock 与单测覆盖；后续接入 adapter 后建议用真实 fixture 再回归一次。
