# MyToken

**把多个大模型服务的用量、余额和重置时间，收进 macOS 菜单栏。**

不用来回登录各家控制台。MyToken 在本机读取你保存的 API Key，定时请求各供应商接口，
把格式各异的返回统一成「已用 / 总量 / 剩余 / 重置时间」，在菜单栏常驻显示。
另有一款 Android 伴侣应用，可通过局域网扫码把 Mac 上的配置加密迁移到手机。

<p align="center">
  <img src="docs/screenshots/popover-light.png" width="420" alt="MyToken 用量弹窗浅色液态玻璃">
  <img src="docs/screenshots/popover-dark.png" width="420" alt="MyToken 用量弹窗深色液态玻璃">
</p>

<p align="center">
  <sub>macOS 6.3.2 实际界面；截图使用演示账户与模拟数据，液态玻璃会取样桌面壁纸。</sub>
</p>

<p align="center">
  <img src="docs/screenshots/theme-settings-light.png" width="900" alt="MyToken 主题设置页：7 套配色一行、5 种材质一行与实时预览">
</p>

<p align="center">
  <sub>主题设置：7 套配色一行、5 种材质一行，右侧实时预览随选项即时更新。</sub>
</p>

## 特性

### 菜单栏常驻
- 最多同时显示 5 个凭证，每个显示供应商短码与竖向进度条，或百分比。
- 菜单栏指标统一使用模板色；当用量从正常跨入告警区间时，自动切换一次数字样式，之后保持用户选择的样式。
- 进度、余额、状态三类语义分开处理，只有余额接口的供应商不会被伪造出百分比。
- 左键打开用量弹窗，右键打开应用菜单：设置、检查更新、导出诊断日志、提交问题、退出。

### 用量弹窗
- 简洁 / 完整两种信息密度，一键切换；供应商筛选与账户状态摘要固定在顶部。
- 供应商 Logo、环形用量图（2 项横排、3 项竖排）、余额大金额与充足 / 偏低 / 不足徽章。
- 占用较高时直接显示剩余时间，刷新中卡片边框播放流星动效。
- 刷新失败在头像右上角标红，点开看原因并单独重试，其余凭证不受影响。
- 深浅色主题自适应；弹窗底面可选纯色、棉纸、拉丝铝、液态玻璃、纸张褶皱五种材质。

### 主题系统
- 7 套配色 × 浅色 / 深色：默认、经典琥珀、曜石钛灰、峡湾雾蓝、松烟青瓷、燕麦暖砂、暮雾丁香。
- 环样式可选 12 段聚焦环或连续进度环；用量进度条可选连续线条或 12 格刻度。
- 液态玻璃按桌面壁纸取样，叠加轻模糊、主题染色与圆角折射；换壁纸后自动更新底图。
- 设置页右侧提供实时预览；主题、环样式、进度条与材质写入本地偏好并纳入配置备份。

### 多凭证与多供应商
- 按供应商分组管理多个独立凭证，逐个启用、停用、编辑、连接测试、复制和排序。
- 支持 Bearer Token、独立 API Key、AccessKey ID / SecretAccessKey 三种凭证形态。
- 凭证字段按供应商动态生成，包含区域、自建接口地址、用户 ID 等。

### 自动化与提醒
- 自动刷新间隔 1 / 5 / 15 / 30 分钟可选；登录时自动启动。
- 按指标维度设置提醒阈值，全局默认告警线 80% 与 95%，同一刷新周期内不重复打扰。
- 桌面小组件：单凭证组件与总览组件，可选指标与显示样式。
- macOS 从 GitHub Release 检查更新，支持直连或 CDN 加速源；下载后按 GitHub Release 元数据校验 SHA-256（asset 摘要或同版本 `SHA256SUMS.txt`），校验通过才安装并重启。
- Android 应用内更新优先读取 latest.json 并校验 SHA-256，清单缺失时回退 GitHub API 与 releases.atom。

