# Provider response fixtures

These fixtures are the cross-platform golden samples for the eight provider
adapters. Each file contains one or more cases:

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
- The pre-existing `shared/fixtures/usage/*.json` files are
  `ConfigurationBackupV1` samples, not upstream responses.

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
