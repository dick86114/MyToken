# MyToken Android 客户端

MyToken Android 是 macOS 菜单栏用量监控工具的移动端伴侣应用：从 Mac 扫码迁移
凭证后，在手机上查看各供应商的用量、余额、剩余额度与重置时间，并接收用量提醒。

面向使用者的图文说明见 [`使用手册.md`](使用手册.md)。

## 系统要求

- **Android 10（API 29）或更高版本**。
- 迁移扫码和通知提醒需要真机；模拟器可运行但相机与通知体验受限。

## 构建

前置条件：JDK 17、Android SDK（`ANDROID_HOME` 指向 commandlinetools），
本机可在 `android/local.properties` 写入 `sdk.dir`（该文件不入库）。

```bash
cd android
./gradlew test                          # 全模块 JVM 单元测试（Robolectric 覆盖 Compose UI）
./gradlew :app:assembleDebug            # 构建 Debug APK
./gradlew :app:assembleDebugAndroidTest # 编译 instrumented 测试 APK
./gradlew :app:connectedDebugAndroidTest # 需要已连接的真机/模拟器
```

## 模块结构

| 模块 | 职责 |
| --- | --- |
| `:app` | MainActivity、首页主轴与左右工具抽屉（左凭证/右设置）、子路由（详情/编辑器/迁移）、多主题、按桌面实际尺寸自动排版的凭证与总览桌面小组件、手写依赖图 `AppGraph`、凭证变更后的组件同步与用量提醒分发 |
| `:domain` | 纯 Kotlin 模型与用例：`Credential`、`CredentialSecret`、`CredentialRepository`、`RefreshCredentialsUseCase`（含快照缓存读写与启动恢复） |
| `:data` | Room（凭证元数据 + usage snapshot 缓存）、Keystore 加密 secret 存储、DataStore 偏好/提醒状态 |
| `:core` | 传输加密原语（X25519+HKDF+AES-GCM）、AndroidKeystoreSecretStore、提醒评估器、通知渠道、旧版后台刷新任务清理（`LegacyRefreshCleanup`） |
| `:provider` | 各供应商用量适配器（Routin/DeepSeek/GLM/火山方舟/NewAPI）与 `ProviderRegistry` |
| `:feature-home` | 首页用量仪表盘、详情页与用量分享卡片 |
| `:feature-credentials` | 凭证列表（启停/拖动排序）、凭证编辑器、独立于 Mac 的排序 DataStore |
| `:feature-settings` | 刷新/主题/通知/数据迁移/关于设置 |
| `:feature-transfer` | 扫码（CameraX + ML Kit）、局域网握手、解密、导入预览与事务导入 |

跨端迁移协议常量见 `shared/transfer-schema/wire-contract.md` 与
`shared/transfer-schema/transfer-schema-v1.json`。

## 主题与报告装饰

设置 → 外观 → 主题设置是设置抽屉/右侧面板内的下级页，带返回入口和系统返回
处理，返回后回到设置主列表：外观（浅色/深色/跟随系统）、主题配色、报告装饰、
应用图标。所有选择即时生效并持久化到本地 DataStore。

主题配色提供 6 套方案：经典琥珀（默认）、曜石钛灰、峡湾雾蓝、松烟青瓷、
燕麦暖砂、暮雾丁香。列表一行三列，只保留色卡圆圈与主题名称。主题跟随
浅色/深色外观；只影响凭证报告票头、滚动 wash 渐变、收合条/胶囊与强调色，
卡片底色和绿/红/琥珀告警语义色保持中性不变。

报告装饰提供 5 种票头方案：精密票券蚀刻（guilloche，默认）、现行纯色
（none）、极光柔雾光晕（aurora）、建筑几何切面（facet）、脉动等高波纹
（contour）。列表一行两列，只保留缩略图与名称。装饰全部用 Compose Canvas
绘制，只取当前主题的装饰 token，低透明度、裁剪在票头内且始终位于文字下层；
票头顶边不再绘制 rim 高光，避免出现细白线。

新安装或尚未保存过外观偏好时，默认组合固定为**经典琥珀 + 精密票券蚀刻**：
`MyTokenThemeFamily.default` 与 `MyTokenDecoration.default` 即这两个值，
DataStore 空偏好也回退到同一组，分别由 `MyTokenThemePaletteTest`、
`MyTokenDecorationTest` 与 `DataStoreDisplaySettingsStoreTest` 覆盖：
[默认值截图](screenshots/theme-defaults.png)。

宽屏首页上滑收合后，报告胶囊与右侧网格/列表开关同高（32dp）、同圆角
（16dp）并垂直居中，开关停靠在顶部琥珀条内保持可用：
[收合条对齐](screenshots/home-collapsed-bar.png)。手机竖屏沿用同一对齐规则，
按竖屏 34dp 按钮尺寸计算：收合条胶囊与右侧设置/切换按钮同为 34dp 高、10dp
圆角：[竖屏收合条对齐](screenshots/home-portrait-collapsed.png)。

「全部供应商」筛选在手机竖屏保持紧凑尺寸（34dp 触控行、label 字号）：
去掉胶囊底色与描边，只保留文字 + 下拉箭头，文字左沿与报告正文/卡片内容
落在同一条内容线（屏左 32dp）；
可读性由报告下方那层不透明的 canvas / wash 渐变遮罩承担。大屏保持 42dp 行与
section 字号。

- 主题设置页：[浅色](screenshots/theme-settings-light.png) ·
  [深色](screenshots/theme-settings-dark.png)
- 主题设置页 · 报告装饰区：[浅色](screenshots/theme-settings-decorations-light.png) ·
  [深色](screenshots/theme-settings-decorations-dark.png)
- 5 种装饰 × 浅/深色报告效果：[装饰矩阵](screenshots/decoration-matrix.png)
- 宽屏（左轨 + 报告 + 收合条）：[主题矩阵](screenshots/theme-matrix.png)
- 手机竖屏（报告 + 收合胶囊）：[手机主题矩阵](screenshots/theme-matrix-phone.png)

## 应用图标

主题设置 → 应用图标提供三套桌面图标，分组内附一行说明：切换后桌面图标可能
短暂消失或延迟刷新，属系统行为。

- **原版**（默认）：黄黑系列之前的深蓝底双色标志，资源名以
  `ic_launcher_original` 开头。
- **琥珀**：黄底黑色标志，沿用原有 `ic_launcher` 资源（持久化值仍为
  `yellow`）。
- **瓷白**：白底、黄色 M 与黑色 T / 圆环标志，资源名以
  `ic_launcher_white` 开头（持久化值仍为 `white`）。

三套都包含完整的自适应图标资源（background / foreground / monochrome /
round，含 Android 13 单色层），分别放在相同的密度目录下，用不同资源名互不
覆盖。桌面入口由三个 activity-alias 提供（`LauncherOriginal`、
`LauncherYellow` 与 `LauncherWhite`），`MainActivity` 不再直接挂 LAUNCHER
filter。选择写入 DataStore 的 `appIcon` 键，并通过 `PackageManager` 启用选中
alias、禁用其余两个；应用启动时 `LauncherIconController.sync()` 以持久化设置
为准自愈。alias 的类名按 manifest 名（namespace）展开，`ComponentName` 的
package 使用运行时 applicationId，因此 release 与 `.debug` 两条构建都能切换。

旧设置值 `original` / `yellow` 的含义保持不变，新增的 `white` 只在用户主动
选择后写入；默认仍是原版。`drawable-nodpi/playstore_icon_512.png` 同步替换为
瓷白套系。

