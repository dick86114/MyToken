# MyToken

**把多个大模型服务的用量、余额和重置时间，收进 macOS 菜单栏。**

不用来回登录各家控制台。MyToken 在本机读取你保存的 API Key，定时请求各供应商接口，
把格式各异的返回统一成「已用 / 总量 / 剩余 / 重置时间」，在菜单栏常驻显示。
另有一款 Android 伴侣应用，可通过局域网扫码把 Mac 上的配置加密迁移到手机；
以及一款 Chrome 扩展，支持单机直连与 Docker 伴侣双模式，在浏览器里查看同一套用量语义。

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
- 菜单栏指标统一使用模板色；所选进度指标达到「自动切换阈值」即自动切换为百分比样式，回落到滞回线下方再恢复进度条；改阈值/指标或启动恢复缓存时按当前值即时归一化，手动选样式后不自动改动，也可在菜单栏管理切回「自动（按阈值切换）」。
- 进度、余额、状态三类语义分开处理，只有余额接口的供应商不会被伪造出百分比。
- 左键打开用量弹窗，右键打开应用菜单：设置、检查更新、导出诊断日志、提交问题、退出。

### 用量弹窗
- 极简 / 简洁 / 完整三档信息密度，一键切换；供应商筛选与账户状态摘要固定在顶部。
- 极简档为单行卡：左侧 Logo + 别名，右侧进度列顶行以周期图标（5h 时钟 / 周自绘 7 日历 / 月日历 / 加油火焰）+ 百分比左簇与去「剩」的剩余时间展示，下方 12 段进度条（进度区总宽随当前弹窗可见凭证列表的最长别名自适应：别名列宽 `M = clamp(ceil(maxAliasWidth + 1), 48, MAX_ALIAS(K))`，`MAX_ALIAS(K) = 355 − progressMin(K)`，K 为可见列表内进度列数最大值，progressMin(3/2/1) = 272/240/200 → M 上限 83/115/155；所有进度卡别名列统一封顶到 M，进度区左缘统一在 x = 45 + M、宽 remaining = 355 − M、列距 10pt、右侧 12pt 安全边距，n 列各 `(remaining − 10×(n−1)) / n`（如短别名列表 M=48 → 组宽 307、x=93；触上限 M=83 时即现状 272/131/84、x=128）；纯余额 / 纯数值 / 空列表回退现状常数；别名列宽按 4 字下限 48pt 夹取，超长别名沿用 0.78 缩字 + 尾截断并悬停 `.help` 给出完整别名；别名自然宽缓存测量、仅随可见列表别名变化重算，无过渡动画）；余额/积分型总额在卡片内容区水平居中，充值/赠金等构成小字贴内容区右下角并整体右对齐，保持 32pt 单行（总额与构成在水平方向恒留净距、绝不重叠；构成过宽时先缩字再尾截断，悬停 `.help` 给出完整构成；余额态别名可用宽受居中总额约束、长别名缩字 / 截断不与总额重叠；大额余额时总额自动缩字 / 截断仍居中）。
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
- 按指标维度设置提醒阈值，全局默认告警线 80% 与 95%，同一刷新周期内不重复打扰；超额 / 预警通知带「知道了」按钮，点击后该凭证该指标本周期内不再提醒，通知标题统一为「MyToken 用量预警」，可在凭证提醒设置里查看已确认窗口或「恢复提醒」。
- 桌面小组件：单凭证组件与总览组件，可选指标与显示样式。
- macOS 从 GitHub 官方直连检查更新（无 CDN 镜像），优先阿里云分发源，失败自动回退 GitHub 官方直连；下载后按 GitHub Release 元数据校验 SHA-256（asset 摘要或同版本 `SHA256SUMS.txt`），校验通过才安装并重启。
- Android 应用内更新优先读取 latest.json 并校验 SHA-256，清单缺失时回退 GitHub API 与 releases.atom。
- macOS「自动更新」开关默认开启：发现新版本即自动后台下载暂存（不自动安装），弹窗顶部出现「重启并更新」提示条，点击后用已暂存安装包替换并重启；关闭开关恢复手动下载安装流程。
- 应用内更新日志与历史版本（macOS / Android stable 通道）优先读取分发源 `history.json`，失败自动回退 GitHub 链路。