### Android 伴侣
- 首页用量卡片、凭证列表与编辑器、卡片详情、设置和单凭证桌面小组件。
- 列表 / 网格两种密度，6 套主题配色、5 种报告票头装饰，浅色 / 深色 / 跟随系统外观。
- 大屏自动切换三栏布局；应用图标可选原版、琥珀、瓷白三套。
- WorkManager 调度后台刷新，用量提醒与凭证失效提醒在本地评估。
- 从 Mac 扫码迁移凭证：局域网直连、端到端加密、单次会话、用完即毁；也可手动添加。

### 迁移与诊断
- 一键把凭证迁移到 Android：二维码不含明文凭证，导入前展示供应商与凭证摘要。
- 日志统一脱敏，可导出诊断日志，或生成预填的 GitHub Issue 草稿。

## 支持的供应商

| 供应商 | 凭证 | 展示内容 |
| --- | --- | --- |
| Routin | plan Key | 5 小时与每周用量、Token 包、订阅周期与重置时间 |
| DeepSeek | API Key | 账户余额、赠金余额、充值余额、账户可用状态 |
| 智谱 GLM Coding Plan | API Key | 5 小时与每周用量、模型调用量、MCP 调用量 |
| 火山方舟 | AccessKey ID + SecretAccessKey（可选区域） | Personal Agent Plan / Coding Plan 的 5 小时、周、月用量与重置时间 |
| New API | 接口地址 + 用户 ID + 访问令牌 | 账户额度、已用与剩余、Token 消耗、消费金额、RPM / TPM、累计请求 |
| Command Code | API Key | 余额、额度窗口与重置时间 |
| 小米 MiMo | API Key | `sk-` 读按量余额与近 31 天用量；`tp-` 读 Token Plan Credits 与周期 |
| OpenCode Go / Go Plus | Console service account Key | 账户级订阅用量与重置时间 |

指标语义按供应商能力声明，Token、货币、请求次数和账户状态不会被混成同一种单位。

New API 自建接口地址仅支持 `http://` 或 `https://`；填写 `http://` 时界面会显示明文警告，新增凭证或把地址改为另一个 `http://` 地址时保存前需要用户确认。已有 `http://` 凭证继续有效。

## 安装

### macOS