- 应用图标分组：[原版选中](screenshots/app-icon-theme-original.png) ·
  [琥珀选中](screenshots/app-icon-theme-yellow.png) ·
  [瓷白选中](screenshots/app-icon-theme-white.png)
- 桌面效果：[原版](screenshots/app-icon-original-launcher.png) ·
  [琥珀](screenshots/app-icon-yellow-launcher.png) ·
  [瓷白](screenshots/app-icon-white-launcher.png)

> 系统「应用信息」页读取的是 `<application>` 级图标（固定为原版），只有桌面/
> 启动器图标随设置切换。

验收用的精简 debug 包（arm64-only + debug R8 收缩，≤50 MB）：

```bash
cd android
./gradlew :app:assembleDebug -PslimDebug=true -PtargetAbi=arm64-v8a
# 输出 android/app/build/outputs/apk/debug/app-debug.apk，包名 ai.routin.mytoken.debug
```

## 桌面小组件

桌面提供「MyToken 凭证」与「MyToken 总览」两个经典 RemoteViews 组件（方案 B，已移除 Glance），
保留原组件 Provider 类名、receiver、旧组件 id 与 `credential_<id>` 旧配置键，桌面已添加的组件升级后不丢失。

- **渲染层**：`WidgetRenderer` 纯函数式生成 `RemoteViews`（布局 XML 禁用 `?attr`，颜色用显式 ARGB，
  位图经 `WidgetBitmapFactory` LRU 缓存并降采样；仅用 API 16+ 的 RemoteViews 能力，兼容 minSdk 29）。
  单凭证 = 方向 C「信号卡」：**粗刻度进度条**（第三轮试用反馈：默认 `WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT =
  CredentialBarStyle.SegmentedAdaptive`，主排 8dp / 次排 6dp，亮格=已用、下一格按比例可部分亮（阈值 0.08 格）、告警色规则沿用 `WidgetBitmapFactory.dots`），
  已去掉顶部票头细线；刻度按条宽自适应、保证每格 ≥ 4.8dp 粗刻度（宽排 12/10 格不变，窄排先收格距到 1dp 再减格）：
  | 档位 / 条 | 条宽 | 格数 | 格距 | 每格宽 |
  |---|---|---|---|---|
  | 主排 Grid 4×4 / Grid 4×2 / Strip（4×1 h≥110） | 272dp | 12 | 2dp | 20.83dp |
  | 次排 Grid 4×4 / Grid 4×2 / Strip（4×1 h≥110，132dp） | 132dp | 12 | 1.5dp | 9.63dp |
  | 主排 Card 2×2（148dp） | 120dp | 12 | 2dp | 8.17dp |
  | 次排 Card 2×2（56dp） | 56dp | **9** | 1dp | 5.33dp |
  | 主排 Card 最小宽 110dp | 82dp | 12 | 2dp | 5.00dp |
  | 次排 Card 最小宽 110dp（37dp） | 37dp | **6** | 1dp | 5.33dp |
  | Micro 1×1（50dp） | 50dp | **8** | 1dp | 5.38dp |
  仅在极端合成窄条（4 格仍 < 4.8dp）才退回连续条；`CredentialBarStyle.Segmented` 保留为 PR #163 旧候选（窄格 < 5.4dp/格
  自动退回连续条，如 Card 次排 56dp、最小宽次排 37dp），`Continuous` 仍可经 `WidgetRenderRequest.credentialBarStyle` 显式切换；
  刻度无障碍文案按实际格数朗读「已用 X%，N 格中亮 M 格」（如次排「9 格中亮 4 格」），亮格/部分亮按百分比连续填充；
  非 Micro 档统一同一套模板 `widget_credential_signal.xml`——缩小尺寸只让进度条变短，logo（24dp）/别名
  （14.5sp）/右上刷新（44dp 热区、14dp 图标）/字号（主百分比 22sp，仅 2×2 Card 轻降 2sp）跨档一致；
  Micro 1×1 为物理极限紧凑档（logo 16dp / 别名 9.5sp / 刷新仍保留，粗条 6dp × 50dp）；4×1 Strip 在
  80dp 设计画布只画主排，真机最小高度 110dp 起显示主排 + 次排；余额/积分卡不画空格（总额居中 + 构成右下角）。
  周期位置固定按规范顺序 `5h → 周 → 月 → 加油 → 自定义`（按周期 kind 稳定排序，第 1 个做主排、
  第 2/3 个依次占次排左/右；风险/告警只换颜色，不再挪位）。
  总览 = 方向 F「粗刻度轨道 Rail List」：全部所选凭证都展示（无容量截断、无 `+N`；`AllEnabled` 为全部启用凭证，
  手动多选 ≤ 8），每条凭证 = 一条横向轨道（无卡片边界；条目间 1dp `hairline` 分隔线，最后一条不画）。
  行 A：logo（16dp 随缩放）· 别名（弹性单行省略）· 其他周期小格（图标 + %）· 右侧主 %（16sp 基准，主周期按规范顺序
  `5h → 周 → 月 → 加油 → 自定义` 首个，告警只重着色不挪位）；行 B：通栏 **12 段粗刻度条**（约 5dp 高、1dp 格距，
  每格 ≥ 4.8dp，否则依次降到 10/9/8/6/4 格；亮格=已用、可部分亮次格；`WidgetBitmapFactory.dots` 缓存）。
  余额项右侧贴右显示金额（约 14sp，不可用空格不画条）；New API 等数值项在右侧并排 4 组「标签+数值」列；
  异常状态（认证失败/无数据/无指标/停用/未配置）右侧为图标 + 状态文案；停用/过期整条 α 0.55，刷新圆环/红点复用。
  尺寸链：**Stack** 单列轨道（最多放大到 ×1.12，8 项 300×300 用 ×0.76）/ **Stack2** 双列紧凑轨道（去掉小格、保留主 %，
  内边距 1dp、条高 4dp）/ **Tall** 4 列 × 2 行小格（logo 12dp + 别名 / 主读数 + 4dp 通栏粗刻度）/
  **Dense** 兜底（110dp 高 3 列 × 3 行小格；Card 148 / Strip 80 / Micro 70 防御性兜底）。300×148 及以下、8 项落到
  Tall/Dense（保留主读数 + 粗刻度，不出现 `+N`）。布局求解 `WidgetSizePolicy.overviewPlan`（`OverviewPlanBuilder`）
  按实际内容字号字宽估算选取档位并统一写入 `setMinimumHeight` 保证等高等宽；条目行距（轨道 3dp / 小格 4dp）与列距
  （8dp / 6dp / 窄 3dp）统一，`setAlpha` 处理停用/过期，`overviewPlan` 在渲染时按真实展示字符串求解，最小宽固定 300dp。
  **排序**：配置页新增「排序」区，可选「自动（风险优先）」（默认，旧配置行为不变）或「手动顺序」（上下箭头调整，按钮
  触控区 44dp，无新增依赖）；`WidgetConfig.overviewSortMode`（Auto/Manual）与 `overviewOrder`（UUID 列表）持久化到
  SharedPreferences，旧配置缺省 Auto/空列表，未知值回退默认；`pruneMissingCredentials` 过滤已删除凭证 id；纯函数
  `OverviewOrdering`（Auto = 风险分 + sortOrder；Manual = 先按 overviewOrder 列出，未列出的新/启用凭证按自动规则追加；
  `AllEnabled` 同样生效，手动选择模式仅展示所选），渲染只改顺序不改颜色，保存后由 `WidgetUpdateDispatcher` 立即重绘。