### Android 伴侣
- 首页用量卡片、凭证列表与编辑器、卡片详情、设置和「MyToken 凭证」「MyToken 总览」两款桌面小组件。
- 首页「极简 / 简洁 / 完整」三档显示密度：极简为单行卡，左侧 Logo（点按即刷新）+ 别名，右侧进度区占满可用宽度（1 / 2 / 3 个周期等分铺满），每列顶行以周期图标（5h 时钟 / 周「7」日历页 / 月日历 / 加油火焰）+ 百分比左簇与去「剩」的剩余时间展示，下方 12 段进度条；别名列宽按当前可见列表最长别名自适应（`M = clamp(ceil(最长别名宽 + 1dp), 48dp, MAX_ALIAS(K))`，K=3/2/1 上限 72/104/144dp，同屏进度卡统一左缘，纯余额 / 纯数值 / 4 列 / 空列表回退 72dp，余额卡别名槽取 `min(M, 余额可用左槽)`）；余额 / 积分卡总额居中、充值 / 赠金构成小字右下角居右；支持长按拖拽排序；6 套主题配色、5 种报告票头装饰，浅色 / 深色 / 跟随系统外观。
- 大屏自动切换三栏布局；应用图标可选原版、琥珀、瓷白三套。
- 已移除通用后台周期刷新；刷新入口保留打开应用、手动刷新与桌面小组件刷新（WorkManager 调度的 `WidgetRefreshScheduler` 自动周期任务与手动一次性任务）；用量提醒与凭证失效提醒仍在本地评估。
- 从 Mac 扫码迁移凭证：局域网直连、端到端加密、单次会话、用完即毁；也可手动添加。

### Chrome 扩展
- Manifest V3（Chrome / Edge / Arc / Brave），单机直连与 Docker 伴侣双模式，共用 12 家供应商能力矩阵。
- 弹窗卡片按指标形态渲染进度环 / 余额条与账户状态；设置页管理凭证、主题、工具栏图标与备份。
- 凭证密钥使用非导出 AES-256-GCM 密钥加密后存入 `chrome.storage.local`，从不写入 `storage.sync`。
- 支持导入、导出 Mac / Docker 备份，以及 Docker 服务端凭证双向同步。
- 手动刷新绕过 429 冷却（仍尊重停用与 401 自动暂停），卡片显示剩余冷却时间。

### 迁移与诊断
- 一键把凭证迁移到 Android：二维码不含明文凭证，导入前展示供应商与凭证摘要；二维码过期可重新获取，迁移成功后 Mac 端展示提示卡片。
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
| 阶跃星辰 | API Key（`api` / `plan` 计费） | API 按量余额（充值 / 赠金构成）或 Step Plan 本月额度、加油包与订阅状态 |
| MiniMax | 订阅 Key / Admin Key（两条独立凭证） | M Plan 的 5 小时与每周用量；按量余额及现金 / 代金券构成 |
| OpenDesign | Control Key（`vela_ctrl_`，可选 Workspace ID） | 5 小时与每周额度、USD 余额 |
| Grsai | API Key | 账户剩余积分、本 Key 剩余积分 |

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

Android 端覆盖首页用量面板、凭证列表与编辑器、卡片详情、设置和「MyToken 凭证」「MyToken 总览」两款桌面小组件，
支持 6 套主题配色、5 种报告装饰、「极简 / 简洁 / 完整」三档显示密度、深浅色主题与 12 家供应商。
图文操作说明见 [`docs/android/使用手册.md`](docs/android/使用手册.md)，
构建与模块结构见 [`docs/android/README.md`](docs/android/README.md)。

### Chrome 扩展

