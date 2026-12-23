# AGENTS.md

MyToken 是一个 macOS 菜单栏用量监控工具，用于查看多个大模型供应商的用量、余额、剩余额度和重置时间。

## Setup commands

- Install deps: `brew install xcodegen`；扩展与官网使用 Node 22 + pnpm 12（`cd extension && pnpm install --frozen-lockfile`，`cd website && pnpm install --frozen-lockfile`）
- Generate project: `xcodegen generate`
- Build: `scripts/build-dmg.sh`
- Test: `scripts/test.sh`
- Lint: macOS 暂未配置 SwiftLint；扩展与官网用 `pnpm lint`（TypeScript `tsc --noEmit`）

## Project layout

- `RoutinUsage/` — macOS 应用 Swift 源码，按 App、Models、Views、Providers 等领域组织
- `RoutinUsageWidget/` — WidgetKit 小组件
- `RoutinUsageTests/` — macOS 单元测试
- `android/` — Android 客户端（Kotlin 多模块，`./gradlew test`）
- `extension/` — Chrome 扩展（Manifest V3，TypeScript + React 18 + Vite；`src/` 按 background/domain/providers/options/popup/storage/ui 分层，`tests/` 为 Vitest 单元/契约与 Playwright e2e，`scripts/` 含 manifest 红线校验 `finalize-dist.mjs` 与打包脚本）
- `docker/` — Docker 后端（Go）、Web 前端（React）与共享响应夹具 `docker/backend/testdata/provider-responses/`
- `shared/` — 跨端契约：`provider-contracts/`、`transfer-schema/`、`backup-schema/`（ConfigurationBackupV1）、`currency-contracts/currency-format-v1.json`、`widget-contracts/` 与样例；`fixtures/usage/` 仅为指向 `docker/backend/testdata/provider-responses/` 的说明
- 验证脚本（零依赖）：`node shared/transfer-schema/validate.mjs`、`node shared/backup-schema/validate.mjs`、`node shared/currency-contracts/validate.mjs`
- `website/` — 官网（React 19 + Vite 6 + Tailwind 4；`pnpm check:providers` 校验供应商矩阵与 `shared/provider-contracts` 一致）
- `scripts/` — 测试、DMG 构建和 Xcode 版本校验脚本
- `docs/` — 首次运行说明、`docs/extension.md`、Android 文档、品牌资源与界面截图
- `docs/provider-integration-spec.md` — 多端供应商接入与显示规范：接入新供应商或修改供应商显示前必读（决策树、联动面、指标契约与两套显示逻辑「套餐/余额模式」都在其中，新供应商按其模板归类施工）
- `project.yml` — XcodeGen 工程配置
- `.github/workflows/` — CI 测试、打包和发布工作流（`ci.yml`、`android-ci.yml`、`extension-ci.yml`、`website-ci.yml`、`docker-ci.yml`、`release-macos.yml`、`release-android.yml`、`release-extension.yml`、`docker-publish.yml`）

## Code style

- 使用 Swift 5 与 SwiftUI/AppKit，部署目标为 macOS 14.0。
- 扩展与官网使用 TypeScript，扩展现有 MV3 / React 组件与 `domain/` 纯函数分层，不要在后台或日志中输出明文凭证。
- 遵循现有文件的命名和按功能分层方式；保持 UI、服务、模型和持久化职责分离。
- 工程由 `project.yml` 生成；修改工程结构时同步更新该文件，再运行 `xcodegen generate`。
- 不要在日志、测试夹具或提交内容中暴露 API Key、Cookie、Token 等凭证材料。

## Testing instructions

- 单元测试：`scripts/test.sh`；脚本会生成工程、禁用签名并在隔离用户目录运行 macOS 测试。
- 直接测试：`xcodegen generate && xcodebuild test -project RoutinUsage.xcodeproj -scheme RoutinUsage`
- 扩展：`cd extension && pnpm lint && pnpm test && pnpm build`；e2e 用 `pnpm e2e`（先 `pnpm exec playwright install chromium`，本地与 `extension-ci.yml` 的 e2e job 均会执行）。
- 官网：`cd website && pnpm lint && pnpm check:providers && pnpm build`。
- Docker：`cd docker/backend && go vet ./... && go test -race ./...`；`cd docker/web && pnpm lint && pnpm test && pnpm build`。
- Android：`cd android && ./gradlew test`（CI 另跑 lint / assemble 验证）。
- 新增行为应在对应端的测试目录添加或更新测试（macOS `RoutinUsageTests/`、扩展 `extension/tests/`、Android `android/**/src/test`、Docker 后端/前端、官网一致性检查）；提交前确保 CI 使用的 Xcode 26.3 与 macOS 26 SDK 校验通过，workflow YAML 可被解析。

## PR & commit conventions

- 从 `master` 分支创建分支；不要直接推送到默认分支。
- 提交信息使用 Conventional Commits（如 `feat:`、`fix:`、`docs:`、`refactor:`）。
- Pull Request 应在 CI 测试和 DMG 构建通过后提交。

## Security

- 永远不要提交密钥、Token、Cookie 或本地用户配置；macOS 凭证保存在用户本地应用私有存储，Android 由 Keystore 加密，扩展只存 `chrome.storage.local` 的加密 envelope（不写 `storage.sync`）。
- 扩展的完整备份为含明文密钥的 JSON，脱敏备份不可导入；导出 / 导入失败时跳过并告警，不要在日志或错误文案中回显密钥。
- 扩展的 `onMessage` 只接受本扩展发送方（`sender.id === chrome.runtime.id`），`finalize-dist.mjs` 拒绝 `externally_connectable`、`web_accessible_resources`、非白名单权限与放宽的 CSP。
- 提交问题和诊断日志必须保持脱敏；不要记录网页登录内容或会话信息。
- 项目当前未声明开源许可证，未经维护者许可不要再发布代码或构建产物。