- **尺寸**：单凭证自动随桌面实际尺寸（`onAppWidgetOptionsChanged` 立即重排）；`WidgetOptionsPolicy`
  API 31+ 优先读 `OPTION_APPWIDGET_SIZES` 并以 `RemoteViews(Map<SizeF, RemoteViews>)` 按真实尺寸渲染，
  pre-31 按横竖屏 `MIN/MAX` options 回退；`WidgetSizePolicy` 划分 Micro / Strip / Card / Grid 4×2 /
  Grid 4×4 五档阈值。总览组件 `overview_widget_info.xml` **仅允许纵向调整**（`resizeMode="vertical"`），
  `minWidth` / `minResizeWidth` / `maxResizeWidth` 固定 300dp（4 列），`minHeight="110dp"`；宽度不缩，
  只上下调高度。已移除 `sizePreference` 固定尺寸偏好（旧配置字段忽略并保留）。
- **主题**：`WidgetThemeResolver` 从 `core-ui` 的 `MyTokenThemes.widgetTheme` 推导六家族 × 浅/深 token
  （笔触色 / 告警浅色深色）；外观默认跟随手机系统深浅（`WidgetThemeMode.FollowApp` = SYSTEM，
  `MyTokenApplication.onConfigurationChanged` 监测夜间模式切换实时重绘）；主题家族跟随 App 当前设置。
- **状态**：`WidgetStateResolver` 纯函数状态机（正常/刷新中/失败/认证失败/停用/过期/无数据/无指标/未配置）；
  停用/过期不触发告警色，失败保留旧数据并显示红点，认证失败改用钥匙图标 + 文案。
- **数据与刷新**：`WidgetSnapshotStore`（`filesDir/widget/widget-snapshot.json` 原子写 + `.bak` 备份 +
  `revision`，不含密钥）是唯一快照源；`WidgetSnapshotWriter` 从仓储/用量状态/主题家族归一化写入；
  `WidgetRefreshOrchestrator`（并发 3、去重、超时 20s、失败重试、`finally` 清刷新态并落盘失败结果）由
  `WidgetRefreshWorker` 调用；手动刷新走显式 `PendingIntent` 广播（`WidgetRefreshReceiver` → 刷新中快照 →
  直接重绘 → 入队唯一任务），不使用 `setExpedited`（Android 10/11 不走 expedited/`getForegroundInfo` 路径）。
  `WidgetRefreshScheduler` 只按真实存在的 widget id 读配置并调度周期任务（15/30/60/关，网络约束）。
- **配置页**：`CredentialWidgetConfigActivity` `exported=true`、`reconfigurable`、DayNight 主题；
  取消同样携带 `EXTRA_APPWIDGET_ID`；只看 `APPWIDGET_CONFIGURE` 动作；预览直接调用 `WidgetRenderer`
  渲染成位图（与真实组件同一套渲染器）；保存即落盘 + 立即重绘 + 入队刷新 + 同步调度。
- **无障碍**：根视图合并朗读（名称、状态、各指标/余额/构成）；刷新热区 44×44dp 带 contentDescription；
  刻度进度条与总览每项粗刻度附带「已用 X%，N 格中亮 M 格」语义（总览每条轨道整体朗读名称/状态/各指标）（单凭证窄排按实际格数 N = 9/6/8 朗读，
  连续条样式为「已用 X%」）；大字体按 `fontScale` 放大文字（上限 1.3×），
  总览按尺寸链 Stack → Stack2 → Tall → Dense 压缩、单凭证 4×1 Strip 大字体时只保留主排，1.3/1.5/2.0 均不溢出。
- **后台周期刷新**：全局后台周期 `RefreshWorker` 与 `AppBackgroundRefreshDelegate` 已移除，
  启动时仅由 `LegacyRefreshCleanup` 取消旧版本遗留的 `mytoken-background-refresh` 唯一任务；
  刷新入口仅保留打开应用、手动刷新与桌面组件刷新。

## 首页卡片与收合细节

- 手机竖屏收合条：凭证胶囊与左侧品牌 Logo 留出 14dp 间距，右侧设置按钮收合后
  只保留图标，不再画胶囊外框；收合胶囊与设置按钮同为 34dp 高、10dp 圆角，
  胶囊内文字左右各留 10dp 内边距，文字不再贴住边框：
  [竖屏收合间距](screenshots/portrait-collapsed-gap.png) ·
  [收合条内边距（调整前后）](screenshots/portrait-collapsed-padding.png)。
- 大屏收合：报告整块带不透明底衬（画布色 + 同一条 washBg 切片）上滑，藏在顶部
  琥珀导航条和状态栏后面，减少两层交错；收合后卡片顶部用 12dp 渐隐过渡（同小屏），
  不再画硬边分割线：
  [收合中](screenshots/wide-collapse-mid.png) ·
  [收合后](screenshots/wide-collapse-after.png)。
- 大屏整窗渐变与顶部行对齐：收合时不再在 wash 渐变上硬压一块「状态栏 + 报告行」
  高度的实色块，而是把 washBg 的实色平台重新对齐到这一行的底边，其余色标均摊到
  下方列表区域（`wideWashGradient`）。横屏窗口矮、报告行占比超过原始 11–12% 平台
  时不会在行底出现跳色，整屏从顶部行到列表底部是一条连续渐变；报告自身遮罩切片
  也复用同一条对齐后的渐变。竖屏沿用整页 wash，回归无断层：
  [大屏修复前后](screenshots/wide-collapse-gradient.png) ·
  [竖屏收合背景](screenshots/portrait-collapse-gradient.png)。
- 大屏左轨底部不再保留凭证入口；卡片区末尾的「管理凭证」按钮补上原左轨的凭证
  图标：[管理凭证按钮](screenshots/manage-credentials-icon.png)。
- Command Code 完整卡直接显示「购买剩余 / 赠送剩余」两行图例，不再显示
  「余额构成」小标题：[Command Code 完整卡](screenshots/command-code-full-card-clean.png)。
- 简洁/完整切换器选中块改用主题刻度色（`themeGaugeTickColor()`：主题 accent 42%
  叠卡片底色，琥珀主题下呈暗金），与卡片环形/十二格未点亮刻度同色；图标按底色
  明暗自动取黑/白，六套主题下都保持对比：
  [切换器选中色](screenshots/density-switch-color.png)。