1. 从 [Releases](https://github.com/dick86114/MyToken/releases) 下载 `MyToken.dmg` 或带版本与架构后缀的安装包。
2. 打开 DMG，把 `MyToken` 拖入「应用程序」。
3. 启动后在设置里添加凭证，再到「主题」调整配色、环样式、进度条与弹窗材质。

要求 macOS 14.0 或更高版本。首次运行未签名版本时，macOS 可能拦截，
请到「系统设置 → 隐私与安全性」选择「仍要打开」。

### Android

Android 客户端要求 **Android 10（API 29）及以上**。

1. 从 [Releases](https://github.com/dick86114/MyToken/releases) 下载 `MyToken-<版本>-android.apk`。
   想尝鲜可以装 `-android-preview.<n>.apk` 预览版（不参与应用内更新）。
2. 安装后打开应用，在 Mac 端「设置 → 迁移到 Android」生成二维码，用手机扫码接收凭证。
3. 也可以跳过迁移，在凭证抽屉里手动添加单个供应商；再到主题设置选择配色、报告装饰与应用图标。

<p align="center">
  <img src="docs/screenshots/android-home-light.png" width="300" alt="Android 首页浅色主题">
  <img src="docs/screenshots/android-home-dark.png" width="300" alt="Android 首页深色主题">
</p>
<p align="center">
  <img src="docs/screenshots/android-theme-light.png" width="300" alt="Android 主题设置页">
  <img src="docs/screenshots/android-icons-light.png" width="300" alt="Android 应用图标：原版、琥珀、瓷白">
</p>
<p align="center">
  <sub>Android 截图使用演示凭证与模拟数据；首页为当前列表布局，主题与图标为 6.3.2 模拟器截图。</sub>
</p>

Android 端覆盖首页用量面板、凭证列表与编辑器、卡片详情、设置和单凭证桌面小组件，
支持 6 套主题配色、5 种报告装饰、列表 / 网格密度、深浅色主题与 8 家供应商。
图文操作说明见 [`docs/android/使用手册.md`](docs/android/使用手册.md)，
构建与模块结构见 [`docs/android/README.md`](docs/android/README.md)。

## 使用

- **左键**点击菜单栏图标：打开用量弹窗。
- **右键**点击菜单栏图标：设置、检查更新、导出诊断日志、提交问题、退出 MyToken。
- 弹窗右上角齿轮：打开独立设置窗口，包含凭证管理、菜单栏管理、主题、通用、帮助与更新五个分栏。

凭证配置和密钥只保存在当前用户的本地存储中，不进入应用包，也不会提交到仓库。

## 隐私与安全

- 没有云端账号，不上传凭证，不做第三方遥测。
- 所有请求只发往你配置的供应商接口地址。
- 诊断日志、错误提示和 Issue 草稿都会脱敏，不包含完整密钥或请求头。
- Android 端密钥由 Android Keystore 加密，且排除在系统备份之外。
- 迁移过程密钥仅以密文经局域网点对点传输，二维码不含明文凭证。
- 卸载应用不会自动删除本地配置；如需彻底清除，请先在设置中删除所有凭证。

日志位置：`~/Library/Logs/MyToken/app.log`

## 技术栈

- **macOS**：Swift 5 + SwiftUI / AppKit，部署目标 macOS 14.0，XcodeGen 管理工程。
- **Android**：Kotlin 多模块（`core`、`data`、`domain`、`provider`、`feature-*`）。
- **共享契约**：`shared/` 存放迁移 schema、供应商能力矩阵和各供应商响应 fixture，两端共用同一份事实。

统一指标模型把「怎么显示」（进度 / 余额 / 状态 / 数值）和「是什么」（已用 / 剩余 / 余额）
分开，因此新增供应商只需实现一个 `UsageProvider`，不必改动视图层。

```
RoutinUsage/        macOS 应用源码
RoutinUsageWidget/  WidgetKit 小组件
RoutinUsageTests/   macOS 单元测试
android/            Android 客户端
shared/             跨端 schema、能力契约与 fixture
scripts/            测试、DMG 构建、Xcode 版本校验
docs/               首次运行说明、Android 文档与界面截图
website/            官网
```

## 本地开发

需要 Xcode 26 或更高版本、macOS 26 SDK 或更高版本，以及 XcodeGen：

```bash
brew install xcodegen
xcodegen generate
```

运行测试：

```bash
scripts/test.sh
```

构建未签名 DMG：

```bash
scripts/build-dmg.sh
```

产物位于 `build/dist/MyToken.dmg`，构建脚本会先校验 Xcode 与 SDK 版本。

Android：

```bash
cd android
./gradlew test                 # 全模块 JVM 单元测试
./gradlew :app:assembleDebug   # 构建 Debug APK
```

## CI 与发布

- `ci.yml`：push 与 PR 触发，使用 Xcode 26.3 跑完整测试并上传 DMG 产物。
- `android-ci.yml`：`android/` 变更时触发，跑全模块 JVM 测试并编译 instrumented 测试。
- `docker-ci.yml`：`docker/backend/**`、`docker/web/**`、`shared/**` 或相关 workflow
  变更时触发，运行 Go `go vet` + `go test -race` 与 Web `pnpm lint` / `pnpm test` /
  `pnpm build`；`docker-publish.yml` 构建与合并镜像前依赖同一测试门禁。
- `release-macos.yml` / `release-android.yml`：手动触发，填写版本号与发布说明，
  自动创建标签、生成 GitHub Release 并上传构建产物。
- `release-android.yml` 提供 `stable` / `preview` 两个发布通道：`preview` 以独立
  `android-preview-X-N` 标签发布 GitHub prerelease，不进入应用内更新；测试通过后
  再用同一版本号选择 `stable` 发布正式版。

## 贡献

欢迎提交 Issue 和 Pull Request。请从 `master` 创建分支，提交信息使用
[Conventional Commits](https://www.conventionalcommits.org/)（如 `feat:`、`fix:`、`docs:`），
并确保 CI 通过。

新增行为请在 `RoutinUsageTests/` 补充对应测试；不要在日志、测试夹具或提交内容中放入真实 API Key。

## 许可证

本仓库目前未声明开源许可证。未经项目维护者许可，请不要再发布代码或构建产物。