1. 从 [Releases](https://github.com/dick86114/MyToken/releases) 下载 `mytoken-chrome-v<版本>.zip` 并解压（解压后的文件夹根部应直接包含 `manifest.json`）。
2. 打开 `chrome://extensions`（Edge 为 `edge://extensions`），开启「开发者模式」，点击「加载已解压的扩展程序」并选择解压后的文件夹。
3. 打开扩展的弹窗与设置页，选择「单机直连」或「连接 Docker」，添加凭证或导入 Mac / Docker 备份。

安装时请求的权限仅用于本地存储、定时刷新、用量提醒、当前标签页匹配（activeTab）与主题观察（offscreen），
不会注入 `content_scripts`，也不声明 `externally_connectable` 或 `web_accessible_resources`。
供应商默认站点在安装时授予主机权限，StepFun 等按需站点以及自定义 Base URL 在保存 / 测连时通过
`chrome.permissions.request` 弹窗申请，用户可逐项拒绝。完整权限与安全说明见
[`docs/extension.md`](docs/extension.md)。

## 使用

- **左键**点击菜单栏图标：打开用量弹窗。
- **右键**点击菜单栏图标：设置、检查更新、导出诊断日志、提交问题、退出 MyToken。
- 弹窗右上角齿轮：打开独立设置窗口，包含凭证管理、菜单栏管理、主题、通用、帮助与更新、支持六个分栏。
- 赞赏入口：更新后重启自动弹出的「更新完成」弹窗右下角主按钮左侧显示深棕咖啡图标（杯口有动态上升热气，减少动态效果时为静态热气），点击打开赞赏二维码；「当前版本详情」沿用原按钮布局、不显示该入口；设置「支持」页提供微信赞赏二维码与在 GitHub 为 MyToken 点星入口。

凭证配置和密钥只保存在当前用户的本地存储中，不进入应用包，也不会提交到仓库。

## 隐私与安全

- 没有云端账号，不上传凭证，不做第三方遥测；匿名使用统计为可选项，macOS 与 Android 均默认关闭（opt-in），仅在你开启后上报安装与版本环境等匿名字段（installId 为随机 UUID，不含凭证、密钥或用量数据），可随时在设置中关闭；未开启时仅弹窗询问一次，拒绝后不再打扰。
- 所有请求只发往你配置的供应商接口地址；填写 `http://` 时界面会显示明文警告，保存前需要显式确认。
- 诊断日志、错误提示和 Issue 草稿都会脱敏，不包含完整密钥或请求头。
- Android 端密钥由 Android Keystore 加密，且排除在系统备份之外。
- Chrome 扩展端凭证密钥由非导出 AES-256-GCM 密钥加密，只存 `chrome.storage.local`，不写入 Google 账号同步；消息处理只接受本扩展内部发送方（校验 `sender.id`）。
- 扩展导出「完整备份」为含明文密钥的 JSON（仅应保存在可信位置），「脱敏备份」不含密钥、仅用于核对且不可导入；导入与导出遇到无法解密或密钥为空的凭证会跳过并明确告警，不会写空密钥或整包失败。
- 迁移过程密钥仅以密文经局域网点对点传输，二维码不含明文凭证。
- 卸载应用不会自动删除本地配置；如需彻底清除，请先在设置中删除所有凭证。

日志位置：`~/Library/Logs/MyToken/app.log`

## 技术栈

- **macOS**：Swift 5 + SwiftUI / AppKit，部署目标 macOS 14.0，XcodeGen 管理工程。
- **Android**：Kotlin 多模块（`core`、`data`、`domain`、`provider`、`feature-*`）。
- **Chrome 扩展**：TypeScript + React 18 + Vite 5，Manifest V3（`extension/`）。
- **Docker 后端 / Web**：Go + SQLite，前端 React + Vite（`docker/`）。
- **官网**：React 19 + Vite 6 + Tailwind CSS 4（`website/`）。
- **共享契约**：`shared/` 存放迁移与备份 schema（`transfer-schema/`、`backup-schema/` 及 `fixtures/backup/` 样例）、货币/紧凑格式契约（`currency-contracts/currency-format-v1.json`）、供应商能力矩阵（`provider-contracts/provider-capabilities.json`）与 Widget 用例契约；12 家供应商的真实响应 fixture 以 `docker/backend/testdata/provider-responses/` 为准，扩展、macOS、Android 与 Docker 测试共用同一份事实。

统一指标模型把「怎么显示」（进度 / 余额 / 状态 / 数值）和「是什么」（已用 / 剩余 / 余额）
分开，因此新增供应商只需实现一个 `UsageProvider`，不必改动视图层。

```
RoutinUsage/        macOS 应用源码
RoutinUsageWidget/  WidgetKit 小组件
RoutinUsageTests/   macOS 单元测试
android/            Android 客户端
extension/          Chrome 扩展（src、tests、构建与校验脚本）
docker/             Docker 后端、Web 前端与接口夹具
shared/             跨端 schema、能力契约与样例
website/            官网
scripts/            测试、DMG 构建、Xcode 版本校验
docs/               首次运行说明、扩展与 Android 文档、界面截图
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

Chrome 扩展（Node 22 + pnpm 12）：

```bash
cd extension
pnpm install --frozen-lockfile
pnpm lint                      # TypeScript 类型检查
pnpm test                      # Vitest 单元与契约测试
pnpm build                     # 构建并对 dist/ 执行 manifest 红线校验
pnpm e2e                       # 首次需先执行 pnpm exec playwright install chromium
```

Docker 与官网：

```bash
cd docker/backend && go vet ./... && go test -race ./...
cd docker/web && pnpm install --frozen-lockfile && pnpm lint && pnpm test && pnpm build
cd website && pnpm install --frozen-lockfile && pnpm lint && pnpm check:providers && pnpm build
```

## CI 与发布

- `ci.yml`：master push 与 PR（路径过滤覆盖 macOS / Android / 扩展 / Docker / shared / 脚本 / 文档）
  触发，使用 Xcode 26.3 跑完整测试并上传 DMG 产物；带并发组与超时限制。
- `android-ci.yml`：`android/` 变更时触发，跑全模块 JVM 测试并编译 instrumented 测试。
- `extension-ci.yml`：`extension/**`、`shared/**`、`docker/backend/testdata/**` 或相关 workflow
  变更时触发，运行扩展类型检查、单元/契约测试、构建、打包校验，以及独立 job 的 Playwright
  端到端测试（15 个用例，含真实扩展 service worker、offscreen、popup、options 与 zip 布局）。
- `website-ci.yml`：`website/**` 或 `shared/provider-contracts/**` 变更时触发，运行官网类型检查、
  供应商列表与共享契约一致性检查（`pnpm check:providers`）与构建。
- `docker-ci.yml`：`docker/backend/**`、`docker/web/**`、`shared/**` 或相关 workflow
  变更时触发，运行 Go `go vet` + `go test -race` 与 Web `pnpm lint` / `pnpm test` /
  `pnpm build`；`docker-publish.yml` 构建与合并镜像前依赖同一测试门禁。
- `release-macos.yml`：手动在 master 上触发，填写版本号与发布说明；先运行 `scripts/test.sh`
  与 `scripts/build-dmg.sh`，成功后才推送发版 commit 并创建标签与 Release，上传 DMG 与
  `SHA256SUMS.txt`。
- `release-android.yml`：手动在 master 上触发，填写版本号与发布说明，运行测试与 APK 构建后
  创建标签、生成 GitHub Release 并上传构建产物；提供 `stable` / `preview` 两个发布通道：
  `preview` 以独立 `android-preview-X-N` 标签发布 GitHub prerelease，不进入应用内更新；
  测试通过后再用同一版本号选择 `stable` 发布正式版。
- `release-extension.yml`：手动在 master 上触发或推送 `extension-v*` 标签，校验 SemVer、
  运行测试与构建后打包 zip 并发布 Chrome 扩展 Release。
- 以上 workflow 均声明最小权限并在并发组内运行；手动发布的 `release-macos.yml` /
  `release-android.yml` / `release-extension.yml` 仅允许从 `master` 触发（扩展标签推送除外），
  并在成功构建与测试后才写入版本 commit 或创建 Release。

## 贡献

欢迎提交 Issue 和 Pull Request。请从 `master` 创建分支，提交信息使用
[Conventional Commits](https://www.conventionalcommits.org/)（如 `feat:`、`fix:`、`docs:`），
并确保 CI 通过。

新增行为请在对应端补充测试：macOS 在 `RoutinUsageTests/`，Android 在 `android/**/src/test`，
扩展在 `extension/tests/`，Docker 后端 / Web 分别在 `docker/backend` 与 `docker/web`，官网在
`website/`（含共享供应商契约检查）。不要在日志、测试夹具或提交内容中放入真实 API Key。

## 许可证

本仓库目前未声明开源许可证。未经项目维护者许可，请不要再发布代码或构建产物。