- 首页显示密度新增第三档「极简模式」（`UsageCardDensity.MINIMAL`）：手机顶部
  右侧密度开关（左侧为供应商筛选；宽屏位于报告下方右侧，收合后停靠顶部）由两段
  改为三段「极简 / 简洁 / 完整」（极简最左，触控区与 `110dp` 轨道沿用原视觉
  语言并同步 TalkBack 选中描述）。极简卡按确认样式稿改版：最小高 `52dp`（大字体下
  个别两行别名卡可能略高，如 `55dp`，不裁切）、四角统一 `16dp` 圆角，视觉左内距
  `12dp`、右内距 `14dp`；左侧 `24dp` Logo 嵌在
  `44×52dp` 触控区中（内部头像右移 2dp，视觉左距仍 12dp），**点击 Logo 即刷新**
  （不再打开官网，旧 `websiteURL` → 默认控制台解析已移除；刷新中 Logo 外圈
  `28dp` 环形进度并禁用重复点击，失败时 Logo 右上红点、再点重试，失败原因在
  详情页失败横幅与状态区展示（空白错误原因按缺失处理，横幅与事实状态行一致回退
  到快照状态），无快照时也有位置；无障碍描述按正常 / 刷新中 / 失败 / 停用区分，
  停用态不再提示「点 logo 刷新」）→ 别名 `13.5sp` 半粗、最多两行，按词边界与
  平衡换行（英文整词不拆行、无孤字；优先小幅缩字完整显示，物理可读下限 `10dp`；
  仅单个超长拉丁词（≥16 字符）连 10dp 都放不下时继续缩到绝对下限 `4dp` 保整词，
  如 `SuperLongAccountName` 20 字符在 360dp 4 列 fontScale 1.0 / 1.5 实测约
  `5.94 / 5.46dp` 仍单行完整；超过 4dp 下限仍放不下属超出保证边界）。4 列
  New API + 360dp（`fontScale` 1.0 / 1.3 / 1.5）下：`DeepSeek` / `OpenCode` /
  `OpenDesign` 整词完整显示；混合名（拉丁前缀 + 中文）保留 ≥3 个全角汉字且英文
  整词完整；纯中文保留 ≥6 字（超长名称受两行与可读字号限制时在满足上述下限后
  省略，不出现孤字）。**文档边界**：同卡两个 8+ 字符长英文词 + 中文（如
  `DeepSeek OpenCode 主账号` / `DeepSeek OpenDesign 主账号`）在 360dp 4 列
  fontScale 1.0–1.5 的 `66dp` 槽内，10dp 可读下限下两行已被整词占满，无法再容纳
  ≥3 个汉字；此时在“整词不拆 + 无孤字”前提下取可见汉字最多（实测为 0）且字号
  最大的方案，两个英文词仍完整两行、物理字号约 `10.4–12.8dp`，单测锁定该边界。
  右侧用量区（同步 macOS v6.6.7 的 C1 几何 + P2「图标前置·左簇」）：1–3 列时
  **进度区占满内容区可用宽度**——进度区 = 内容宽 − Logo 触控宽 `44dp` − 左右间距
  `10dp` − 别名槽 `72dp`，3 列等分、2 列等分、1 列单条铺满（不再固定 `52dp` 窄列
  贴右），列距 `10dp`、右缘距卡片右边框 `14dp`；卡片宽 `412dp` 时 3 列各 `84dp`、
  进度区 `272dp`（与 macOS C1 几何一致）。1–3 列进度卡的别名列宽按**当前可见列表最长
  别名自适应**（对齐 macOS PR #159）：用 `13.5sp` 半粗别名样式单行实测可见凭证别名自然宽
  （按别名缓存，仅在列表 / 别名 / 字体缩放变化时重算），
  `M = clamp(ceil(maxAliasWidth + 1dp), 48dp, MAX_ALIAS(K))`，
  `MAX_ALIAS(K) = contentWidth − Logo 44dp − 间距 10dp − progressMin(K)`：
  `progressMin(K)` 以现网固定 `72dp` 别名槽的进度区为基准（K=3 保持不变 →
  `MAX_ALIAS(3) = 72dp`；K=2 较现网 −32dp → `104dp`；K=1 较现网 −72dp → `144dp`，
  并保底每列 ≥ `56dp`）；同帧所有进度卡共用同一 `M`、进度区左缘统一在 `54dp + M`
  （相对卡左缘）；`remaining = contentWidth − 44dp − 10dp − M`，n 列各
  `(remaining − 10dp×(n−1)) / n`（1 列占满）。以下均为实测：411dp 屏卡宽 `379dp`（内容宽
  `365dp`）全短别名 `M=48` → 进度区 `263dp`、3 列 `81dp`、x=`102dp`，触顶 `M=72` 保持现网
  `239dp`、3 列 `73dp`、x=`126dp`，K=1 长别名（`MiMo-办公室主力账号` 133.67dp）→ `M=135`、
  1 列 `176dp`，K=2 长别名（`StepFun 团队套餐-备用` 139dp）→ `M=104`、2 列 `98.5dp`；
  412dp 卡（内容宽 `398dp`）上 K=3/2/1 进度区与 macOS 同为 `272/240/200`（3 列 `84` /
  2 列 `115` / 1 列 `200`）。超 `M` 的别名沿用既有两行缩字 / 截断、不压进度区，完整别名
  仍由卡片 TalkBack 总述读出；纯余额 / 纯数值 / 4 列密排 / 空列表回退现状固定 `72dp` 槽；
  余额 / 积分卡别名槽取 `min(M, 余额可用左槽)`，总额居中与构成右下角不变。每列顶行为 P2 左簇：左侧 `12dp` 周期
  图标 + `9.5sp` 半粗百分比读数（间距 `2.5dp`），右侧去「剩」重置时间右对齐
  （`4h07m` / `5d03h` / `2d02h` / `3h` / `38m` / `2d`：0 天省略、单值去前导零、
  复合保留两位小单位，`已结束` 原样），中间弹性间距；无重置时间时顶行仅左簇。
  图标映射：5h 时钟、周 / 7d 自绘「7」日历页、月日历、加油火焰、自定义周期回退
  短字（如 `30天`）；图标对 TalkBack 隐藏，每列并入卡片总述合并朗读（「5 小时，
  已用 22%，4 小时 7 分钟后重置」）。下方 `5dp` 高 12 段刻度条**复用简洁 / 完整档
  同一 `UsageSegmentMeter` 绘制与主题强调色 / 轨道色 token**，与列等宽。4 列
  窄屏折叠/收缩规则（New API 数值列）不变：列宽在 `[46dp, 52dp]` 间按可用宽
  **同卡等宽**自适应、列距 `4dp`、别名物理字号下限 `10dp`（360dp 内容宽 `314dp`：
  四列 `46dp`、右侧 `4×46 + 3×4 = 196dp`，左区 `110dp` = Logo `44dp` + 别名槽
  `66dp`；更宽至 `383dp` 前随宽变化，`411dp` 及宽屏回到 `52dp`、右区 `220dp`）。
  同卡所有列始终等宽（像素网格上最多相差 1px）、刻度条与列同宽。大字体
  （`fontScale > 1.05`）或单行缩字到下限仍放不下时表头改为两行：左簇在上、倒计时
  按列宽收缩在下（保底 `6sp`，不隐藏），所有周期列表头等高、刻度条仍水平对齐。
  余额/积分型：**总额在卡片内容区水平居中**，充值 / 赠金等构成小字贴内容区右下角
  并右对齐（距内容区右缘 `14dp`、距底边 `8dp`，与总额水平净距 ≥ `10dp`）；总额
  上限 = 内容宽 − 2 ×（Logo `44dp` + 别名最小保留宽 `64dp` + 间距 `10dp`），大额时
  总额先缩字（下限 `11.6sp` = macOS `minimumScaleFactor` 0.75）再尾截断，构成小字先
  缩字（下限 `7.2sp` = macOS 0.72）再尾截断、绝不
  压到总额；身份区可用宽 = 总额左缘 − `10dp`，长别名按既有规则缩字 / 截断，不进入
  总额区域（余额大字 `15.5sp` 粗体 + 构成小字 `10sp`，DeepSeek/StepFun 充值/赠金、
  MiniMax 现金/代金券复用 `CompactBalanceCompositionPolicy`；Grsai 为纯积分余额并
  保留可见「积分」单位）。聚合型（OpenDesign 等）按主人口径**去掉行尾余额**，只
  显示周期列；指标清单复用 `UsageCardCompactSpec`（GLM 与 macOS 一致为 5h/周两列，数据层无
  「月」窗口），无快照/空指标时显示「暂无用量数据」并把周期无数据值（「-」/
  「暂无数据」）写入 TalkBack 总述（按正常 / 刷新中 / 失败 / 停用给出「点 logo 刷新」
  / 「正在刷新，请稍候」/「点 logo 重试」/「logo 已停用」提示）。极简列表为单列
  （宽屏限宽 `720dp` 居中），手机端支持长按拖拽排序并复用既有持久化，长按起拖
  松手会同时抑制卡片点击与 Logo 刷新误触；360dp 窄屏（含 4 列）与 `fontScale`
  1.3–1.5 下别名按上述规则换行 / 保底字数，倒计时与数值自适应且不截断、不重叠，
  卡片与用量列均在卡内；卡片最小高仍为 `52dp`，大字体下个别两行别名卡可能略高
  （如 `55dp`），不裁切。
  旧「简洁/完整」存储值保持兼容，损坏密度值回退完整，全新安装默认仍为简洁，
  既有升级用户保持完整。新增 `MinimalUsageCardPresentationTest`、
  `MinimalUsageCardTest`、`MinimalHomeScreenTest` 与 `MinimalModePreferenceTest`
  覆盖；铺满 / P2 左簇 / 余额卡新布局与别名列宽自适应另由
  `MinimalUsageCardAliasLayoutTest`、`MinimalAliasAdaptiveCardTest`、
  `MinimalUsageCardScreenshotTest` 覆盖（A–F 场景浅 / 深色与边界卡型截图并写
  `verify.json` 几何自检）。
