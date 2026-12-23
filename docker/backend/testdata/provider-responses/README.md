# Provider response fixtures

These fixtures are the canonical (12 providers) upstream response golden
samples for all MyToken clients: the Docker provider adapters
(`docker/backend/internal/providers`) and the Chrome extension adapter contract
tests (`extension/tests/providers/provider-fixtures.test.ts`) read them
directly. They live under `testdata/` so the Phase 1 hard constraint (all new
code and test assets inside `docker/`) holds; the shared cross-platform
contracts remain `shared/provider-contracts/` (capabilities),
`shared/transfer-schema/` (transfer package) and `shared/backup-schema/`
(ConfigurationBackupV1). `shared/fixtures/usage/` is a pointer README only.
Each file contains one or more cases:

```json
{
  "schemaVersion": 1,
  "providerId": "deepseek",
  "cases": [
    {
      "name": "balance",
      "credential": {
        "credentialKind": "apiKey",
        "secret": "sk-test-...",
        "metadata": {}
      },
      "responses": [
        {
          "method": "GET",
          "path": "/user/balance",
          "status": 200,
          "body": {}
        }
      ],
      "expected": {
        "kind": "periodic",
        "planName": "API 余额",
        "metrics": []
      }
    }
  ]
}
```

- `responses[].path` is matched without the query string; adapters append
  timestamps and pagination parameters.
- `${BASE_URL}` in credential metadata is replaced by the test server URL.
- `expected` mirrors the normalized Docker snapshot fields. Metrics use the
  locked REST shape (`id`, `label`, `semantic`, `usedPercent`, `balanceValue`,
  `value`, `currency`, `resetAt`); omitted numeric fields must stay `nil`, never
  zero.
- Secrets in fixtures are obvious dummies. No real credentials belong here.
- `shared/fixtures/usage/` is a pointer README to this canonical directory; its
  former `TransferPackageV1` shell samples were removed (a minimal valid
  package now lives at `shared/transfer-schema/sample-transfer-package.json`).

## Coverage

| Provider | File | Cases |
| --- | --- | --- |
| routin | `routin.json` | periodic, tokenPack |
| deepseek | `deepseek.json` | balance |
| glm | `glm.json` | coding plan |
| volcengine | `volcengine.json` | coding plan (HMAC signed) |
| newAPI | `newapi.json` | self-hosted instance |
| commandCode | `commandcode.json` | Go subscription |
| xiaomi | `xiaomi.json` | API (`sk-`), Token Plan (`tp-`) |
| opencode | `opencode.json` | Go subscription |
| stepfun | `stepfun.json` | API prepaid/postpaid, Step Plan monthly, bonus bucket |
| minimax | `minimax.json` | M Plan dual window (no five-hour tier), Admin balance CNY/USD owed |
| opendesign | `opendesign.json` | Coding Plan dual windows (USD), 7d-only tier, period fallback, ineligible |
| grsai | `grsai.json` | type 0/1 keys, zero/exhausted/warning health, invalid key, business/HTTP/parse errors |
