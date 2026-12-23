# shared/fixtures/usage

本目录此前的 4 个 `*-usage.json` / `*-balance.json` 是 `TransferPackageV1` 形状的空壳样例，
并不包含任何供应商的上游响应，容易与真实夹具混淆，已在本轮（SHR-02）清理。

**canonical 供应商响应夹具**：`docker/backend/testdata/provider-responses/*.json`（覆盖 12 家供应商，
真实响应结构，Docker 后端黄金测试与 Chrome 扩展适配器契约测试共同读取；详见该目录 `README.md`）。
**迁移包契约**：`shared/transfer-schema/transfer-schema-v1.json` 与
`shared/transfer-schema/sample-transfer-package.json`（最小合法样例）。
**配置备份契约与样例**：`shared/backup-schema/configuration-backup-v1.json` 与
`shared/fixtures/backup/`。

修改供应商响应夹具时请直接更新 `docker/backend/testdata/provider-responses/`，不要在此目录新增空壳文件。