- 每张卡第一行右上角常驻刷新按钮，图标右对齐到卡片内容右缘（48dp 触控热区
  内 TopEnd 对齐，图标 15dp、顶部仅 2dp 内边距），不会落到副标题行；图标即状态
  色：异常红、告警琥珀、其余常规；不再显示状态圆点。状态正常时不再显示「正常」
  二字，只有异常/告警/待刷新/刷新中/失败/停用才显示状态文字。数据过期时图标仍
  按已有指标的最差等级着色：
  [刷新按钮位置](screenshots/refresh-button-first-row.png) ·
  [刷新按钮三态](screenshots/refresh-button-states.png)。
- 低用量进度（环形仪表与十二格进度条）使用当前主题 accent，替代此前的黑/白墨色；
  未点亮的刻度格也改用主题刻度色（accent 42% 叠卡片底色），不再是中性灰 track。
  环与进度条颜色只跟随自己的指标窗口：5h 用 5h 的用量、周用周、月用月，不会因为
  同卡其他周期高就把低用量周期也染黄/红：
  [进度条主题色](screenshots/progress-accent-color.png) ·
  [刻度随主题](screenshots/gauge-ticks-theme.png) ·
  [环按自身指标着色](screenshots/per-metric-ring.png)。
- DeepSeek / MiMo 等余额卡的「余额构成」分段条改用主题双色：充值/现金 = 主题
  accent（`actionFill`），赠金 = 主题刻度色（accent 42% 叠卡片底色），金额图例
  与分段同色：[余额构成条](screenshots/balance-meter-theme.png)。
- MiMo 完整卡「近 31 天消费」构成条改为三档主题色：未命中缓存 accent 34%、
  输出 `actionFill`、缓存 accent 64%（均叠卡片底色），图例与分段一致，不再是
  黑白灰：[MiMo 消费构成](screenshots/mimo-consumption-theme.png)。
- 手机报告最多列 3 条告警，其余折叠为「另有 N 个凭证需处理」；失效凭证一多时
  报告不再无限长高，「全部供应商」筛选与简洁/完整切换器始终留在首屏可点；点
  「查看全部」打开可滚动列表，所有告警凭证都能查看并点选定位：
  [失败较多时的报告](screenshots/report-findings-capped.png) ·
  [全部告警列表](screenshots/report-findings-all.png)。缓存过期但上次指标已经
  告警/异常的卡片也会计入报告（见下节），报告尾部显示「已达上限」等告警文案，
  不再落到「用量正常」：[过期告警计入报告](screenshots/stale-alert-report.png)。
- 定位呼吸：大小屏统一 3 次、脉冲之间不停顿，最大上浮 4dp / 放大 2%
  （手机 2dp / 1.2%），不再额外描边；点选卡片也不再出现选中边框。定位会先确保
  目标项真正进入可视区，再按列表真实 contentPadding 计算居中位移，360×640dp
  小屏也能居中并呼吸：
  [定位呼吸峰值与静态对比](screenshots/locate-breath.png) ·
  [竖屏小屏定位](screenshots/portrait-locate-center.png)。
- 打开应用刷新（默认开启）由进程级 `OpenAppRefreshGate` 控制，每个进程只触发
  一次；旋转屏幕、折叠屏展开重建 Activity 时设置会重新加载，但不会再触发全量
  刷新，保持静默（`OpenAppRefreshGateTest` 覆盖）。

## 「用量正常」判定说明

排查结论（对应本轮第 5 条）：

1. 卡片健康 `usageCardHealth`（`UsageCardSkeleton.kt`）按以下顺序短路：
   已停用 → Disabled；刷新失败或带错误 → Failed；刷新中 → Loading；数据过期 →
   Stale；否则取各指标最差等级（Critical/Unavailable → Critical，Warning →
   Warning，其余 Normal）。
2. 指标等级 `metricHealthTone`：Critical/Unavailable → Critical，Warning →
   Warning，Normal → Normal；Unknown 与 Stale 返回 null（被忽略，不参与判定）。
3. 阈值来源：默认「已用 80% 警告 / 95% 严重」，定义在
   `UsageHealthThresholds`（与 `shared/provider-contracts` 及 macOS 一致）。用户可在
   设置 → 通知里改全局 low/high，也可在凭证编辑里单独覆盖（`AlertThresholds`，
   1–99 且 low < high）；`UsageHealthNormalizer` 在拉取后和缓存恢复时只对
   UsedQuota / RemainingQuota 重新计算，Unavailable/Stale 保留，Balance/Status/Value
   保留 provider 结果。
4. 报告只收录 `homeHealthTone != Normal` 的卡片。`homeHealthTone` 对 Stale 卡片
   采用已确认口径：**数据过期但上次抓到的指标本身已告警/异常时，按指标等级计入
   报告**（有 Critical →「已达上限」，只有 Warning →「接近上限」）；过期且指标
   健康、以及 Loading、Disabled 仍映射为 Normal。报告尾部文案：无 finding →
   「用量正常」；任一失败 →「需注意」；任一 Critical →「已达上限」；其余 →
   「接近上限」。卡片自身文案：正常 / 接近上限 / 已达上限 / 待刷新 / 更新失败 /
   刷新中 / 已停用；正常时不再渲染状态标签。

缓存过期（Stale）卡片的报告呈现：

- 主因曾是**数据过期**短路：`isStale` 在指标评估之前把整卡变成 Stale，而旧版
  报告又把 Stale 一律当作 Normal，导致 Routin Pro 周用量 96%（红条）也显示
  「用量正常」。现已改为在 `homeHealthTone` 内回看上次快照指标：过期 + 上次
  告警/异常的卡片会出现在告警列表里，计数与尾部文案按告警呈现，卡片自身仍显示
  「待刷新」和变淡的环/刻度，如实表达数据时效：
  [过期告警计入报告](screenshots/stale-alert-report.png)。
- 刷新中、已停用仍被归为 Normal；停用凭证还会被首页过滤，不计入总数。
- 指标没有 limit（余额、Token 计数、请求数）或 healthState 为 Unknown 时无法算
  出已用百分比，直接忽略；余额类指标只保留 provider 的绝对余额阈值，不参与
  80/95 的百分比判定。
