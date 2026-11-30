# macOS 主题实现验收

- 主题功能提交：`0beb23bb feat(theme): 新增 macOS 主题设置与弹窗换肤`
- 布局 / 预览 / 装饰修订：`a7604683 feat(theme): 按 macOS 设置页重排主题布局并改进票头装饰`
- 票头高度与卡片内边距修订：`011f7419 fix(popover): 收紧票头装饰高度并统一卡片内边距`
- 进度条样式：`be271570 feat(theme): 新增进度条样式并支持十二格刻度条`
- 分支：`dick86114/feat-macos-theme`（未推送）
- Debug 构建：`CODE_SIGNING_ALLOWED=NO` + ad-hoc 签名，已覆盖安装到 `~/Applications/MyToken-Debug.app` 并启动
- 验证：`xcodebuild ... Debug build` 通过；`scripts/test.sh` 全量 **829 个测试，0 失败**

## 实现范围

- 设置侧栏新增「主题」独立页，按 macOS 设置页组织：
  - 左侧为可滚动的分组行设置项，右侧为固定「实时预览」面板。
  - 外观使用设置行 + 分段控件；配色使用单行七个色圈（色圈 + 名称 + 选中描边），材质使用单行五个缩略图条（缩略图高 40pt，名称在下方）。
  - 环样式使用原生分段控件；进度条样式使用「线条 / 刻度」分段控件；浅色高亮主题的选中描边会自动压暗以保证白底可辨认。
  - 字号、间距、控件高度复用 `SettingsDesign` / `SettingsTypography` / `SettingsGroup` / `SettingsRow`。
- 从「通用」页移除原「外观与显示」整组（含外观方案与卡片显示），其余设置未改动。
- 实时预览：小型弹窗仿真（品牌票头 + 两张卡片 + 环 + 进度条 + 底栏），随外观、配色、环样式、进度条样式与装饰即时更新，无需打开真实弹窗。
- 菜单栏弹窗：整条主题 wash 渐变（顶部实色 → 底部中性），底色 80% 不透明 + `.regularMaterial` 模糊；票头不再单独铺底色。
- 卡片主体保持中性；低用量环 / 进度条跟随主题 accent，提醒仍为琥珀、紧急仍为红，状态点仍为绿 / 黄 / 红。
- 票头高度只由品牌栏与标题行内容决定，装饰以 `.clipped()` 裁切在票头自身高度内，不会撑高票头或把首张卡片向下推；票头内边距较上一版收紧 7pt。
- 卡片顶部与左右使用同一 `PopoverLayout.contentInset = 14pt`，因此「卡片 ↔ 装饰区」的缝隙与「卡片 ↔ 窗口边缘」的缝隙一致。
- 票头装饰只绘制在票头内容后方，按 432 × 140 设计基准等比缩放并锚定到边缘 / 角落，描边保持屏幕常量，不再被不同宽高拉伸：
  - 票券：距右边缘固定的竖向齿孔点线 + 右下角正圆同心弧
  - 极光：右上柔光 + 斜向光带 + 顶部高光 + 左下回光
  - 几何切面：右锚定斜切面 + MT 线标 + 三角角标
  - 脉动波纹：底锚定等高线 + 坐标点
- 装饰对比度通过 `decorationStroke` / `decorationFill` / `decorationGlowA` / `decorationGlowB` 在原始 token 上适度增强，深色与浅色均已验收。
- 聚焦环按 Android `UsageRing.kt` 的 12 段 270° 几何实现，点亮段数 `round(percent / 100 * 12)`，未点亮刻度为主题 accent 42% 叠卡片色；进度环沿用现有圆环。
- 进度条样式二选一：`线条` 保持原有连续进度条不变；`刻度` 参考 Android `UsageSegmentMeter.kt`，12 格、1pt 段距、2pt 内边距、两端圆角，点亮格数 `round(percent / 100 * 12)`，未点亮格使用主题 accent 42% 叠卡片色。刻度条最小高度 8pt，避免 3pt 细条下段距与圆角发糊。
- 弹窗内所有用量进度条（完整模式卡片、简洁/旧版紧凑行、供应商分区、Command Code 分区等）统一通过 `UsageMetricProgressBar` 跟随该设置；菜单栏图标与更新进度不受影响。
- 主题、环样式、装饰、进度条样式写入 `UserDefaults`（`themeFamily` / `ringStyle` / `headerDecoration` / `progressStyle`）。全新安装默认外观跟随系统、默认配色、聚焦环、纯色装饰、刻度进度条；升级用户缺少新键时保持旧的票券装饰与线条进度条，已有保存值不被覆盖。默认值在首次读取时写入，后续添加凭证或排序不会回退。已纳入配置备份，旧备份缺字段时回落旧默认（票券 / 线条）。
- 菜单栏图标、通知、凭证管理和 Android 端均未改动。

## 主要改动文件

