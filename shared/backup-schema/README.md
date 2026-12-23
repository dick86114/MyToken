# ConfigurationBackupV1 共享 schema 与样例

本目录是跨端 `ConfigurationBackupV1` 的 machine-readable 契约，避免 macOS、扩展与 Docker 后端各自维护隐式字段。

- `configuration-backup-v1.json`：JSON Schema 子集（draft 2020-12）描述顶层 `schemaVersion`、`exportedAt`、`settings` 与 `credentials`；`$defs` 定义菜单栏颜色规则、阈值、显示顺序、告警规则、快捷键、凭证及 metadata 白名单。
- `../fixtures/backup/full.json`：完整明文备份样例（模拟密钥非空）。
- `../fixtures/backup/masked.json`：脱敏备份样例（`secret` 全为空串，仅用于核对，不可导入）。
- `../fixtures/backup/metadata.json`：仅含 metadata 的导入样例（覆盖全部 9 个 metadata 白名单键与 12 家 providerId）。
- `validate.mjs`：零依赖校验脚本，自检 schema 并校验 3 份样例，同时校验 metadata 键与 `shared/transfer-schema/transfer-schema-v1.json`、providerId / credentialKind 枚举一致。

## 约定

- `providerID` 枚举必须与 `shared/transfer-schema/transfer-schema-v1.json` 一致（12 家）。
- `credential.metadata` 只允许 `baseURL`、`userID`、`region`、`planType`、`usageKind`、`websiteURL`、`balanceWarningThreshold`、`workspaceId`、`accessKeyID`；新增键需同时更新本 schema、transfer schema、各端 allowlist 与样例。
- `usageCardDensity` 取值 `minimal` / `compact` / `full`（batch1 起 macOS 支持 `minimal`），Docker 后端 `transfer.ValidDensities` 与扩展/Web 表单同步。
- `volcengine` 的 `planType` 缺省为 `agent`，保留 `coding` 选项。
- 脱敏备份（`masked.json`）不满足导入必填 `secret` 非空约束，导入端必须拒绝或跳过空密钥条目并提示。

## 验证

```bash
node shared/backup-schema/validate.mjs
node shared/transfer-schema/validate.mjs
```

各端测试（macOS `RoutinUsageTests/ConfigurationBackupSchemaTests.swift`、扩展 `extension/tests/domain/backup-schema.test.ts`、Go `docker/backend/internal/transfer/backup_schema_test.go`）会读取本 schema 与样例并做结构/枚举校验。