- 刷新按钮着色 `usageCardRefreshTone` 同样会在 Stale 时回看指标最差等级，与报告
  口径保持一致。

## CI

- `.github/workflows/android-ci.yml`：`./gradlew test` 全模块 JVM 单元测试 +
  `./gradlew lintDebug` 静态检查 + `:app:assembleRelease` R8 release 构建 smoke +
  `:app:assembleDebugAndroidTest` 编译验证；paths 同时监听 `android/**`、`shared/**`
  与 `release-android.yml`，shared 契约变更会触发 Android 契约测试。`connectedAndroidTest`
  需要带 KVM/真机的 self-hosted runner（工作流内有注释说明如何启用）。
- macOS 侧继续由 `.github/workflows/ci.yml` 执行 `scripts/test.sh`。

## 发布配置审计

- 权限最小化：声明 `POST_NOTIFICATIONS`、`INTERNET`（正常权限，安装时授予）
  与 `CAMERA`；相机权限在 manifest 声明，扫码时经系统对话框授权。
- 云备份：`android:allowBackup="false"`，并以 `backup_rules.xml`
  （Android 11-）与 `data_extraction_rules.xml`（Android 12+）排除数据库、
  DataStore 与 `noBackupFilesDir` 作为纵深防御。Keystore 包裹的密文
  （`cred-*.bin`）本身因密钥不可导出也无法跨设备恢复。
- 发布构建（release）：无开发密钥、无测试 URL、无完整日志开关；已开启
  R8（`isMinifyEnabled` + `isShrinkResources`），发布前需在真机回归供应商
  凭证、刷新、分享、扫码导入、Widget 与通知，并留存
  `app/build/outputs/mapping/release/mapping.txt` 用于崩溃栈还原。
- 安装包体积：只打包 `arm64-v8a` 与 `armeabi-v7a`；原生库压缩进 APK
  （`useLegacyPackaging`），安装时解压到应用目录，以缩小下载体积。

## 发布通道

- `release-android.yml` 的 `release_channel` 选择 `preview` 时，构建产物以
  `android-preview-X-N` 独立标签、GitHub prerelease 形式发布，资产名带
  `-android-preview.N`；应用内更新与历史版本只识别正式 `vX` / `android-vX`，
  因此预览版不会推送给正式用户。
- 预览版不提交版本号到 master；测试通过后用相同 versionName / versionCode
  选择 `stable` 发布正式版，可直接覆盖安装预览包（需使用同一签名）。
- 日志：诊断输出只包含失败消息，不含凭证材料、密文或网页会话内容。

## 应用内更新

`GitHubAppUpdateController` 的 stable 通道按以下顺序检测更新，任一级失败自动进入下一级，
并合并保留国内源与 GitHub 侧的失败原因：

1. **阿里云分发源清单**（仅 stable；preview 不请求）：
   `https://download.ali.idickies.cc/manifests/mytoken/android/stable/latest.json`。
   要求 `schemaVersion=1`、product 为 `mytoken`、platform 为 `android`、channel 为
   `stable`，安装包地址必须是 HTTPS 且主机为 `download.ali.idickies.cc`，`sha256`
   必填且为 64 位十六进制。成功时直接使用该清单的版本、versionCode、更新说明与安装包
   地址，不再请求 GitHub。

2. **GitHub 官方 Release 清单**：
   `https://github.com/dick86114/MyToken/releases/latest/download/latest.json`，
   直连 GitHub 官方域名，不再提供第三方 CDN 镜像/代理前缀。字段：

   | 字段 | 说明 |
   | --- | --- |
   | `versionName` | 版本名，如 `6.2.4` |
   | `versionCode` | 整数，与 APK 的 versionCode 一致；有值时以它和本机 versionCode 比较新旧 |
   | `apkUrl` | `https://github.com/dick86114/MyToken/releases/download/<tag>/<apk 文件名>` |
   | `sha256` | APK 的 64 位小写十六进制 SHA-256；存在时下载后必须校验 |
   | `releaseNotes` | 更新说明，直接展示 |
   | `publishedAt` | ISO 8601 时间 |
   | `mandatory` | 可选布尔值，预留给强制更新 |

   清单的 `apkUrl` 必须指向本仓库 Release、`sha256` 存在时必须是 64 位小写十六进制，
   否则视为清单无效并回退。下载完成后校验不一致会提示「安装包校验失败」，删除临时文件
   且不调起安装器。

3. **GitHub API**：`https://api.github.com/repos/dick86114/MyToken/releases`，
   直连官方地址；可选 GitHub 令牌仅用于官方 API 提额（`Authorization: Bearer`）。
4. **Atom 兜底**：`https://github.com/dick86114/MyToken/releases.atom` 不含资产列表，
   仍按 `MyToken-<版本>-android.apk` 命名约定探测 GitHub 官方下载地址，API 匿名限流时
   仍可完成更新检测。

preview 通道只走 GitHub 官方三级链路（Release 清单 → API → Atom），不进入国内分发源。

### 更新日志与历史版本

stable 通道的「查看历史版本」、当前版本更新日志与更新说明优先读取阿里云分发平台的
静态历史索引
`https://download.ali.idickies.cc/manifests/mytoken/android/stable/history.json`
（`schemaVersion=1`，`product=mytoken`、`platform=android`、`channel=stable`）。
历史条目按 semver 降序、最多 100 条，展示 `version`、`notes`、`publishedAt` 与
`releasePageURL`；`notes` 缺失按空串处理，`releasePageURL` 缺失、为空或不是合法
HTTPS 绝对地址时回落到 `https://github.com/dick86114/MyToken/releases/tag/v<版本>`，
重复与非法条目跳过，未知字段宽容忽略。索引缺失、404、解析失败、envelope 非法或没有任何
有效条目时记录 `update_distribution_history_fallback` 告警，并自动回退既有 GitHub
API → HTML → Atom 历史链路，不会导致整个更新页失败。preview 通道历史仍只走 GitHub。

stable 通道的可用更新说明（设置页与首页更新弹窗）继续来自更新检测命中的清单：阿里云
`latest.json` 可用时直接使用其 `notes`，与阿里云历史同源。更新日志本地缓存使用独立键
`releaseNotesCacheV2`，升级后忽略并清理旧的 `releaseNotesCache` 缓存，首次进入设置页
不会复用旧 GitHub 历史缓存。

下载阶段沿用 512 MiB 大小上限与 SHA-256 强制校验；重定向白名单只允许 HTTPS 同源跳转或
GitHub 官方域名（`github.com` / `*.github.com` / `*.githubusercontent.com`），拒绝明文
降级与第三方主机；国内分发源安装包 URL 不会被改写。

设置页「更新设置」保留可选的 GitHub 令牌配置，并固定说明「更新优先走阿里云分发源，
失败自动回退 GitHub 官方直连」，不再提供 CDN 镜像选项或镜像源选择。旧版本持久化的
`updateMirrorBase` 不再被读取，升级后首次读取偏好时自动清理。

### 更新后更新日志弹窗与内置日志

Android 升级后首次启动会在首页展示当前版本的更新日志弹窗（标题「已更新到 vX」、副标题
「自 vX 以来的更新」/未知上一版本时「查看本次版本的更新内容」、分类条目与版本/日期行），
底部为 48dp 圆形咖啡赞赏入口 + 主按钮「知道了」。点击赞赏入口打开静态微信赞赏二维码弹窗
（含 GitHub 点星按钮，仅点击时用系统浏览器打开 `https://github.com/dick86114/MyToken`），
返回键/点击外部先关闭赞赏层回到更新日志弹窗。无网络请求、无支付 SDK、无埋点、无新增权限。