- `RoutinUsage/Models/AppTheme.swift`：7 套主题深浅 token、装饰对比度派生色、环样式与装饰枚举、聚焦环几何常量。
- `RoutinUsage/Views/PopoverTheme.swift`：主题环境注入、弹窗 wash 背景、票头装饰的锚定几何与非缩放描边。
- `RoutinUsage/Views/FocusRingGauge.swift`：12 段聚焦环绘制。
- `RoutinUsage/Views/SegmentProgressBar.swift`（新增）：12 格刻度进度条、点亮规则与最小高度。
- `RoutinUsage/Views/UsageMetricPresentation.swift`：`UsageMetricProgressBar` 按 `appProgressStyle` 切换线条 / 刻度，线条分支保持原样。
- `RoutinUsage/Views/Settings/ThemeSettingsView.swift`：macOS 分组行布局、单行七色圈网格、环样式与进度条样式分段控件、单行五材质缩略图条。
- `RoutinUsage/Views/Settings/ThemeLivePreview.swift`（新增）：右侧实时预览面板与轻量弹窗仿真，含进度条样式预览。
- `RoutinUsage/Models/AppSettings.swift`、`RoutinUsage/Configuration/ConfigurationBackup.swift`：主题偏好持久化与备份兼容。
- `RoutinUsage/Views/UsagePopoverView.swift`：固定票头 + 装饰、主题背景、主题化票头文字与控件；`PopoverLayout.contentInset` 统一卡片内边距，装饰背景裁切在票头内。
- `RoutinUsage/Views/CompactUsageCardViews.swift`：聚焦环 / 进度环切换、主题强调色与未点亮刻度。
- `RoutinUsage/Views/UsageMetricPresentation.swift`、`ProviderFilterMenu.swift`、`UsageCardDensitySegmentedControl.swift`：主题强调色与票头控件换肤。
- `RoutinUsage/Views/Settings/SettingsWindowView.swift`、`GeneralSettingsView.swift`：新增主题分类、移除原外观与卡片显示设置。
- `RoutinUsageTests/AppThemeTests.swift`、`ThemeSettingsViewTests.swift` 及既有设置测试同步更新。
- `project.yml`：测试资源同步新增主题源码文件。

## 验收截图

目录：`docs/mac/screenshots/`

- 主题设置页：`settings-theme.png`（浅色 / 默认配色 / 聚焦环 / 票券 / 刻度）、`settings-theme-dark.png`（深色 / 默认配色 / 聚焦环 / 票券 / 线条），均含新增「进度条样式」分组与实时预览
- 单行布局：`theme-one-row-light.png`、`theme-one-row-dark.png`（1120×920 窗口；7 个配色与 5 个材质各占一行，液态玻璃缩略图透出壁纸）
- 2 种进度条样式 × 深浅色：`progress-line-light.png`、`progress-line-dark.png`、`progress-segment-light.png`、`progress-segment-dark.png`
- 进度条样式对比：`progress-style-comparison.png`（完整模式首卡片的线条 / 刻度 × 深浅色特写）
- 实时预览：`theme-preview-light.png`、`theme-preview-dark.png`
- 5 种装饰 × 深浅色：`decoration-{none,guilloche,aurora,facet,contour}-{light,dark}.png`（本轮按新票头高度重新截取）
- 装饰切换对比：`decoration-switch-comparison.png`（浅色 / 深色两行，蓝线为首张卡片顶部）
- 卡片上边距特写：`card-top-margin-closeup.png`（修复前 2pt / 12pt vs 修复后 14pt / 14pt）
- 弹窗明暗：`popover-light.png`、`popover-dark.png`（本轮重新截取）
- 7 套配色：`theme-default.png`、`theme-amber.png`、`theme-obsidian.png`、`theme-fjord.png`、`theme-celadon.png`、`theme-sand.png`、`theme-iris.png`
- 2 种环样式：`ring-focus.png`、`ring-progress.png`

截图使用 Debug 构建与脱敏后的示例账户名；余额等数值来自本机调试缓存，验收后已恢复截图前的调试偏好并删除临时备份。

## 验收说明与已知取舍

- 经像素测量，五种装饰在浅色与深色下弹窗高度均为 1216px（2x），首张卡片顶部均为 y = 264px；切换装饰不会改变票头高度或首卡位置。
- 票头高度由上一版约 112pt 收紧到约 105pt；卡片顶部内边距由 2pt 增至 14pt，因此弹窗整体高度较上一版增加 5pt，这是实现「顶缝 = 侧缝」的预期结果。
- 紧凑模式仪表从 36pt 增大到 44pt，以容纳 12 段聚焦环刻度；卡片高度会相应略增。
- 弹窗截图为窗口级截图，系统箭头受桌面背景影响呈深色，截图后做了与 wash 融合的像素处理；设置窗口侧栏的 vibrancy 在窗口截图中呈灰色，实际显示随系统材质。浅色截图的 wash 浓淡会随系统动态壁纸和截图时段略有变化，不影响布局验收。
- 实时预览为轻量仿真视图，复用真实主题 token、票头装饰与聚焦环，但不请求真实用量数据。
- 进度条样式仅作用于菜单栏弹窗内的用量条；设置页凭证列表的紧凑用量条保持原样，菜单栏图标与更新进度不受影响。
- 新安装默认值：跟随系统 / 默认配色 / 聚焦环 / 纯色 / 刻度；升级用户缺少新键时保持票券 / 线条旧外观，已有选择不变。相关默认值与迁移测试共 829 个，全部通过。
- 线条进度条保持原有 3pt 高度与端头；刻度条使用 8pt 最小高度（3pt 下无法保留清晰段距），因此切到刻度时完整模式卡片会略增高。
- 原「外观与显示」与卡片显示相关测试断言已按需求改为「通用页不再包含、主题页包含」；测试数量 825，全部通过。
- 未修改 Android、菜单栏图标与通知逻辑。

## 手动切换步骤

1. 启动 `~/Applications/MyToken-Debug.app`，点击菜单栏 MyToken 图标打开弹窗（全新安装默认聚焦环 + 纯色 + 刻度）。
2. 点击弹窗右上角齿轮 → 设置 → 侧栏「主题」。
3. 在左侧切换外观、点击配色色圈、选择环样式、切换进度条样式（线条 / 刻度）或票头装饰；右侧实时预览会立即更新。
4. 关闭设置后重新打开弹窗即可看到同样的新皮肤；完整模式卡片、简洁/旧版紧凑行等所有进度条会一起切换。
5. 如需验证持久化：退出并重新启动 App，或在「通用 → 配置备份」导出/导入配置，主题字段会一并保留。
