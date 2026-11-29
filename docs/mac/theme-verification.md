# macOS 主题实现验收

- 功能提交：`0beb23bb feat(theme): 新增 macOS 主题设置与弹窗换肤`
- 分支：`dick86114/feat-macos-theme`（未推送）
- Debug 构建：`CODE_SIGNING_ALLOWED=NO` + ad-hoc 签名，已覆盖安装到 `~/Applications/MyToken-Debug.app` 并启动
- 验证：`xcodebuild ... Debug build` 通过；`scripts/test.sh` 全量 **817 个测试，0 失败**

## 实现范围

- 设置侧栏新增「主题」独立页：外观（跟随系统 / 浅色 / 深色）、7 套配色（一行三列色圈）、环样式（聚焦环 / 进度环）、票头装饰（一行两列缩略图）。
- 从「通用」页移除原「外观与显示」整组（含外观方案与卡片显示），其余设置未改动。
- 菜单栏弹窗：整条主题 wash 渐变（顶部实色 → 底部中性），底色 80% 不透明 + `.regularMaterial` 模糊；票头不再单独铺底色。
- 卡片主体保持中性；低用量环 / 进度条跟随主题 accent，提醒仍为琥珀、紧急仍为红，状态点仍为绿 / 黄 / 红。
- 装饰只绘制在票头内容后方：
  - 票券：竖向齿孔虚线 + 右下角同心弧
  - 极光：右上柔光 + 顶部高光 + 左下回光
  - 几何切面：切面多边形 + 线框角标
  - 脉动波纹：底部波纹 + 坐标点
- 聚焦环按 Android `UsageRing.kt` 的 12 段 270° 几何实现，点亮段数 `round(percent / 100 * 12)`，未点亮刻度为主题 accent 42% 叠卡片色；进度环沿用现有圆环。
- 主题、环样式、装饰写入 `UserDefaults`（`themeFamily` / `ringStyle` / `headerDecoration`），默认值分别为默认配色、聚焦环、票券；已纳入配置备份，旧备份缺字段时自动回落默认。
- 菜单栏图标、通知、凭证管理和 Android 端均未改动。

## 主要改动文件

- `RoutinUsage/Models/AppTheme.swift`（新增）：7 套主题的深浅 token、环样式与装饰枚举、聚焦环几何常量。
- `RoutinUsage/Views/PopoverTheme.swift`（新增）：主题环境注入、弹窗 wash 背景、票头装饰绘制。
- `RoutinUsage/Views/FocusRingGauge.swift`（新增）：12 段聚焦环绘制。
- `RoutinUsage/Views/Settings/ThemeSettingsView.swift`（新增）：主题设置页与配色 / 环样式 / 装饰选择器。
- `RoutinUsage/Models/AppSettings.swift`：主题偏好持久化、默认值与备份接入。
- `RoutinUsage/Configuration/ConfigurationBackup.swift`：备份字段与旧备份兼容解码。
- `RoutinUsage/Views/UsagePopoverView.swift`：固定票头 + 装饰、主题背景、主题化票头文字与控件。
- `RoutinUsage/Views/CompactUsageCardViews.swift`：聚焦环 / 进度环切换、主题强调色与未点亮刻度。
- `RoutinUsage/Views/UsageMetricPresentation.swift`、`ProviderFilterMenu.swift`、`UsageCardDensitySegmentedControl.swift`：主题强调色与票头控件换肤。
- `RoutinUsage/Views/Settings/SettingsWindowView.swift`、`GeneralSettingsView.swift`：新增主题分类、移除原外观与卡片显示设置。
- `RoutinUsageTests/AppThemeTests.swift`、`ThemeSettingsViewTests.swift`（新增）及既有设置测试同步更新。
- `project.yml`：测试资源同步新增主题源码文件。

## 验收截图

目录：`docs/mac/screenshots/`

- 弹窗明暗：`popover-light.png`、`popover-dark.png`
- 7 套配色：`theme-default.png`、`theme-amber.png`、`theme-obsidian.png`、`theme-fjord.png`、`theme-celadon.png`、`theme-sand.png`、`theme-iris.png`
- 5 种装饰：`decoration-none.png`、`decoration-guilloche.png`、`decoration-aurora.png`、`decoration-facet.png`、`decoration-contour.png`
- 2 种环样式：`ring-focus.png`、`ring-progress.png`
- 主题设置页：`settings-theme.png`、`settings-theme-options.png`

截图使用 Debug 构建与脱敏后的示例账户名；余额等数值来自本机调试缓存，验收后已恢复原始调试偏好并删除临时备份。

## 验收说明与已知取舍

- 紧凑模式仪表从 36pt 增大到 44pt，以容纳 12 段聚焦环刻度；卡片高度会相应略增。
- 弹窗截图为窗口级截图，系统箭头受桌面背景影响呈深色，截图后做了与 wash 融合的像素处理；设置窗口侧栏的 vibrancy 在窗口截图中呈灰色，实际显示随系统材质。
- 原「外观与显示」与卡片显示相关测试断言已按需求改为「通用页不再包含、主题页包含」；测试数量 817，全部通过。
- 未修改 Android、菜单栏图标与通知逻辑。

## 手动切换步骤

1. 启动 `~/Applications/MyToken-Debug.app`，点击菜单栏 MyToken 图标打开弹窗（默认聚焦环 + 票券）。
2. 点击弹窗右上角齿轮 → 设置 → 侧栏「主题」。
3. 在「外观」切换跟随系统 / 浅色 / 深色；在「主题配色」点击任意色圈；在「环样式」选择聚焦环或进度环；在「票头装饰」选择五种装饰之一。
4. 选择立即写入偏好；关闭设置后重新打开弹窗即可看到新皮肤。
5. 如需验证持久化：退出并重新启动 App，或在「通用 → 配置备份」导出/导入配置，主题字段会一并保留。