- **触发**：`AppPreferencesRepository.claimUpdateChangelog(currentVersionCode, currentVersionName, isFreshInstall)`
  在同一次 `DataStore.edit` 中读取 `lastLaunchedVersionCode/Name`、判定并在展示前写入当前版本基线。
  `firstInstallTime`/`lastUpdateTime` 未知或差值 ≤10 秒视为全新安装（不弹、静默记基线）；老用户
  升级到首个带此功能的版本弹一次（上一版本未知时副标题回退「查看本次版本的更新内容」）；之后
  `currentVersionCode > storedVersionCode` 每次升级弹一次；同版本/重建/进程重开不重弹，降级静默
  更新基线，`currentVersionCode <= 0` 跳过且不写任何基线。ViewModel 跨配置变化保留，重建不重放。
  与匿名使用统计引导串行互斥：更新日志弹窗优先，判定完成且不可见后才放行统计引导。
- **日志来源**：随 APK 离线内置 `android/app/src/main/assets/android_changelog.json`（schema v1，
  `entries` 按 `versionCode` 降序最多 20 条；按 `versionCode` 匹配当前版本，找不到时按 `versionName`
  兜底）。当前版本条目缺失或日志为空时不弹空窗、不崩溃，只记录脱敏阶段日志。
- **发版维护**：`.github/workflows/release-android.yml` 在「写入 Android 版本」后、构建前把
  `inputs.release_notes` 写入临时 notes 文件并调用 `android/scripts/update_changelog.py`
  生成/合并内置 asset（校验 `versionName`/`versionCode`、拒绝空 notes、规范化换行、原子写入、幂等）；
  `latest.json` 与国内分发源复用同一份 notes 文件。`stable` 发版 commit 同时提交
  `android/app/src/main/assets/android_changelog.json` 与 `android/app/build.gradle.kts`；`preview`
  生成 asset 随本次构建打包但不入库。`.github/workflows/android-ci.yml` 增加脚本单元测试步骤。
- **发布说明格式**：推荐 `- 新增：…`、`- 修复：…`、`- 优化：…`（同时支持 `## 新增` / `## 修复` /
  `## 优化` / `## 其他` 分节、`新增：/修复：/优化：` 等行内前缀、无类别关键词推断）；双端共用说明
  含 `## Android` 分节时只展示 Android 区；HTML、表格、引用、代码块安全压平，不执行 HTML/脚本（`<script>`/`<style>` 整块与 HTML 注释会先剥离）。解析上限为最多 20 个版本条目、50 条日志、单条 500 字（超长以「…」截断且不切断 emoji 代理对）、输入 64,000 字符/500 行；非法数字实体（含代理区码点）不会被解码。
- **赞赏弹窗**：复用 macOS `DonationQRCode` 813×813 原图（`core-ui/src/main/res/drawable-nodpi/donation_qr_code.png`，
  由 `R.drawable.donation_qr_code` 显式引用，release R8/shrinkResources 下保留），白底卡 208dp
  （188dp QR + 10dp 静区）始终白底。文案按主人最新原话（顶部说明句
  `MyToken完全免费，在本地运行，没有广告。如果它帮到了你，欢迎扫码赞赏支持它的开发。`、GitHub
  点星句 `在 GitHub 点一颗星能让更多人发现MyToken，也会切实帮助它继续发展。`、点星按钮
  「在 GitHub 为 MyToken 点星」、白卡文案与全宽「关闭」）。内容区可滚动，小屏/大字体/横屏下关闭
  按钮固定可达。
- **调试**：仅 debuggable 包支持 `adb shell am start -n ai.routin.mytoken.debug/ai.routin.mytoken.LauncherOriginal --ez debugForceChangelog true`
  强制展示当前版本内置日志（不写基线），或 `--ez debugSuppressChangelog true` 隐藏；冷启动与运行中通过 `onNewIntent` 再次传入均可生效（切换调试开关会重建更新日志判定状态）；release 包忽略。
  （`MainActivity` 不导出，需通过导出的 launcher alias 启动并传入 extras。）

## 匿名使用统计

「设置 → 关于 → 更新设置」提供「匿名使用统计」开关，**默认关闭**，开关实时持久化到设置
DataStore，无保存按钮。关闭时不发送任何请求，也不生成匿名设备 ID；只有用户主动开启后才会
上报。说明文案：开启后发送匿名设备 ID、平台、版本、架构、系统版本与语言，用于统计版本分布
与更新节奏；不包含账号、密钥、用量或任何个人数据。

- **首次引导弹窗**：仅当 `usageAnalyticsEnabled=false` 且 `usageAnalyticsPromptShown=false`、
  `usageAnalyticsPromptDeclined=false` 时才展示。开关未开启且从未处理过的用户，主界面可见后
  仅弹一次引导弹窗；展示即落盘 `usageAnalyticsPromptShown=true`（与判定同一次 DataStore edit），
  `usageAnalyticsPromptDeclined` 记录「暂不开启」或关闭弹窗；拒绝/已开启/已处理用户永不弹。
  弹窗状态与引导请求由真正的 ViewModel 跨配置变化保留：旋转/折叠/分屏/Activity 重建后弹窗
  仍可见、同意后的设置抽屉/「更新设置」弹窗/高亮继续展示，且不重复 claim、accepted 或
  decline；应用重启后 `claimUsageAnalyticsPrompt()` 也返回 false，不会再次弹。弹窗不自动开启
  开关：「愿意，去开启」只回到首页并打开设置抽屉、展开「更新设置」弹窗，将「匿名使用统计」行
  滚动到可见并短暂脉冲高亮（减少动画时静态高亮，拨动开关/取消/保存/关闭弹窗/返回即清除并结束
  一次性引导请求，后续重建不重放），由用户自行拨动开关；「暂不开启」/关闭弹窗不打开设置、
  不改开关，之后不再弹。弹窗文案：MyToken 匿名使用统计默认关闭；开启后仅发送随机设备 ID、
  平台、应用版本、版本号、架构、系统版本与语言，用于统计版本分布与更新节奏；不包含账号、密钥、
  Token、用量、余额或任何个人数据。
- **端点**：`POST https://download.ali.idickies.cc/api/v1/telemetry`，`Content-Type:
  application/json`，连接与读取超时均不超过 8 秒。
- **请求体**（只有以下字段）：
  ```json
  {"schemaVersion":1,"product":"mytoken","platform":"android","installId":"<uuid v4>","appVersion":"6.6.0","versionCode":6600,"arch":"arm64-v8a","osVersion":"15","locale":"zh-CN"}
  ```
  `installId` 首次上报时用随机 UUID v4 生成并持久化，之后保持不变（关闭开关也不删除）；
  `appVersion` / `versionCode` 取自当前安装包；`arch` 取 `Build.SUPPORTED_ABIS.firstOrNull()`
  （缺省 `universal`），`osVersion` 取 `Build.VERSION.RELEASE`，`locale` 取
  `Locale.getDefault().toLanguageTag()`，后两者截断到 32 字符并剔除控制字符。
- **触发与节流**：应用启动后非阻塞在 IO 协程尝试上报；距上次尝试不足 24 小时不重复上报；
  本地记录的上报版本与当前版本不同（应用更新后首次启动）立即上报；用户打开开关时立即尝试
  上报一次；同一次运行最多尝试一次。成功或失败都会更新上次尝试时间与版本，失败静默（仅记录
  状态码/异常类型，不弹错、不影响启动、更新检测与下载、不崩溃），也不重试风暴。关闭开关后
  不再发任何请求。
- **隐私**：不记录明文 installId 到日志；不上报账号、API Key、Token、Cookie、用量、余额、
  广告 ID 或任何页面内容；不新增第三方依赖（使用系统 `HttpURLConnection`）。实现见
  `app/src/main/kotlin/ai/routin/mytoken/analytics/`，单测覆盖默认关闭、持久化、请求契约、
  24 小时节流、版本变化立即上报、同次运行去重、失败静默与 IO 调度。

错误文案：HTTP 403/429 显示「GitHub 接口受限流，可在更新设置填写 GitHub 令牌」；
DNS/连接失败显示「网络不可用，请检查网络连接后重试」；超时与其他错误保留原有提示。
若 `releases/latest` 指向的是仅 macOS 的发布（没有 `latest.json`），客户端会自动按
API → Atom 回退。

### 发版时生成 latest.json

`release-android.yml` 在 `release_channel=stable` 时自动调用
`scripts/generate-latest-json.sh` 生成 `latest.json`，并作为资产上传到双端
共用的 `vX` Release（即 `releases/latest` 指向的 Release）；预览版不生成。
脚本依赖 `sha256sum`（或 macOS 的 `shasum`）与 `python3` 完成校验值计算和
JSON 转义。

手工补发或本地验证时可单独运行：

```bash
scripts/generate-latest-json.sh \
  --version 6.2.4 \
  --version-code 624 \
  --apk android/build/dist/MyToken-6.2.4-android.apk \
  --notes-file release-notes.md \
  --output android/build/dist/latest.json

# 已有 Release 时手动上传（覆盖同名资产）
gh release upload v6.2.4 android/build/dist/latest.json --clobber
```

`apkUrl` 按 `--tag`（默认 `v<version>`）与 APK 文件名生成，`publishedAt`
默认取生成时刻的 UTC 时间；需要固定时间时传 `--published-at`。上传后可用
`curl -fsSL https://github.com/dick86114/MyToken/releases/latest/download/latest.json`
确认清单可访问。

## 手工验收（待真机验证）

以下项目需要在 Android 10+ 真机上与当前 macOS 客户端联调确认：

- [ ] 全供应商迁移（含 accessKeyPair、已停用凭证）与重复导入（跳过/覆盖）。
- [ ] 首次刷新、下拉/手动刷新、断网重试、会话过期提示。
- [ ] 桌面组件自动刷新、打开应用刷新与用量/失效提醒（含通知权限拒绝后的静默降级；全局后台周期刷新已移除，仅保留旧任务清理）。
- [ ] Keystore 密文在应用更新/重启后的可读性。
- [ ] 手机竖屏可从左上角图标打开凭证抽屉，并在首页任意位置横滑切换左右抽屉；物理最边缘仍留给系统返回手势。
- [ ] 全应用使用统一语义字号层级：页面标题、卡片主数值、数据标签和辅助说明各只保留一个常用级别，大字体下说明文字不低于 10sp。
- [ ] 首页顶部使用单行工具条：左侧凭证入口、中央简洁/完整切换、右侧设置；不再显示“账户用量”标题和数量气泡，凭证抽屉标题下显示“已启用 X / Y”。
- [ ] 首页顶部工具条固定在内容顶部，不随卡片列表滚动。
- [ ] 更新提醒使用发光星星图标，星星做轻微呼吸闪烁；系统关闭动画时保持静态。
- [ ] 手机横屏和平板切换时仍使用双侧抽屉，首页按窗口宽度显示双列或三列卡片。
- [ ] 抽屉支持整页横滑打开和收起、遮罩、返回键；收起动画未结束立即反向滑动仍可响应，不会残留不可见遮罩或锁死首页。
- [ ] 凭证列表显示供应商 Logo，点击整行进入编辑，开关与更多菜单仍可独立操作。
- [ ] 首页健康短条顺序与卡片一致，带供应商 Logo；点击后目标卡片居中并弹跳浮动提示。
- [ ] 详情页顶部只保留凭证身份卡，不重复显示用量环或本周用量/请求次数摘要，完整指标仍在下方分区展示。
- [ ] 账户健康压缩为单行摘要与紧凑状态条，保留健康数、更新时间、说明入口和全部供应商状态。
- [ ] 首页顶部右侧分段控件可切换极简/简洁/完整模式，并正确播报选中状态。
- [ ] 简洁/完整切换不再使用中间硬边色块，改为底部滑动指示线，切换无竖向割裂线。
- [ ] 首页滚动到底后内容在最后一张卡片下方自然结束，不保留半屏空白。
- [ ] 简洁模式百分比卡使用 270° 细弧且无内层玻璃底板，1/2/3 个指标始终单行排列；周期与重置时间位于环下方，重置卡紧随周期；余额卡使用金额 + 构成条，值卡使用 2×2 发丝表格。
- [ ] 简洁模式过期状态显示为“待刷新”，长别名最多两行并与供应商 Logo 垂直对齐。
- [ ] 点击健康度短条时列表平滑滚动到目标卡片，随后卡片以较缓的节奏弹跳提示。
- [ ] 从凭证/设置抽屉进入新增、编辑或迁移页后返回首页，不残留旧抽屉方向；设置和左滑都能正常打开对应抽屉。
- [ ] 新增凭证、详情、编辑和迁移等二级页面使用横向推入过渡，返回时沿相反路径退出。
- [ ] 设置内「主题设置」下级页使用横向推入 + 轻微淡入、返回时反向推出，时长与缓动和 App 页面切换一致；系统开启减少动画时无过渡：
  [进入/返回首尾帧](screenshots/theme-settings-transition.png)。
- [ ] 从首页进入详情等二级页面再返回时，保留进入前的首页滚动位置。
- [ ] 卡片别名字号按长度自适应，套餐到期时间位于别名下方；完整模式的配额型凭证使用非聚焦环双栏结构，窄卡宽时自动改为上下堆叠。
- [ ] Routin / GLM / 火山方舟 / OpenCode / Command Code / New API / 套餐卡均保留重置卡、状态与全部统计字段。
- [ ] DeepSeek / MiMo API 完整模式使用全宽余额主信息，模型数量收进金额行；MiMo 31 天用量位于下方，不再出现空栏和底部裁切。
- [ ] Command Code 的额度构成在独立全宽摘要行内单行展示，本周期消费与累计请求并列；完整卡片底部「余额构成」显示购买剩余与赠送剩余，放不下时自动换行：
  [Command Code 完整卡](screenshots/command-code-full-card.png)。
- [ ] 应用冷启动自动检查一次更新；发现新版本时首页设置入口显示提示点，且同进程内不会重复检查。
- [ ] 深色模式下首页、凭证抽屉和详情页的供应商 Logo 均保持清晰可辨。
- [ ] 说明、删除确认、刷新失败、日志导出和历史版本弹窗共用统一结构，明暗模式下分区清晰且操作可辨。
- [ ] 阔折叠展开后首页显示三列或按最小宽度回退，凭证页可拖拽排序。
- [ ] 分屏窗口在 600dp 和 840dp 附近缩放时不出现重复导航或横向溢出。
- [ ] 滚动时卡片不常驻 graphicsLayer；刷新中不再为每张卡叠加无限描边动画，高亮定位只为目标卡临时启用合成层。
- [ ] 大字体和深色主题下，抽屉标题、设置分组和迁移页面无文字重叠。
