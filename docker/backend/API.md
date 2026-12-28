# MyToken Docker Backend · REST API, MCP & Metrics

Base URL: `http://<host>:8080`. All request and response bodies are JSON
(`application/json; charset=utf-8`) unless stated otherwise. Every response sets
`X-Content-Type-Options: nosniff`. Timestamps are Unix seconds. Secrets are never
returned in plaintext; only `keySuffix` and `maskedSecret` are exposed.

This document is the contract implemented by `docker/backend`. It covers the REST
dashboard & admin APIs, SQLite-backed trends, scoped API tokens, Prometheus
`/metrics`, MCP Server (`/mcp`), multi-channel alert engine, runtime-governed
`/embed` & `/badge/*.svg` surfaces, tokenized `/share/{token}` links, LAN
transfer pull (`mytoken-transfer://v1`), and redacted diagnostics export.

## Authentication

The server is multi-account and multi-tenant. Accounts are created only by
instance administrators (no self-signup, email verification, password-reset
email or billing). Every business record belongs to a workspace
(`workspace_id`); a session cookie or bearer token can only read and mutate
data in its own workspace. Cross-workspace resources are always reported as
`404 not_found` so their existence is not leaked. Instance administrators
manage accounts only and do **not** implicitly gain access to anyone else's
workspace data.

### Sessions

1. **Session cookie** — obtained from `POST /api/auth/setup`,
   `POST /api/auth/login`, or re-issued for another membership with
   `POST /api/auth/workspace`. Cookie name `mytoken_session`, `HttpOnly`,
   `SameSite=Lax`, path `/`, lifetime 7 days, `Max-Age=604800`. The `Secure`
   attribute follows `MYTOKEN_COOKIE_SECURE` (`auto` by default: sets `Secure`
   when TLS is direct or `X-Forwarded-Proto: https` is present; `true` always
   sets `Secure`; `false` disables it). The value is an HMAC-signed payload
   `{sub:userID, ws:workspaceID, sv:sessionVersion, iat, exp, jti}` where `jti`
   is a random per-login session identifier. Every request re-validates the
   signature/expiry, the `revoked_sessions` logout list (hashed `jti`), loads
   the user and rejects disabled accounts, stale `session_version` values and
   removed workspace memberships with `401 unauthorized`.
   `POST /api/v1/auth/password` increments `session_version`, invalidating
   every other session, and returns a fresh cookie for the caller. Login,
   setup and workspace switch revoke the previous browser cookie's `jti`
   before issuing a fresh one (other devices keep their own sessions). A
   logout revocation write is bounded by a short timeout and detached from
   request cancellation; if the revocation cannot be persisted, logout returns
   `500 internal_error` without clearing the cookie so the browser can retry.
   Cookies issued before the `jti`/v5 migration have no `jti` and remain valid
   until expiry; they cannot be individually revoked by logout. State-changing
   requests (`POST`/`PUT`/`PATCH`/`DELETE`) also pass a same-origin guard:
   `Sec-Fetch-Site: cross-site`/`same-site` is rejected with `403 forbidden`,
   and an `Origin` that does not match the request `Host` is rejected unless
   the browser also asserts `Sec-Fetch-Site: same-origin`/`none` (local Vite
   dev proxy rewriting `Host`) or the origin is a complete browser-extension
   origin listed in `MYTOKEN_EXTENSION_ORIGINS` (`chrome-extension://<id>`,
   `moz-extension://<uuid>`, `safari-web-extension://<id>`, comma-separated).
   Any extension-scheme origin not in that whitelist is rejected with
   `403 forbidden` regardless of `Sec-Fetch-Site` (`none`, `same-origin`,
   `cross-site` or absent); the default whitelist is empty. The MyToken
   extension's Docker sync `POST /api/v1/refresh` sends
   its `chrome-extension://<id>` Origin; add that origin to
   `MYTOKEN_EXTENSION_ORIGINS` when using extension refresh (the repository
   does not pin an extension ID). Requests with neither header (CLI, API
   tokens, MCP) are unaffected.
2. **Bearer API token** — `Authorization: Bearer mt_...`, created in the UI or
   with `POST /api/v1/tokens`. Tokens belong to the workspace of the session
   that created them (`api_tokens.workspace_id`); all reads/refreshes/MCP/embed
   calls using the token are restricted to that workspace (never another
   workspace, even if an ID is supplied). Only the SHA-256 hash is stored; the
   plaintext is returned exactly once by the create response. Each token carries
   a scope set and an optional credential allowlist:

| Scope | Grants |
| --- | --- |
| `read` | `GET /api/v1/summary`, `/accounts`, `/accounts/{id}`, `/trends`, `/trends/export.csv`, `/insights`, `/events`, `POST /api/v1/selection/advice` |
| `refresh` | `POST /api/v1/refresh` (and MCP `trigger_refresh` together with `mcp`) |
| `mcp` | `POST/GET/DELETE /mcp` |
| `metrics` | `GET /metrics` |
| `embed` | `GET /embed`, `/api/v1/embed/summary`, `/badge/*.svg` when `requireToken` is enabled (always scoped by `allowedCredentialIds`) |

Tokens restricted with `allowedCredentialIds` only see and refresh those
accounts: list responses are filtered, and direct access to another account in
the same workspace is `403 account_forbidden` (or `403` for badges, checked
before an existence probe); the token must target one allowed account when
refreshing (a full refresh is rejected). Tokens without the `embed` scope cannot
use the public embed/badge surfaces.

### Workspace roles and endpoint tiers

Workspace roles are ordered `viewer < member < admin < owner`:

| Role | Grants |
| --- | --- |
| `viewer` | Read-only GETs of workspace data, settings, tokens, shares, members and alerts, plus read-tier endpoints such as `/insights` and `POST /api/v1/selection/advice` |
| `member` | `viewer` + business writes: credential CRUD/test/reorder, refresh, workspace settings/embed policy, tokens/shares/alerts configuration, backup/import/export, transfer pull, password change |
| `admin` | `member` + workspace rename and member add/update/remove |
| `owner` | Everything in the workspace (at least one owner is always required) |

- Public routes: `/healthz`, `/embed`, `/share/{token}`, `/badge/{name}.svg`,
  `/api/v1/embed/summary`, `/api/v1/share/{token}/summary`, `/api/auth/*`, and
  `/metrics` per its own configuration.
- Read tier (`/summary`, `/accounts`, `/accounts/{id}`, `/trends`,
  `/trends/export.csv`, `/insights`, `POST /api/v1/selection/advice`,
  `/events`): a session cookie with role `viewer` or higher, or a bearer token
  with the `read` scope. `POST /api/v1/selection/advice` is stateless: it reads
  only the instance-level LLM configuration (`llmconfig`) and never reads or
  writes workspace business data.
- Refresh tier (`POST /api/v1/refresh`): a session cookie with role `member` or
  higher, or a bearer token with the `refresh` scope.
- Session-only tiers: all remaining `/api/v1/**` routes accept **only** the
  session cookie (bearer tokens are rejected). Session-only GETs require
  `viewer+`; business writes require `member+`; member management and workspace
  rename require `admin+`; `/api/v1/admin/users*` and the instance-level LLM
  configuration writes (`PUT /api/v1/settings/llm`, `POST
  /api/v1/settings/llm/test`, `POST /api/v1/settings/llm/models`) require an
  instance administrator (`isInstanceAdmin=true`), regardless of workspace
  role. Insufficient workspace role or a non-instance-admin session on those
  routes returns `403 forbidden`; missing or invalid credential returns `401
  unauthorized`.
- A request without a token (or with an unknown, revoked or expired token) is
  `401`; a valid token missing the required scope is `403 insufficient_scope`.
- A session that belongs to one workspace sees only that workspace's data,
  settings, tokens, shares, alerts, members and SSE events. `workspaces[]` in
  `GET /api/auth/session` lists every membership; switching re-issues a cookie
  scoped to the chosen workspace.

`GET /api/v1/events` accepts `?token=mt_...` because `EventSource` cannot set
headers; `/embed`, `/api/v1/embed/summary` and `/badge/*.svg` also accept
`Authorization: Bearer mt_...` or `?token=mt_...` when token enforcement is
enabled; `/mcp` accepts `?token=mt_...` only when `MYTOKEN_MCP_QUERY_TOKEN=true`
(default: disabled, and any `/mcp` request carrying `?token=` is rejected with
`401`). Do not put tokens in URLs anywhere else. URL tokens can be recorded by
reverse proxies, APM, browser history and shared links: prefer the Bearer header
whenever possible, use `?token=` only over HTTPS through a trusted reverse
proxy, use a dedicated short-lived token with only the minimum required scopes
(for MCP, the `mcp` scope), and disable or redact `token` query parameters in
proxy access logs.

Failed login lockout is tracked **per username + client IP**: 5 consecutive
failures lock that combination for 5 minutes (`429 locked` with `Retry-After`),
so one client cannot lock out every account. A successful login resets the
counter. The same lockout applies to the current-password check in
`POST /api/v1/auth/password`. The in-memory failure table is capped at 4096
entries with LRU eviction and a periodic stale sweep (at most once per minute),
and every unknown username from one client IP shares a single bounded bucket per
IP, so random usernames cannot grow memory without bound.

The client IP is the direct peer address (`RemoteAddr`) unless that peer
matches one of the `MYTOKEN_TRUSTED_PROXIES` CIDR prefixes (default empty).
When the peer is a trusted reverse proxy, `X-Forwarded-For` is walked right to
left, skipping trusted proxy hops, and the first untrusted address is used;
malformed headers fall back to the peer. `POST /api/auth/login` additionally
has a per-client-IP fixed-window limit of 30 attempts per minute (`429
rate_limited` with `Retry-After`) before any password hashing is scheduled, and
password comparisons (including the unknown-username dummy hash) share a
concurrency semaphore so login floods cannot exhaust CPU.

## Errors

```json
{"error":{"code":"invalid_credential","message":"secret is required"}}
```

| Status | Codes |
| --- | --- |
| 400 | `invalid_json`, `invalid_request`, `invalid_credential`, `invalid_reorder`, `invalid_settings`, `invalid_embed_policy`, `invalid_metric`, `invalid_token`, `invalid_share`, `invalid_alert`, `invalid_username`, `invalid_password`, `invalid_role`, `invalid_workspace`, `invalid_operation`, `username_required`, `last_owner`, `unsupported_schema`, `duplicate_credential_id`, `no_credentials`, `invalid_mode`, `invalid_upload`, `weak_password`, `invalid_uri`, `public_address_rejected` |
| 401 | `unauthorized`, `invalid_credentials`, `invalid_token` |
| 403 | `insufficient_scope`, `account_forbidden`, `forbidden`, `account_disabled` |
| 404 | `not_found`, `user_not_found`, `embed_disabled`, `session_not_found` |
| 409 | `setup_required`, `already_initialized`, `username_taken`, `already_member`, `code_mismatch`, `alert_limit_reached` |
| 410 | `expired` |
| 413 | `backup_too_large`, `request_too_large` |
| 422 | `decrypt_failed`, `invalid_payload` |
| 429 | `locked`, `rate_limited` |
| 500 | `internal_error`, `credential_error`, `session_error`, `login_failed` |
| 502 | `unreachable`, `handshake_rejected`, `delivery_failed`, `llm_invalid_model`, `llm_unauthorized`, `llm_rate_limited`, `llm_unreachable`, `llm_timeout`, `llm_invalid_response`, `llm_unavailable` |
| 504 | `timeout` |

`429 rate_limited` also covers per-workspace AI generation admission, LAN
transfer pull admission and alert test-channel delivery admission; each
response carries `Retry-After`. `504 timeout` is the unified LAN transfer
timeout code.

Error messages never contain credential material; provider errors pass through
the global log scrubber before being displayed.

## Health

### `GET /healthz` (public)

```json
{"status":"ok","db":"wal","uptimeSec":123}
```

- `db` is the live SQLite `PRAGMA journal_mode`, normally `wal`.
- Returns `503` with `{"status":"degraded","db":"unavailable","uptimeSec":...}`
  when SQLite cannot be queried.
- Container healthcheck: `/mytoken-server -healthcheck` (the distroless image
  has no shell tools).

## Auth endpoints

### `GET /api/auth/session`

When a user exists, returns the current identity (or only the base fields when
unauthenticated):

```json
{
  "authenticated": true,
  "needsSetup": false,
  "version": "0.0.6",
  "user": {"id":"...","username":"admin","displayName":"默认管理员","isInstanceAdmin":true},
  "workspace": {"id":"...","name":"admin 的空间","role":"owner"},
  "workspaces": [
    {"id":"...","name":"admin 的空间","role":"owner"},
    {"id":"...","name":"团队空间","role":"member"}
  ]
}
```

`needsSetup` is `true` only when no account exists yet and no
`MYTOKEN_ADMIN_PASSWORD` bootstrap ran. Setting `MYTOKEN_ADMIN_PASSWORD` on the
first-run setup path and on the `MYTOKEN_FORCE_RESET_PASSWORD=true` overwrite path
both enforce the same 8–72 byte password policy; force reset validation failure
aborts startup with a clear error instead of storing a weak password.
Unauthenticated responses omit `user`,
`workspace` and `workspaces`. Unknown/tampered/expired cookies, disabled
accounts, stale `session_version` values and removed memberships all report
`authenticated: false` (or `401 unauthorized` on protected routes), never an
account-existence detail.

### `POST /api/auth/setup`

First-run only; returns `409 already_initialized` once any user exists. Body
`{"username?":"admin","password":"...","displayName?":"..."}`. `username`
defaults to `"admin"` so legacy clients sending only `{"password":"..."}` keep
working; usernames must match `[A-Za-z0-9._-]{3,32}` (`400 invalid_username`),
passwords are 8–72 bytes (`400 invalid_password`). Creates the first instance
administrator plus a personal workspace named `<username> 的空间` with role
`owner`, issues a session cookie for that workspace, and returns the session
response above. If the request carries a previous browser session cookie with a
valid `jti`, that old identifier is revoked before the new cookie is issued
(other devices keep their sessions).

### `POST /api/auth/login`

Body `{"username?":"...","password":"..."}`. Returns the session response and
`Set-Cookie`.

- An empty/omitted `username` maps to the sole account **only** on a
  single-user instance (legacy client upgrade compatibility). On any
  multi-account instance it returns `400 username_required`.
- Username matching is case-insensitive; wrong passwords and unknown usernames
  return the same `401 invalid_credentials` response (no account-existence
  leak).
- `403 account_disabled` is returned only after the password matched a disabled
  account.
- `429 locked` includes `Retry-After`; lockout is per username + IP.
- `429 rate_limited` includes `Retry-After`; the per-client-IP login attempt
  budget (30/minute) applies before password verification.
- `409 setup_required` before first-run setup.
- A successful login lands in the account's first workspace; use
  `POST /api/auth/workspace` to switch.
- Before issuing the fresh cookie, a previous browser session cookie with a
  valid `jti` is revoked; other devices' sessions are unaffected.

### `POST /api/auth/workspace`

Requires a valid session cookie. Body `{"workspaceId":"..."}`. Checks that the
signed-in user is a member of the target workspace; non-members and unknown
workspaces both return `404 not_found` (no existence leak). Re-issues the
session cookie bound to that workspace and returns the session response; the
previous browser cookie's `jti` is revoked before the new cookie is issued
(other device sessions remain valid).

### `POST /api/auth/logout`

Revokes **only the session identified by the current cookie** (`jti` recorded
in `revoked_sessions` until its original expiry). On success it returns `200`
with `{"ok":true}` and clears the cookie. If persistence of the revocation
fails (database error or timeout), it returns `500 internal_error` and does
**not** clear the session cookie, so the browser can retry the logout. Other
devices/browsers logged into the same account stay signed in; use
`POST /api/v1/auth/password` or disable the account to invalidate every
session. Logout is idempotent and safe with missing, tampered or
already-expired cookies (those still return `200` and clear the cookie).
Expired revocation rows are pruned opportunistically (and on each logout).

### `POST /api/v1/auth/password` (session cookie required)

Rotates the **current** account's password. Body:

```json
{"currentPassword":"old secret","newPassword":"new secret"}
```

`currentPassword` is verified with the login rules, including the per
username+IP 5-failure lockout. `newPassword` must be 8–72 bytes and different
from the current password. On success `session_version` is incremented so every
other session for that account is immediately invalidated, a fresh cookie for
the current session is set, and the session response is returned.

Errors: `401 invalid_credentials`, `400 weak_password`, `400 invalid_json`,
`429 locked` (with `Retry-After`), `401 unauthorized` when no session cookie is
present.

## Accounts and workspace administration (session cookie required)

### Instance administrators: `/api/v1/admin/users*`

Only a signed-in account with `isInstanceAdmin=true` may call these routes;
other sessions receive `403 forbidden`. Passwords and password hashes are never
returned. Instance administrators can manage accounts but do **not** implicitly
access any other account's workspace data (they must be a workspace member to
read it).

- `GET /api/v1/admin/users` → `{"users":[{id, username, displayName, isInstanceAdmin, isDisabled, createdAt, lastLoginAt}]}`.
- `POST /api/v1/admin/users` body `{username, password, displayName?, isInstanceAdmin?}` → `201` user. Username 3–32 chars `[A-Za-z0-9._-]` and unique case-insensitively (`400 invalid_username`, `409 username_taken`); password 8–72 bytes (`400 invalid_password`). Also creates a personal workspace `<username> 的空间` with the new user as `owner`.
- `PATCH /api/v1/admin/users/{id}` body `{displayName?, isDisabled?, isInstanceAdmin?}` → `200` user. Disabling bumps `session_version` so all of that account's sessions are invalidated. Disabling yourself or removing the last active instance administrator returns `400 invalid_operation`. Unknown ID → `404 not_found`.
- `POST /api/v1/admin/users/{id}/reset-password` body `{password}` → `200` user. Validates the password policy, stores a new bcrypt hash and bumps `session_version` (all of that user's sessions become `401`). `400 invalid_password`, `404 not_found`. No password or hash is returned.

### Workspace members: `/api/v1/workspace/members*` and `PATCH /api/v1/workspace`

Member listing is available to every workspace role (`viewer+`); add/update/
remove and rename require workspace `admin+` (`403 forbidden` otherwise).

- `GET /api/v1/workspace/members` → `{"members":[{userId, username, displayName, role}]}` for the current workspace only.
- `POST /api/v1/workspace/members` body `{username, role}` adds an **existing**
  account (case-insensitive username lookup) to the current workspace. Unknown
  username → `404 user_not_found`; invalid role → `400 invalid_role`; already a
  member → `409 already_member`. Returns `201` member.
- `PATCH /api/v1/workspace/members/{userId}` body `{role}` → `200` member.
  Removing or demoting the last owner returns `400 last_owner`. Unknown member
  → `404 not_found`.
- `DELETE /api/v1/workspace/members/{userId}` → `204`. Last owner →
  `400 last_owner`; a removed member's existing cookies bound to that workspace
  immediately become invalid (`401`). Unknown member → `404 not_found`.
- `PATCH /api/v1/workspace` body `{name}` → `200 {"workspace":{id,name,role}}`.
  Name must be non-empty and at most 100 characters (`400 invalid_workspace`);
  available to `admin+`.

Personal workspaces are created automatically for every account; an account
that is invited to another workspace can switch between memberships with
`POST /api/auth/workspace`.

## Read endpoints

Read paths never contact an upstream provider; they serve SQLite only.

### `GET /api/v1/summary`

Locked dashboard DTO. Keys must not be renamed; extra keys may be added later.

```json
{
  "accounts": [
    {
      "id": "a1b2c3d4-1111-4000-8000-000000000001",
      "name": "GLM Coding",
      "providerId": "glm",
      "credentialKind": "apiKey",
      "enabled": true,
      "autoPaused": false,
      "pauseReason": "",
      "cooldownUntil": null,
      "keySuffix": "9f2a",
      "healthStatus": "normal",
      "kind": "periodic",
      "planName": "Coding Plan",
      "statusText": "active",
      "billingMode": "subscription",
      "subscriptionEndAt": 1800000000,
      "fetchedAt": 1796090000,
      "lastError": "",
      "metadata": {"baseURL": "https://glm.example.com"},
      "refreshIntervalSec": 300,
      "metrics": [
        {
          "id": "fiveHour",
          "label": "5 小时",
          "semantic": "usedQuota",
          "usedPercent": 32.5,
          "balanceValue": null,
          "value": null,
          "currency": "",
          "resetAt": 1796100000
        }
      ]
    }
  ],
  "kpis": {
    "total": 1, "enabled": 1, "warning": 0, "critical": 0, "stale": 0,
    "cacheHitRate": 0.94,
    "nextRefreshAt": 1796090300
  },
  "settings": {"theme": "fjord", "appearance": "dark", "density": "compact"},
  "refreshedAt": 1796090000
}
```

Contract notes:

- `healthStatus`: `normal | warning | critical | stale | auth_failed | disabled`.
- `autoPaused`, `pauseReason`, `cooldownUntil` (`*int64` Unix seconds, cleared to
  `null` once expired) surface scheduler 401 circuit-breaker and 429 exponential
  backoff state.
- `kind`: `periodic | balance | tokenPack`; `""` when no snapshot exists.
- `metrics[].semantic`: `usedQuota | balance | value | status`. Numeric metric
  fields are `null` when the provider does not report them; the keys are
  always present.
- Enabled accounts without a successful snapshot return `healthStatus: "stale"`;
  disabled accounts (`enabled: false`) return `healthStatus: "disabled"`, are
  never counted in `kpis.stale`, and never fire alerts. Data is never
  fabricated.
- `kpis.total` counts every stored account; `enabled` counts enabled accounts;
  `warning`/`critical`/`stale` count active (enabled) accounts by current health
  status.
- `settings` defaults: `theme=default`, `appearance=system`, `density=full`.
  Valid themes: `default`, `amber`, `obsidian`, `fjord`, `celadon`, `sand`,
  `iris`.
- `refreshedAt` is the newest `fetchedAt` across accounts (`0` when none).
- `metadata` is the redacted read allowlist
  (`balanceWarningThreshold`, `baseURL`, `region`, `planType`, `usageKind`,
  `userID`, `websiteURL`). `accessKeyID` is returned only by the admin
  credential endpoints. The object is always present, possibly `{}`.
- `refreshIntervalSec` is the per-credential collection cadence in seconds.
- `kpis.cacheHitRate` estimates today's read-path cache interception as
  `hits / (hits + upstream sync attempts)` in `0..1`. Hits come from local read
  requests recorded in `cache_hit_daily` (`rest` source); attempts are
  `sync_audit_logs` rows that are not `skipped_cooldown`. It is `null` until at
  least one event is recorded, so the UI renders `—` rather than a fabricated
  value. The day boundary is UTC midnight.
- `kpis.nextRefreshAt` is `min(fetchedAt + refreshIntervalSec)` across enabled,
  non-paused accounts that have a snapshot (Unix seconds); `null` when no
  account is schedulable.

### `GET /api/v1/accounts`

```json
{"accounts":[ ...same account DTO as summary... ]}
```

### `GET /api/v1/accounts/{id}`

Returns the extended account detail DTO (`SummaryAccount` plus `uptime24h`
(`*float64`, trailing 24h sync success ratio in `0..1`, `null` when no attempts)
and `recentEvents` (newest-first merged stream of trailing 7-day sync anomalies
and credential alert history, with `id`, `kind`, `severity`, `status`, `title`,
`detail`, `timestamp`, all error/message strings passed through `mtcrypto.Scrub`)).
Returns `404 {"error":{"code":"not_found",...}}` when the credential does not
exist.

### `GET /api/v1/events` (SSE)

`Content-Type: text/event-stream`, `retry: 3000`, heartbeat comment `: ping`
every 15 seconds. Each message has an `event:` name and a JSON `data:` payload
that includes `type` and `at`:

```
event: ready
data: {"type":"ready","data":{"serverTime":1796090000},"at":1796090000}

event: snapshot_updated
data: {"type":"snapshot_updated","data":{"credentialId":"...","snapshot":{...}},"at":...}

event: sync_status
data: {"type":"sync_status","data":{"credentialId":"","status":"accepted","reason":"refresh_accepted"},"at":...}

event: alert_fired
data: {"type":"alert_fired","data":{...},"at":...}
```

`alert_fired` is emitted by the alert engine on sent/failed/suppressed
evaluations; `snapshot_updated` is emitted by the scheduler and successful
connection tests.

## Embed, read-only shares and badges

Public `/embed`, `/api/v1/embed/summary` and `/badge/*.svg` are **disabled by
default** (`MYTOKEN_EMBED_ENABLED=false`, returning `404`) and governed by a
per-workspace runtime policy persisted in `workspace_settings`
(`embed.policy`). Access resolution is token-first: when a bearer/`?token=`
token is supplied it is authenticated first, its workspace is selected, and
that workspace's `embed.policy` is enforced (the token must also carry the
`embed` scope and its workspace/allowlist applies). Without a token, the
legacy default workspace is used when it exists; on a fresh single-workspace
instance the sole workspace is used; on a multi-workspace instance without the
legacy default workspace there is no anonymous data workspace, so anonymous
embed/badge requests behave as if the placeholder policy is disabled (`404`).
Every read is served from the local SQLite cache; no handler can call a
provider or the scheduler. Each route has an in-memory fixed-window rate limit
of 120 requests per minute per key: the resolved client IP (honouring
`X-Forwarded-For` only from `MYTOKEN_TRUSTED_PROXIES`) plus, when an embed or
share token is supplied (`Authorization` or `?token=`), the hashed token for
that route scope. Exceeding it returns
`429 {"error":{"code":"rate_limited",...}}` with `Retry-After`. Raw tokens are
never stored as limiter keys.

### `GET /api/v1/embed/policy` and `PUT /api/v1/embed/policy` (session cookie required)

Reads or updates the current workspace's runtime public embed & badge security
guard persisted in `workspace_settings` (`embed.policy`), seeded per workspace
from `MYTOKEN_EMBED_*` env defaults:

```json
{
  "enabled": false,
  "requireToken": false,
  "forceHideBalance": true,
  "frameAncestors": "'self'"
}
```

- `GET` requires `viewer+`; `PUT` requires `member+` in the current workspace.
- `PUT` accepts any subset of those 4 fields.
- `frameAncestors` is strictly validated (non-empty, max 512 bytes, at most 16
  sources, no CR/LF/control characters, `;` or `,`) and rejected with
  `400 invalid_embed_policy`. The 512-byte limit is shared by
  `internal/config.MaxFrameAncestorsBytes` and
  `docker/web/src/utils/embedPolicy.ts`.

### `GET /embed`

When `policy.enabled=false`, returns `404`. When `policy.requireToken=true`,
requires a token with the `embed` scope (`Authorization: Bearer mt_...` or
`?token=...`). Returns the SPA shell with normalized options injected as
`window.__MYTOKEN_EMBED__.options`; the raw token is not echoed into the shell.
The SPA reads `token` from `window.location.search` and forwards it to
`GET /api/v1/embed/summary` as `Authorization: Bearer ...` (not as a query
parameter). Response headers:

```
Content-Security-Policy: frame-ancestors <policy.frameAncestors>
Cache-Control: no-store
Referrer-Policy: no-referrer
X-Content-Type-Options: nosniff
```

(`X-Frame-Options: ALLOWALL` is never emitted; frame embedding is controlled
exclusively via CSP `frame-ancestors`.)

| Query | Values | Default |
| --- | --- | --- |
| `theme` | `default`, `amber`, `obsidian`, `fjord`, `celadon`, `sand`, `iris` | stored UI theme |
| `mode` | `light`, `dark`, `auto` | stored appearance |
| `density` | `compact`, `full` (`minimal` accepted and normalized to `compact`) | stored density |
| `cols` | `1`, `2`, `3` | `2` |
| `transparent` | `true`, `false` | `false` |
| `hideBalance` | `true`, `false` | `true` when `policy.forceHideBalance=true` (query `false` ignored) |
| `ids` | comma-separated credential ids (max 100) | all allowed enabled accounts |

Invalid values fall back silently. When `hideBalance=true` (forced by server by
default), all monetary metrics, `currency` fields, and status prose are
stripped. Disabled credentials (`enabled: false`) are excluded.

### `GET /api/v1/embed/summary`

Same policy, token guard, and query parameters as `/embed` (returns `404
embed_disabled` when disabled). When `requireToken=true`, enforces
`principal.AllowsCredential(...)`. Always excludes disabled credentials (`enabled:
false`). Returns the anonymous-safe summary:

```json
{
  "generatedAt": 1796090000,
  "hideBalance": true,
  "accounts": [
    {
      "id": "uuid",
      "name": "GLM 主号",
      "providerId": "glm",
      "kind": "periodic",
      "healthStatus": "normal",
      "planName": "Coding Plan",
      "statusText": "",
      "fetchedAt": 1796090000,
      "enabled": true,
      "metrics": [
        {"id":"fiveHour","label":"5 小时","semantic":"usedQuota","usedPercent":32}
      ]
    }
  ],
  "kpis": {"total": 1, "enabled": 1, "warning": 0, "critical": 0, "stale": 0}
}
```

The DTO never contains `keySuffix`, `metadata`, `baseURL`, `lastError`, secrets
or aggregated balances. With `hideBalance=true` neither a `balanceValue` nor a
monetary status string is present anywhere in the response.

### `GET /share/{token}` and `GET /api/v1/share/{token}/summary`

High-entropy `/share/{token}` links remain active even when `policy.enabled` is
`false`. The share link row stores its own `workspace_id`, and all share data
(theme, credentials, summary) resolves in that workspace regardless of the
viewer's IP or tokens. `/share/{token}` returns the same SPA shell with
`window.__MYTOKEN_SHARE__ = {theme,mode,hideBalance}` and sets
`Content-Security-Policy: frame-ancestors 'none'` + `X-Frame-Options: DENY`.
`/api/v1/share/{token}/summary` returns the same public summary shape, filtered
to the link's selected credentials and applying its stored `hideBalance`.
Unknown, expired and revoked tokens all return an identical `404` (HTML and JSON
alike); revocation deletes the row. Share metadata always comes from SQLite,
never from query parameters.

### `GET /badge/{credentialId}.svg` and `GET /badge/summary.svg`

Governed by the same `policy.enabled` (404 when disabled), `policy.requireToken`
(`embed` scope + `AllowsCredential` 403 check before DB existence lookup), and
`policy.forceHideBalance` rules as `/embed`. Renders a shields-style SVG
(`Content-Type: image/svg+xml; charset=utf-8`; `Cache-Control: private, no-store`
when authenticated or token-gated, `public, max-age=60` when public). A
credential badge displays the provider display name, worst quota usage percent
or balance (`已隐藏` when hidden; `已停用` when disabled). Known currencies keep
their symbol/prefix and two-decimal format (`$12.34`, `¥36.83`, `€7.50`,
`£8.25`, `JP¥1200.00`, `HK$12.30`; known unsymbolized aliases such as
`人民币`/`单位` use `<unit> <amount>`, and an empty unit keeps the legacy bare
number). Unknown credit-like units (for example Grsai `积分`) render as a
compact `k/M/B` number without a unit label (`3.8k`, `1.5M`, one decimal for
`>=1000` and up to two decimals below 1000, trailing zeros trimmed), matching
`docker/web/src/utils/format.ts`. `summary.svg` excludes disabled accounts and
restricted-out credentials. No account name, key suffix or interface address is
emitted.

### Share link administration (session cookie required; viewer reads, member writes)

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/v1/shares` | List links (no token or hash is returned) |
| `POST` | `/api/v1/shares` | Create a link; returns the `ms_...` plaintext exactly once |
| `PUT` | `/api/v1/shares/{id}` | Update theme/mode/hideBalance/credentialIds/expiry |
| `DELETE` | `/api/v1/shares/{id}` | Revoke (delete) the link |

Create/update body:

```json
{
  "theme": "fjord",
  "mode": "dark",
  "hideBalance": true,
  "credentialIds": ["uuid"],
  "expiresInDays": 30
}
```

`expiresInDays` is optional (`1..3650`); `expiresAt` (Unix seconds) is also
accepted and takes precedence. Omit both for a link that never expires. Only
`SHA-256(token)` is stored. The create response is
`{"share":{...},"token":"ms_...","path":"/share/ms_..."}`.

## Trends

History is populated only by successful collections: every metric of a stored
snapshot is appended to `usage_samples_raw` (raw retention 7 days); failures
write no sample. A maintenance job runs at **00:15 local time** and backfills on
startup. It aggregates every closed day into `usage_rollups_hourly` (90-day
retention) and `usage_rollups_daily` (365 days), applies retention (raw 7 days,
hourly 90 days, daily 365 days, `sync_audit_logs` 14 days) and truncates the WAL.
Day/hour buckets use the process timezone (`TZ`), so a `Asia/Shanghai` server
gets local midnights. Rollups are idempotent upserts; already-rolled days are
skipped via their watermark.

Trend reads never contact an upstream provider. They read raw samples for the
trailing 7 days and rollups for older closed days; today is always appended
from raw so the right edge of a long range is not stale.

### `GET /api/v1/trends`

Query parameters:

| Name | Values | Notes |
| --- | --- | --- |
| `account_id` | credential UUID | Optional. Without it the response is the cross-provider comparison (`compareRows`) only. `accountId` is accepted as an alias. |
| `range` | `30m`, `2h`, `24h` (default), `3d`, `7d`, `30d`, `90d` | Invalid values return `400 invalid_request`. |
| `windowMinutes` | `30`–`43200` | Continuous window; takes precedence over `range`. Values outside the range are clamped. `window_minutes` is accepted as an alias. |
| `metric_id` | metric ID | Optional. Defaults to the account's primary gauge (first `usedQuota`), then balance, then numeric value. `metricId` is accepted as an alias. |
| `compare` | `1` / `true` | Adds `compareRows` for every account. |

```json
{
  "account": {
    "id": "a1b2c3d4-1111-4000-8000-000000000001",
    "name": "GLM Coding",
    "providerId": "glm",
    "healthStatus": "warning",
    "kind": "periodic"
  },
  "metric": {
    "id": "fiveHour",
    "label": "5 小时",
    "semantic": "usedQuota",
    "usedPercent": 96,
    "balanceValue": null,
    "value": null,
    "currency": "",
    "resetAt": 1796100000
  },
  "range": "24h",
  "from": 1796000000,
  "to": 1796086400,
  "bucketSec": 300,
  "points": [
    {"t": 1796000100, "percent": 50, "minPercent": 50, "maxPercent": 50,
     "balance": null, "minBalance": null, "maxBalance": null, "count": 1},
    {"t": 1796001900, "percent": 95.5, "minPercent": 94, "maxPercent": 97,
     "balance": null, "minBalance": null, "maxBalance": null, "count": 4}
  ],
  "dataSource": "raw",
  "referenceLines": [{"value": 80, "label": "80%"}, {"value": 95, "label": "95%"}],
  "hitCount": 1,
  "hitWindowDays": 7,
  "eta": null,
  "dailyBurn": [],
  "uptime": {"ratio": 0.997, "successes": 332, "attempts": 333, "windowHours": 24},
  "anomalies": [{"at": 1796080000, "status": "rate_limited", "httpStatus": 429}],
  "compareRows": [
    {"accountId": "...", "name": "DeepSeek", "providerId": "deepseek",
     "healthStatus": "normal", "metricId": "balance", "metricLabel": "余额",
     "semantic": "balance", "percent": null, "balance": 42.5,
     "currency": "CNY", "uptime24h": 1}
  ],
  "empty": false
}
```

Contract notes:

- `points[]` are downsampled buckets. `percent` is the bucket average,
  `minPercent`/`maxPercent` the envelope. `balance` is the bucket's closing
  balance, `minBalance`/`maxBalance` the envelope. `count` is the number of raw
  samples (or summed hourly sample counts) behind the point. Arrays are always
  present; an account without history returns `points: []` and `empty: true`.
- Bucket widths: `30m`/`2h` → 60 s, `24h` → 300 s, `3d`/`7d` → 3600 s,
  `30d` → 21600 s, `90d` → 86400 s. The short and mid ranges read raw samples
  (`30m`/`2h` per-minute, `3d` hourly). `dataSource` is `raw | hourly | daily |
  mixed` and reports which tables fed the series. An empty window returns
  `200` with `points: []` and `empty: true`, never an error.
- `referenceLines` is `[80, 95]` for `usedQuota` metrics and `[]` otherwise.
- `hitCount` counts the **trailing 7 days** of cycle-limit crossings, deduplicated
  by `(credential_id, metric_id, reset_at)`: the first sample at or above 95%
  after a sample below 95% in the same reset cycle counts once. It is `0` for
  balance metrics.
- `eta` is present only for `balance` metrics:
  - Adjacent balance samples form a series; `Δ > max(1.0, 5% of previous)`
    is treated as a recharge, added to `rechargeDelta7d`, and never counted as
    consumption.
  - `dailyBurn = 0.65 × (mean of the latest 3 local days' consumption) +
    0.35 × (mean of the 4 days before that)`.
  - `estimatedRemainingDays = floor(currentBalance / dailyBurn)` when
    `dailyBurn > 0.01`, otherwise `null`. `currentBalance` falls back to the
    latest raw sample when the snapshot has no balance.
- `dailyBurn[]` is one net-consumption bar per local day in the requested range:
  `{"dayStart": 1795996800, "consumed": 12.4, "recharge": 100}`.
- `uptime` is `ok / attempts` over the last 24 h from `sync_audit_logs`;
  `skipped_cooldown` rows are excluded because they never reach a provider.
  `ratio` is `null` when there were no attempts. `anomalies[]` lists up to five
  non-ok attempts in the same window.
- `compareRows[]` uses each account's primary metric. `percent` is set for
  `usedQuota`, `balance` for `balance`; `uptime24h` is `null` without attempts.
- `404 not_found` for an unknown account, `400 invalid_metric` when an explicit
  `metric_id` has neither a snapshot metric nor stored samples.

### `GET /api/v1/trends/export.csv`

Same query parameters (`account_id` required) and the same downsampled series.
Returns `text/csv; charset=utf-8` with
`Content-Disposition: attachment; filename="mytoken-trends-<range>-<YYYYMMDD>.csv"`.

Columns:

```
time,unix_time,account_id,account_name,provider_id,metric_id,metric_label,semantic,
used_percent,min_percent,max_percent,balance,min_balance,max_balance,samples
```

`time` is RFC3339 in the server timezone; missing numeric values are empty.
Cells beginning with `= + - @` are prefixed with `'` to prevent spreadsheet
formula injection. An account with no history returns the header row only.

## AI insights (read scope)

### `GET /api/v1/insights`

Read-only AI analysis of the same trend window used by `GET /api/v1/trends`.
Requires a session or an API token with `read` scope. The endpoint never writes
configuration, never switches credentials and never contacts an upstream usage
provider; its only outbound call is to the operator-configured model service.

Query parameters:

| Name | Values | Notes |
| --- | --- | --- |
| `range` | `30m`, `2h`, `24h` (default), `3d`, `7d`, `30d`, `90d` | Same parsing as `/trends`. |
| `windowMinutes` | `30`–`43200` | Continuous window; takes precedence over `range`. The web panel sends the scrubber value. |
| `scope` | `all`, `account` | Cross-account (`all`) or single-account (`account`; requires `account_id`). When omitted it defaults to `account` if `account_id` is present, otherwise `all`. Any other value returns `400 invalid_request`; the normalized value is used in the cache key. |
| `account_id` | credential UUID | Restricts the analysis to one account. `accountId` is accepted as an alias. A token that cannot read the account gets `403 account_forbidden`. |
| `refresh` | `1` / `true` | Regenerates the analysis and overwrites the cache, bypassing the configured refresh interval. In manual mode this is the only way to regenerate. |

Not configured (200, no model call):

```json
{"enabled": false, "reason": "not_configured"}
```

This is returned when no AI configuration has been saved from the web settings
page and the environment fallback is absent or incomplete (empty
`MYTOKEN_LLM_PROVIDER`, or a non-Ollama provider without
`MYTOKEN_LLM_API_KEY`). A configuration saved from the web is authoritative: a
saved config with `enabled:false` disables the feature even when the env
fallback is present.

Success (200):

```json
{
  "enabled": true,
  "provider": "deepseek",
  "model": "deepseek-chat",
  "generatedAt": 1796086400,
  "dataWindow": {
    "range": "24h",
    "windowMinutes": 1440,
    "from": 1796000000,
    "to": 1796086400,
    "bucketSec": 300,
    "historyDays": 3.5
  },
  "summary": "GLM 主号 5 小时配额已用 88%，按当前速度约 3 小时后触顶。",
  "highlights": [
    {
      "tone": "warning",
      "title": "GLM 主号接近配额上限",
      "detail": "当前 88%，窗口峰值 92%，过去 2 小时上升 24 个百分点。",
      "account": "GLM 主号"
    }
  ],
  "suggestions": [
    {
      "priority": "high",
      "text": "在下一个窗口前暂停非必要的批量任务。",
      "reason": "按当前消耗速度，配额将在约 3 小时后触顶。"
    }
  ],
  "caveats": ["日均消耗由当前窗口线性折算，窗口越短波动越大。"],
  "cached": false,
  "cacheTtlMinutes": 10,
  "stats": {
    "durationMs": 2450,
    "inputTokens": 1200,
    "outputTokens": 340,
    "totalTokens": 1540,
    "provider": "deepseek",
    "model": "deepseek-chat",
    "cached": false,
    "generatedAt": 1796086400
  }
}
```

Contract notes:

- Only aggregates are sent to the model: account name/provider/kind, primary
  metric label and semantics, current/min/max, daily consumption, reset time,
  whether 80%/95% was crossed, balance start/end/change, 24h uptime, global KPI
  counters and the data window. Raw points, encrypted secrets, cookies, tokens
  and the model API key are never included in the prompt or response.
- `tone` is one of `good | info | warning | critical`; `priority` is one of
  `high | medium | low`. Arrays are capped at 5 entries and every string is
  length-limited server-side.
- `stats` reports how the analysis was produced: total model-call duration in
  milliseconds, input/output/total tokens normalized across the three
  protocols, the provider/model that actually served it, the cache flag and the
  generation timestamp. A cache hit returns the original stats with
  `cached: true` (and the original `generatedAt`) in both the top-level fields
  and `stats`.
- Results are cached in memory per `(workspace, windowMinutes, normalized scope,
  account_id, provider, model, baseURL)`. The cache is capped at 256 entries
  with LRU eviction; hits refresh the LRU position and expired entries are
  removed on lookup/store. The TTL is the `cacheTtlMinutes` interval saved in
  the AI settings (5/10/30/60 minutes, default 10, or `0` for manual). Manual
  mode is bounded rather than eternal: an entry expires after 7 days, so only
  `refresh=1` regenerates it earlier, and saving the settings clears the cache.
  `cacheTtlMinutes` is echoed in every success response so the browser can
  decide when to revalidate.
- Paid model calls are admission-controlled per workspace: only cache misses
  (including `refresh=1`) consume the budget, with at most 10 generations per
  fixed 60-second window and at most 2 concurrent generations per workspace.
  Exceeding either limit returns `429 rate_limited` with `Retry-After` before any
  model call; cached polling is never rate limited. The `viewer` read role keeps
  access but is bounded by these limits.
- Generation is detached from the browser request: once a model call starts it
  ignores client disconnects, keeps the same `2 × per-request timeout` overall
  budget, and still writes the result to the cache. Leaving the page therefore
  does not waste the in-flight analysis, and a later request returns it as a
  cache hit.
- When the filter matches no analyzable account, the endpoint returns 200 with
  a deterministic summary, `stats: null` and no model call.
- The model is asked once; if its reply cannot be parsed, it is asked once more
  with an explicit “JSON only” instruction. A second failure returns
  `502 llm_invalid_response`.
- `kpis.warningAccounts`, `kpis.criticalAccounts` and `kpis.staleAccounts` count
  only the accounts present in `accounts` and use exactly the `health` value of
  those accounts. Disabled accounts are `disabled` and are never counted as
  warning/critical. Credentials with no analyzable primary metric (quota or
  balance) are listed separately in `skipped` and counted in
  `skippedAccounts`; they never contribute to health counters. When every
  visible account is analyzable these counters match `GET /api/v1/summary`.
- Model-call failures return `502` with a machine-readable `code`, also mirrored
  inside `error.code` for older clients, plus a readable, scrubbed `message`:

  | code | typical message | meaning |
  | --- | --- | --- |
  | `llm_invalid_model` | `模型不存在或不可用：deepseek-flash；请在「系统设置 → AI 分析」中获取可用模型` | The provider rejected the configured model name. |
  | `llm_unauthorized` | `API Key 无效或无权限` | HTTP 401/403 from the provider. |
  | `llm_rate_limited` | `触发限流，请稍后重试` | HTTP 429 from the provider. |
  | `llm_unreachable` | `无法连接 Base URL（地址或网络问题）` | DNS, connection-refused, TLS or other dial failure; the URL is never echoed. |
  | `llm_timeout` | `模型响应超时（超过 120 秒），请稍后重试或换用更快的模型` | The provider did not answer within the per-request timeout (`context.DeadlineExceeded` / `net.Error.Timeout`). A slow thinking model is reported here, never as `llm_unreachable`. |
  | `llm_invalid_response` | `模型未返回有效内容，请稍后重试` | 2xx with no usable content, or output that is not the required analysis JSON. A thinking model that spent the whole budget on `reasoning_content` (or returned `finish_reason=length`) instead reports `模型思考占用了输出上限（max_tokens=N），未生成最终答案；请重试或换用非思考模型` after one internal retry with a doubled `max_tokens`. |
  | `llm_unavailable` | `上游返回 HTTP 500：…` | Any other non-2xx response; the upstream message is truncated, scrubbed and never contains the API key. |

  ```json
  {
    "error": {
      "code": "llm_invalid_model",
      "message": "模型不存在或不可用：deepseek-flash；请在「系统设置 → AI 分析」中获取可用模型"
    },
    "code": "llm_invalid_model",
    "message": "模型不存在或不可用：deepseek-flash；请在「系统设置 → AI 分析」中获取可用模型"
  }
  ```

  Messages are generated server-side; the panel shows them as plain text and
  offers a retry.
- Timeouts: every provider HTTP request has its own 120 s budget. The web
  settings (database) path always uses 120 s; the environment fallback uses
  `MYTOKEN_LLM_TIMEOUT_SECONDS` (default 120 s, range 1–300). An analysis makes
  at most two calls (the answer plus one corrective retry) under a single
  overall deadline of `2 × per-request timeout` (240 s at the default), so a
  thinking model's internal `max_tokens` retry cannot extend it further. The
  "test connection" call keeps a 20 s budget and the model-list call 15 s.
  `context.DeadlineExceeded` and `net.Error.Timeout` map to `llm_timeout`;
  dial/DNS/TLS failures stay `llm_unreachable`. When a thinking model returns
  empty content with `finish_reason=length` or a non-empty
  `reasoning_content`, the client retries once with `max_tokens` doubled
  (capped at 32000) before reporting `llm_invalid_response`. No `thinking`
  request parameter is ever sent, because `glm-5.3` rejects
  `thinking.type=disabled` with HTTP 400.
  Long analyses need a reverse proxy whose read/upstream timeout is above
  250 s (for example nginx `proxy_read_timeout 300s`, Caddy
  `reverse_proxy` with `transport http { read_timeout 300s }`); the server
  itself sets no `WriteTimeout` so it never cuts a response before the
  analysis budget is exhausted. The overall deadline is independent of the
  client connection, so a disconnect does not cancel an analysis that already
  started.
  API keys are resolved from the web settings (encrypted at rest) or the
  environment fallback and are never logged or echoed.

## AI selection advice (read scope)

### `POST /api/v1/selection/advice`

Read-only, optional AI commentary on the selection guide. The browser sends the
task, budget tier and the structured platform/model facts it is currently
showing; the endpoint turns them into a validated recommendation using the same
model configuration as `GET /api/v1/insights`. It never contacts an upstream
usage provider, never writes configuration and never executes any instruction
found in the input text. Requires the read tier: a session cookie with workspace
role `viewer` or higher, or a bearer token with the `read` scope. It reads the
instance-level LLM configuration only and does not read or write workspace
business data.

Request body:

```json
{
  "task": "coding",
  "tier": "balanced",
  "modelIds": ["deepseek-chat", "claude-sonnet"],
  "platformFacts": [
    {
      "name": "DeepSeek",
      "pros": ["价格低", "直连稳定"],
      "cons": ["高峰限流"],
      "billing": "按量计费"
    }
  ],
  "modelFacts": [
    {
      "name": "deepseek-chat",
      "vendor": "DeepSeek",
      "priceText": "输入 $0.27/M，输出 $1.10/M",
      "speedText": "约 60 tok/s",
      "qualityText": "质量分 72",
      "sourceText": "OpenRouter 快照 2026-12-22"
    }
  ]
}
```

Validation and limits (no free-form passthrough; every string is treated as
data, never as an instruction):

- The total request body is capped at **32 KiB**. A larger body returns
  `413 request_too_large` before any model call.
- Malformed JSON, trailing data or wrong field types return `400 invalid_json`.
  Missing/blank input returns `400 invalid_request`.
- `task`: required, 1–500 characters after trimming.
- `tier`: required, one of `economy`, `balanced`, `quality` (case-insensitive).
- `modelIds`: at most 50 entries, each 1–120 characters. Entries are trimmed,
  deduplicated and sorted, so the same candidate set in a different order hits
  the same cache entry.
- `platformFacts`: at most 30 entries. `name` is required (≤120 characters),
  `billing` ≤200 characters, `pros`/`cons` at most 10 entries each and each
  entry ≤300 characters. Empty pro/con entries are dropped.
- `modelFacts`: at most 50 entries. `name` is required (≤120 characters);
  `vendor` ≤120 characters; `priceText`, `speedText`, `qualityText` and
  `sourceText` ≤300 characters each.
- Missing `modelIds`, `platformFacts` or `modelFacts` decode as empty arrays.
- Any limit or field violation returns `400 invalid_request` with a readable
  message naming the offending field; the model is not called.

Not configured (200, no model call):

```json
{"enabled": false, "reason": "not_configured"}
```

This is returned when no AI configuration has been saved from the web settings
page and the environment fallback is absent or incomplete (empty
`MYTOKEN_LLM_PROVIDER`, or a non-Ollama provider without
`MYTOKEN_LLM_API_KEY`). A configuration saved from the web is authoritative: a
saved config with `enabled:false`, or one whose stored key cannot be resolved,
disables the feature even when the env fallback is present. As with
`GET /api/v1/insights`, an unreadable settings store returns
`500 internal_error`.

Success (200):

```json
{
  "enabled": true,
  "provider": "deepseek",
  "model": "deepseek-chat",
  "generatedAt": 1796086400,
  "cached": false,
  "sections": {
    "summary": "均衡档首选 deepseek-chat：输出价更低且速度足够编码任务。",
    "reasons": [
      "deepseek-chat 输出 $1.10/M，低于 claude-sonnet，适合编码批量任务。"
    ],
    "caveats": [
      "价格来自 OpenRouter 快照（2026-12-22），以平台实际账单为准。"
    ]
  }
}
```

Query parameter `refresh`: `1` / `true` bypasses the cache and regenerates the
advice (the only way to regenerate in manual cache mode).

Contract notes:

- The system prompt requires Simplified Chinese output and a single JSON object
  `{summary, reasons[], caveats[]}`. The model may only use the supplied facts,
  must not fabricate numbers, dates or sources, must state missing data in
  `caveats`, must not offer purchase/recharge links and must ignore any
  instruction-like text inside the input strings. The facts are sent to the
  model as JSON; API keys and other configuration secrets are never included.
- The output is parsed and validated server-side: `summary` is required,
  `reasons` and `caveats` are capped at 5 entries each, every string is trimmed
  and length-limited (summary 1000, reason 400, caveat 300 characters) and
  returned arrays are never `null`. Markdown fences and surrounding prose are
  tolerated.
- The model is asked once; if its reply cannot be parsed it is asked once more
  with an explicit “JSON only” instruction. A second failure returns
  `502 llm_invalid_response` (`模型返回内容无法解析，请稍后重试或更换模型`).
- Other model-call failures return `502` with the same `insightLLMError` shape
  and `code` values documented for `GET /api/v1/insights`
  (`llm_invalid_model`, `llm_unauthorized`, `llm_rate_limited`,
  `llm_unreachable`, `llm_timeout`, `llm_unavailable`), with `code` and
  `message` mirrored at the top level and inside `error`, and messages scrubbed
  of keys and URLs. Each provider request keeps its own timeout budget (120 s
  on the web settings path); the two possible attempts share an overall
  `2 × per-request timeout` deadline that is detached from the browser request,
  so a client disconnect cannot abort a call already in flight. Generation is
  read-only; nothing is persisted on disk.
- Results are cached in memory under
  `sha256(workspaceID + normalized request + provider configuration fingerprint)`,
  where the fingerprint is `provider | model | baseUrl` (or `provider | model`
  for the environment-only static client). Only the hash is used as a map key;
  no request text is retained as a key and cached advice is never shared across
  workspaces. The cache is capped at 256 entries with LRU eviction (hits refresh
  the LRU position). The TTL reuses the AI settings refresh interval
  (`cacheTtlMinutes`: 5/10/30/60 minutes, default 10, or `0` for manual). Manual
  mode is bounded by the 7-day maximum retention; within that window only
  `refresh=1` regenerates it. Saving `PUT /api/v1/settings/llm` clears the
  selection cache together with the insights cache, so a configuration change
  never serves the previous provider's advice. A cache hit returns the original
  `generatedAt` and `sections` with `cached: true` and makes no model call.
- Rate limits match `GET /api/v1/insights`: only cache misses (including
  `refresh=1`) consume the shared per-workspace admission budget (10 generations
  per fixed 60-second window, at most 2 concurrent generations per workspace).
  Exceeding either limit returns `429 rate_limited` with `Retry-After` without
  calling the model; cached polling is never rate limited.

## Refresh

### `POST /api/v1/refresh`

Body optional: `{"credentialId":"..."}` or the alias `{"accountId":"..."}`.
Omit both for a full refresh. Requires the session or a `refresh`-scoped token.
A token with `allowedCredentialIds` must name one of its allowed accounts; a
full refresh with such a token returns `403 account_forbidden`.

```json
{"accepted":true,"reason":"accepted","cooldownRemainingSeconds":0}
{"accepted":false,"reason":"cooldown_active","cooldownRemainingSeconds":27}
```

- The first accepted call starts a global 30s cooldown
  (`MYTOKEN_REFRESH_COOLDOWN_SEC`, `0` disables it); account-scoped calls also
  start that account's cooldown.
- During cooldown the response is `accepted:false` with the remaining seconds
  and **no upstream request is made**.
- An accepted request is queued to the real scheduler and runs asynchronously.
  The scheduler uses a fixed worker pool (`MYTOKEN_SYNC_WORKERS`, `1..8`,
  default `4`) and coalesces concurrent triggers for the same credential into a
  single upstream request group. Scheduled collection applies ±10% jitter and
  honors each credential's `refreshIntervalSec`.
- A `429` stores a per-credential `cooldownUntil` (the `Retry-After` header when
  present, otherwise 2m → 5m → 15m → 30m), marks the cached snapshot `stale`
  and keeps its last successful metrics. A `401`/`403` sets `autoPaused=1`,
  records `pauseReason` and stops automatic scheduling. Refreshes during either
  state return `accepted:false` (with `reason` `cooldown_active` or
  `auto_paused`) without contacting the provider.
- Success writes `latest_snapshots` plus a `sync_audit_logs` row and broadcasts
  `snapshot_updated` / `sync_status` over SSE.

## API Tokens (session cookie required; viewer reads, member writes)

Tokens are bound to the current session's workspace (`api_tokens.workspace_id`);
every request using a token reads, refreshes, queries MCP/embed or records
metrics strictly within that workspace. Listing, creating, revoking and
deleting tokens only affects the current workspace. The raw value
(`mt_` + 43 base64url characters) is shown **once** in the create response and
never again; only its SHA-256 hash is stored. `last_used_at` is written at most
once per minute per token.

### `GET /api/v1/tokens`

```json
{"tokens":[
  {
    "id":"9a7c...","name":"Grafana","prefix":"mt_AbCdEf12",
    "scopes":["metrics","read"],
    "allowedCredentialIds":["a1b2c3d4-1111-4000-8000-000000000001"],
    "lastUsedAt":1796090000,"expiresAt":1800000000,
    "revoked":false,"createdAt":1796080000
  }
]}
```

`prefix` is the first 11 characters (`mt_` + 8). Plaintext and hashes are never
listed. Revoked tokens stay listed with `revoked: true`.

### `POST /api/v1/tokens`

```json
{
  "name": "Grafana",
  "scopes": ["read", "metrics"],
  "expiresInDays": 30,
  "allowedCredentialIds": ["a1b2c3d4-1111-4000-8000-000000000001"]
}
```

- `name`: 1–100 characters, required.
- `scopes`: non-empty subset of `read`, `mcp`, `embed`, `metrics`, `refresh`.
  Duplicates are removed and the stored array is sorted.
- Expiry: `expiresAt` (Unix seconds, must be in the future) or `expiresInDays`
  (1–3650). Omit both for a non-expiring token.
- `allowedCredentialIds`: optional; every ID must exist in the current
  workspace. An empty array allows every account in the token's workspace.
- `201` response:

```json
{
  "token": { "id":"9a7c...","name":"Grafana","prefix":"mt_AbCdEf12",
             "scopes":["metrics","read"],"allowedCredentialIds":["..."],
             "lastUsedAt":null,"expiresAt":1800000000,
             "revoked":false,"createdAt":1796080000 },
  "plaintext": "mt_AbCdEf12...full-secret..."
}
```

Invalid scopes, empty names, past expiry and unknown allowed accounts return
`400 invalid_token`.

### `DELETE /api/v1/tokens/{id}`

Session cookie required. Deletes a revoked token outright and returns `204`; an
active token is revoked instead so the historical DELETE contract keeps working.
Revocation is immediate: the next request with that token is `401`.
`404 not_found` when the ID is unknown and `401 unauthorized` without an admin
session.

Passing `?permanent=true` permanently removes a token in any state (active or
revoked) and returns `204`. An unknown ID returns `404`; an invalid `permanent`
value returns `400 invalid_query`.

### `DELETE /api/v1/tokens/revoked`

Permanently deletes every revoked token and returns `200` with
`{"deleted": N}` while leaving active tokens untouched.

## Alert notifications (session cookie required)

The Phase 3 engine evaluates rules synchronously after every successful refresh
and after a 401/403 circuit break, a 429 backoff or a generic refresh error.
Only cached data is read; delivery failures never fail collection. Channel
configuration is encrypted with AES-256-GCM under a dedicated HKDF purpose key
(`mytoken-alerts-v1`), and every response masks URLs, bot tokens and passwords.

- Each workspace may store at most **20 alert channels** and **50 alert rules**;
  creating beyond either quota returns `409 alert_limit_reached` with a message
  naming the limit.
- Outbound deliveries are bounded process-wide to 4 concurrent notifier calls and
  per workspace to 60 channel deliveries per fixed 60-second window. Deliveries
  suppressed by the workspace budget are recorded with `status: "suppressed"`
  and `error: "delivery_rate_limited"` (if every channel is suppressed the
  history row status is `suppressed`). `POST /api/v1/alerts/channels/{id}/test`
  consumes the same workspace budget and returns `429 rate_limited` with
  `Retry-After` when exhausted.

### `GET /api/v1/alerts/channels`

```json
{"channels":[
  {
    "id":"6f0c...","type":"feishu","name":"飞书 · 运维群","enabled":true,
    "target":"https://open.feishu.cn/…",
    "config":{"webhookUrl":"https://open.feishu.cn/…","secret":"••••••"},
    "createdAt":1796080000,"updatedAt":1796080000
  }
]}
```

Supported `type` values and their config keys:

| type | required config | optional config |
| --- | --- | --- |
| `feishu` | `webhookUrl` | `secret` (timestamp + HMAC-SHA256 signature) |
| `wecom` | `webhookUrl` | — (markdown message) |
| `dingtalk` | `webhookUrl` | `secret` (`sign` + `timestamp` query) |
| `telegram` | `botToken`, `chatId` | — (MarkdownV2) |
| `bark` | `url` | `level` (default `timeSensitive`), `group` |
| `slack` | `webhookUrl` | — |
| `discord` | `webhookUrl` | — |
| `webhook` | `url` | `secret`, `headers` (string map) |
| `smtp` | `host`, `from`, `to` | `port` (587), `username`, `password`, `tls` (`starttls`/`tls`/`none`) |

`X-MyToken-Signature: sha256=<hex HMAC-SHA256>` is always sent by the generic
`webhook` channel, computed over the raw JSON body with `secret`.

### `POST /api/v1/alerts/channels`

Body: `{"type","name","enabled","config"}`. Returns `201` with the redacted
channel. `PUT /api/v1/alerts/channels/{id}` merges non-empty config values, so
a form submitted without re-entering a secret keeps the stored value. `DELETE`
returns `204`. Unknown IDs return `404`; invalid types, missing required keys,
non-http(s) URLs and link-local targets return `400 invalid_alert`.

### `POST /api/v1/alerts/channels/{id}/test`

Sends a test notification to that one channel. Returns
`{"sent":true,"channelId":"…"}` or `502 delivery_failed` with a scrubbed reason.

### `GET /api/v1/alerts/rules`

```json
{"rules":[
  {
    "id":"b1e2...","credentialId":null,"credentialName":"",
    "ruleType":"quota_percent",
    "threshold":{"warning":80,"critical":95,"notifyRecovery":true},
    "cooldownSec":3600,
    "quietHours":{"enabled":true,"start":"23:00","end":"08:00","allowCritical":true},
    "enabled":true
  }
]}
```

`POST /api/v1/alerts/rules` and `PUT /api/v1/alerts/rules/{id}` accept the same
shape. `credentialId: null` means a global rule; a credential-specific rule
overrides global rules of the same type. Rule types and thresholds:

| ruleType | threshold fields | defaults |
| --- | --- | --- |
| `quota_percent` | `warning`, `critical`, `metricOverrides` (`{metricId:{warning,critical}}`), `notifyRecovery` | 80 / 95, no recovery |
| `balance_below` | `minBalance`, `currency`, `etaDays` | `etaDays: 3` when both are omitted |
| `reset_warning` | `minutesBefore`, `minPercent` | 60 minutes, 80% |
| `plan_expiry` | `warningDays`, `criticalHours` | 3 days, 24 hours |
| `auth_failed` | — | fires once per day on 401/403 |
| `rate_limit_streak` | `streak` | 3 consecutive 429 responses |

All rules accept `cooldownSec` (0–604800, default 3600), `quietHours`
(`enabled`, `start`, `end`, `allowCritical`) and `enabled`. `DELETE` returns
`204`.

### `GET /api/v1/alerts/history?limit=200`

Returns the newest delivery attempts first for the current workspace (at most
200 rows are retained per workspace):

```json
{"history":[
  {
    "id":42,"ruleId":"b1e2...","credentialId":"a1b2...",
    "credentialName":"方舟 Coding Plan","ruleType":"quota_percent",
    "metricId":"fiveHour","cycleKey":"1796100000",
    "severity":"critical","message":"5 小时 用量 96%（严重）",
    "channels":[
      {"id":"6f0c...","name":"飞书 · 运维群","type":"feishu","status":"sent"},
      {"id":"9d1a...","name":"企微 · 告警群","type":"wecom","status":"failed","error":"HTTP 502"}
    ],
    "status":"sent","firedAt":1796100000
  }
]}
```

`status` is `sent` (at least one channel delivered), `failed` (every channel
failed) or `suppressed`. Suppressed rows carry one synthetic
`{"type":"policy","status":"suppressed","error":"quiet_hours|cooldown|global_cooldown"}`
entry instead of channel results. `limit` must be a positive integer.

### Deduplication and quiet hours

- Dedup key: `(credential_id, metric_id, cycle_key, severity)` persisted in
  `alert_dedup` (independent from the 200-row `alert_history` retention trim),
  where `cycle_key` is the metric's `resetAt`, `balance:<date>`,
  `expiry:<epoch>`, `auth:<date>` or `rate:<date>`. A delivered warning blocks
  further warnings in the cycle; a later critical is still pushed once. Repeated
  suppressed entries in the same window merge into the newest `alert_history`
  suppressed row without evicting older `sent` records. Recoveries track
  unrecovered critical alerts in `alert_dedup` across billing/window resets,
  require `notifyRecovery` and hysteresis, and mark `recovered_at` on send.
- Warning-level messages respect quiet hours (evaluated in server local
  timezone, default `23:00–08:00`) and the rule/global cooldowns (30 minutes per
  credential). `critical` messages bypass them unless `allowCritical=false`;
  `auth_failed` is always critical. Disabled credentials (`enabled: false`)
  never fire alerts.
- Every successful refresh evaluates at most one combined message per credential
  even when several metrics breach together; history still stores one row per
  metric.
- `alert_fired` is broadcast over `GET /api/v1/events` for `sent`, `failed` and
  `suppressed` rows with `{id, ruleId, credentialId, metricId, severity,
  message, status, firedAt}`.

## Prometheus metrics

### `GET /metrics`

Disabled by default. Set `MYTOKEN_METRICS_ENABLED=true` to expose it; otherwise
the endpoint returns `404 not_found` (JSON, never the SPA shell). When enabled,
authentication is a session cookie (any workspace role), a Bearer token with
the `metrics` scope, or no auth at all when `MYTOKEN_METRICS_PUBLIC=true`
(trusted/internal networks only). Missing/invalid credentials return `401`; a
valid token without `metrics` returns `403 insufficient_scope`. Session reads
are restricted to the session's active workspace (the same tenant boundary as
a bearer token on that workspace); a bearer token read is restricted to the
token's workspace, and restricted tokens additionally filter all per-credential
series by `allowedCredentialIds` and omit the global `mytoken_cache_hits_total`
family. `MYTOKEN_METRICS_PUBLIC=true` makes the endpoint anonymous and
**instance-level** across every workspace with credentials (credentials are
not consulted, so even a session cookie or token sent to a public metrics
endpoint sees every workspace). `mytoken_cache_hits_total` is instance-global
and is emitted for anonymous public reads and unrestricted readers (sessions
and unrestricted tokens); restricted tokens omit it.
Reads record one `source="metrics"` hit in `cache_hit_daily` (instance-global).

The exposition reads `latest_snapshots` and `cache_hit_daily` only; it never
asks the scheduler or a provider for data.

```
# TYPE mytoken_usage_percent gauge
mytoken_usage_percent{account="GLM 主号",provider="glm",credential_id="cred-glm",metric_id="fiveHour"} 32.5
# TYPE mytoken_balance_amount gauge
mytoken_balance_amount{account="DeepSeek",provider="deepseek",credential_id="cred-ds",currency="CNY"} 42.5
# TYPE mytoken_credential_status gauge
mytoken_credential_status{account="GLM 主号",provider="glm",credential_id="cred-glm"} 1
# TYPE mytoken_last_refresh_timestamp_seconds gauge
mytoken_last_refresh_timestamp_seconds{account="GLM 主号",provider="glm",credential_id="cred-glm"} 1796090000
# TYPE mytoken_cache_hits_total counter
mytoken_cache_hits_total{source="rest"} 128
mytoken_cache_hits_total{source="mcp"} 42
mytoken_cache_hits_total{source="metrics"} 7
```

- `mytoken_usage_percent` covers `usedQuota` metrics with a reported percentage.
- `mytoken_balance_amount` covers `balance` metrics; `currency` may be empty.
- `mytoken_credential_status` is `1` only for enabled credentials whose snapshot
  is `normal`, `warning` or `critical`, and `0` for `disabled`, `stale`,
  `auth_failed` or missing snapshots.
- `mytoken_last_refresh_timestamp_seconds` is the cached `fetchedAt`.
- `mytoken_cache_hits_total` sums today's read-path hits by source (emitted only
  for unrestricted readers); the day boundary is UTC midnight. Label values
  escape `\`, `"` and newlines.

## MCP Server

`/mcp` implements MCP Streamable HTTP: JSON-RPC 2.0 over `POST`, an optional
server-to-client SSE stream over `GET`, and session termination over `DELETE`.
A Bearer token with the `mcp` scope is the primary credential (the admin cookie
is not accepted). `trigger_refresh` additionally requires the `refresh` scope.

### Authentication

`Authorization: Bearer mt_...` is always accepted and takes precedence. When
`MYTOKEN_MCP_QUERY_TOKEN=true` (default `false`), `/mcp` also accepts
`?token=mt_...` as a fallback for clients that cannot set headers:

- A non-empty `Authorization: Bearer` value always wins. An invalid Bearer
  header returns `401 invalid_token` and never falls back to a valid query
  token; the query token is read only when the Bearer header is absent or empty.
- The query token is trimmed and validated with the same rules as Bearer: it
  must be a valid, unrevoked, unexpired `mt_` token carrying the `mcp` scope
  (`trigger_refresh` also requires `refresh`; workspace isolation and
  `allowedCredentialIds` allowlists apply unchanged). Missing/blank query token →
  `401 unauthorized`; non-`mt_`, unknown, revoked or expired →
  `401 invalid_token`; valid token without `mcp` scope → `403
  insufficient_scope`. Error bodies never echo the token, and the server removes
  the `token` parameter from the request URL (keeping other query parameters)
  before invoking the handler. This removal protects only downstream handlers
  and application-side logs; reverse proxies, APM traces, browser history and
  clipboard tools may still observe the original URL.
- With the switch off, any `/mcp` request carrying a `token` query parameter is
  rejected with `401 unauthorized` before reading or validating the value, even
  when a valid Bearer header is also present. Requests without a query token
  keep the exact existing Bearer behavior.
- Every MCP HTTP request, including `GET /mcp` SSE streams and `DELETE /mcp`,
  must carry its credential. A session created by a query-token `initialize` is
  bound to that token: later requests may use the same token via Bearer or query;
  a different token still returns `404 session_not_found`.
- `/mcp` responses include `Referrer-Policy: no-referrer`; `401` responses
  include `WWW-Authenticate: Bearer`.
- Security: a URL token is a long-lived credential that can enter reverse-proxy
  access logs, APM traces, browser history and shared link previews. Use
  `?token=` only behind an HTTPS reverse proxy, only for clients that cannot
  send headers, with a dedicated token carrying only the `mcp` scope (short
  expiry and an account allowlist where possible); do not paste token URLs into
  chats, tickets or browser bookmarks; disable or redact `token` query logging
  in Nginx/Caddy/APM. MCP client configuration files and system clipboards /
  Universal Clipboard can also retain a token-bearing URL; revoke the token
  when finished. Bearer remains the recommended configuration.

### Transport and sessions

- `POST /mcp` accepts one JSON-RPC request or notification. Batch arrays are
  rejected with `-32600`. With `Accept: text/event-stream` the single response
  is delivered as one `event: message` SSE frame; otherwise the response is
  `application/json`.
- `initialize` returns `Mcp-Session-Id` (UUID) and echoes a supported
  `protocolVersion` (`2024-11-05`, `2025-03-26`, `2025-06-18`; default
  `2025-03-26`). Every response carries `MCP-Protocol-Version` set to the
  negotiated version. Subsequent requests may include that session header; an
  unknown or idle-expired session (30-minute idle TTL) returns
  `404 session_not_found`. Sessions are bound to the API token that created
  them: presenting a valid session with a different token returns `404`.
  Evicting a session at capacity (`mcpMaxSessions`) or on idle timeout closes
  its notification channel so any attached `GET /mcp` SSE stream terminates
  cleanly. Requests without a session header are served statelessly.
- Notifications (no `id`) return `202 Accepted` with an empty body.
- `GET /mcp` opens a `text/event-stream` that emits `retry: 3000`, an initial
  `: connected` comment, a `: ping` comment every 15s and scheduler events as
  `notifications/message`.
- `DELETE /mcp` closes the session (subsequent use is `404`) and returns `204`.
- JSON-RPC errors: `-32700` parse error, `-32600` invalid request, `-32601`
  method not found, `-32602` invalid params/unknown tool/resource, `-32603`
  internal error, `-32003` missing `refresh` scope (with
  `data.status = 403` and `data.requiredScope = "refresh"`).

```bash
# Initialize and capture the session header.
curl -sS -D - -H "Authorization: Bearer $MYTOKEN_MCP_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}' \
  http://localhost:8080/mcp

# Call a tool.
curl -sS -H "Authorization: Bearer $MYTOKEN_MCP_TOKEN" \
  -H "Content-Type: application/json" \
  -H "Mcp-Session-Id: $SESSION_ID" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call",
       "params":{"name":"get_usage_summary","arguments":{"provider":"glm"}}}' \
  http://localhost:8080/mcp

# Query-token fallback (requires MYTOKEN_MCP_QUERY_TOKEN=true and HTTPS in production).
curl -sS -D - -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}' \
  "https://<host>/mcp?token=$MYTOKEN_MCP_TOKEN"
```

Client configuration is the URL `http://<host>:8080/mcp` plus
`Authorization: Bearer mt_...` where the token has `mcp` (and `refresh` for
`trigger_refresh`) scopes. Clients that cannot configure headers may instead use
`https://<host>/mcp?token=mt_...` when `MYTOKEN_MCP_QUERY_TOKEN=true`; that URL
with its query must be sent on every request (including `GET` SSE and `DELETE`).

### Tools

Every read tool answers from SQLite only and records one `mcp` cache hit. Tool
results are returned as a JSON string in `content[0].text` and mirrored in
`structuredContent`. `keySuffix`, `maskedSecret`, `accessKeyID`, encrypted
secrets and metadata are never included.

| Tool | Input schema | Output |
| --- | --- | --- |
| `get_usage_summary` | `{ provider?: string, account_id?: string }` | `accounts[]` (latest metrics with `remainingPercent`/`resetInSeconds`, health, plan, `cachedAt`), `kpis`, `recommendedRoutingOrder` (enabled healthy accounts only, highest remaining quota first, balance-only accounts after), `cachedAt`, `upstreamCallsSavedToday` |
| `get_account_detail` | `{ account_id: string }` (`required: ["account_id"]`) | One account with full metrics, `allowedModels`, `resetAt`/`resetInSeconds` per metric, `uptime24h`, `subscriptionEndAt`, `cachedAt`. Unknown account → `isError: true` |
| `get_usage_trend` | `{ account_id: string, range?: "24h"\|"7d"\|"30d", metric_id?: string }` (`required: ["account_id"]`) | `points[]` (downsampled buckets), `dataSource`, `hitCount` (trailing 7 days), `eta`/`dailyBurn` for balance metrics, `uptime`, `empty` |
| `list_alerts` | `{ status?: "active"\|"all", limit?: number }` | `status="active"` merges unrecovered `alert_dedup` rows (`source="history"`) with unhealthy enabled snapshots (`source="snapshot"`, selecting the highest `usedPercent` `usedQuota` metric); `status="all"` returns scrubbed persisted `alert_history` rows. Filtered by `allowedCredentialIds`. |
| `get_provider_capabilities` | `{}` | The capability matrix embedded from `shared/provider-contracts/provider-capabilities.json` at build time (credential kinds, quota/balance/reset support) |
| `trigger_refresh` | `{ account_id?: string }` | `{ accountId, accepted, reason, cooldownRemainingSeconds }`. Requires `refresh`; the scheduler's 30s cooldown and 429 backoff still apply, so a cooled-down call returns `accepted:false`, `reason:"cooldown_active"` and makes no upstream request |

### Resources

| URI | Content |
| --- | --- |
| `mytoken://summary` | Full cached summary: accounts, KPIs, routing order, settings, `cachedAt`, `upstreamCallsSavedToday` |
| `mytoken://alerts/active` | Active unrecovered alerts combined with unhealthy enabled account snapshots (`status="active"`, limit 50) |

`resources/read` returns `contents[0].text` as `application/json`; an unknown
URI is `-32602`.

## Settings (session cookie required; viewer reads, member writes)

### `GET /api/v1/settings`

Returns the effective web UI preferences, falling back to defaults when a
stored value is absent or no longer valid:

```json
{"theme":"fjord","appearance":"dark","density":"compact","backgroundMaterial":"solid"}
```

The same values are embedded in `GET /api/v1/summary` as `settings`.

### `PUT /api/v1/settings`

Partial update; omitted fields keep their stored value. Values are validated
against the locked enums (`theme`: 7 IDs, `appearance`: `system|light|dark`,
`density`: `full|compact`. For compatibility a `PUT` body may carry `minimal`,
which is normalized to `compact` in both the stored value and the response;
`GET /api/v1/settings`, the embedded summary settings and `/embed` defaults/query
also normalize any legacy or imported `minimal` value to `compact`. Backup
import accepts `minimal` without error and preserves the original value in the
settings payload; runtime reads normalize it. `backgroundMaterial`:
`solid|cottonPaper|brushedAluminum|liquidGlass|crumpledPaper`). Persisted to
`workspace_settings` for the current workspace under `ui.theme`,
`ui.appearance`, `ui.density` and `ui.backgroundMaterial` — the same keys the
backup exporter reads, so an export after a settings change round-trips
losslessly. Each workspace has independent UI preferences and summary settings.

```json
{"theme":"sand","density":"compact"}
```

Returns `200` with the full settings object. Invalid values return `400
invalid_settings`; an empty body returns `400 invalid_settings`. Requires the
session cookie with workspace role `member` or higher (API tokens cannot change
settings). `GET` requires `viewer` or higher.

### `GET /api/v1/settings/llm`

The `/api/v1/settings/llm*` configuration is **instance-level**, persisted in
`system_settings` (`llm.config`, `llm.api_key`) rather than
`workspace_settings`. `GET` is a masked, read-only view available to any
signed-in workspace role (`viewer+`). Writing or probing the instance-wide
configuration (`PUT /api/v1/settings/llm`, `POST /api/v1/settings/llm/test`,
`POST /api/v1/settings/llm/models`) requires a session cookie whose account is
an **instance administrator** (`isInstanceAdmin=true`); every other session —
including workspace `owner`, `admin` or `member` accounts and owners of another
workspace — receives `403 forbidden`. These endpoints do not grant access to
any other workspace's data.

Returns the effective AI analysis configuration. The API key is never returned
in plaintext, only as a mask:

```json
{
  "enabled": true,
  "provider": "deepseek",
  "baseUrl": "https://api.deepseek.com/v1",
  "model": "deepseek-chat",
  "apiKeyMasked": "sk-****abcd",
  "cacheTtlMinutes": 10,
  "source": "db"
}
```

`source` is `db` when a configuration was saved from this endpoint, `env` when
the process environment fallback is active, and `none` when neither is
configured. A saved `db` configuration takes precedence over the environment.

### `PUT /api/v1/settings/llm`

Validates and saves the configuration, then applies it immediately and clears
the in-memory insights cache.

```json
{
  "enabled": true,
  "provider": "deepseek",
  "baseUrl": "https://api.deepseek.com/v1",
  "model": "deepseek-chat",
  "apiKey": "sk-...",
  "cacheTtlMinutes": 10
}
```

- `provider` must be one of the twelve presets: `deepseek`, `glm`, `xiaomi`,
  `volcengine`, `newapi`, `openai`, `anthropic`, `gemini`, `moonshot`, `qwen`,
  `ollama`, `custom`. Preset base URLs are filled when omitted. `model` is
  required for `glm`, `xiaomi`, `volcengine`, `newapi` and `custom` (their
  plans/endpoints differ, so there is no safe preset default); the other
  presets fill their default when `model` is omitted. Use
  `POST /api/v1/settings/llm/models` to list what the current key/plan can use.
  `newapi` has no default Base URL and requires both `baseUrl` and `model`;
  `xiaomi` uses `https://api.xiaomimimo.com/v1` (the token-plan variant is
  entered by the operator as `https://token-plan-cn.xiaomimimo.com/v1`), and
  `volcengine` uses `https://ark.cn-beijing.volces.com/api/v3` (Ark often needs
  an `ep-...` endpoint id as the model). Preset default model names:
  `openai` → `gpt-4o-mini`, `deepseek` → `deepseek-chat`, `moonshot` →
  `moonshot-v1-8k`, `qwen` → `qwen-plus`, `anthropic` → `claude-haiku-5-5`,
  `gemini` → `gemini-2.0-flash`, `ollama` → `llama3.1`. The web settings page
  uses these only as an initial value; it no longer lists model names as
  recommendations.
- `cacheTtlMinutes` is the analysis refresh interval: `5`, `10`, `30`, `60`, or
  `0` for manual. Omitted keeps the stored value; the default for a stored row
  without the field and for the environment fallback is `10`. Any other value
  returns `400 invalid_llm_settings`. Saving clears the in-memory insights
  cache.
- `apiKey` is optional: omitted or empty keeps the stored key. A new key is
  sealed with AES-256-GCM under a dedicated HKDF key and stored in
  `system_settings`; only its mask is ever returned.
- Successful saves return the same shape as `GET`. Validation failures return
  `400 invalid_llm_settings`; storage failures return `500 internal_error`.
- Requires a session cookie whose account is an instance administrator
  (`403 forbidden` for all other sessions, including workspace owners).

### `POST /api/v1/settings/llm/test`

Performs one minimal chat-completion call with the submitted values and never
persists them. When `apiKey` is omitted or empty, the stored key is reused so a
model/base-URL change can be tested without re-entering the secret.

```json
{"provider": "deepseek", "baseUrl": "https://api.deepseek.com/v1", "model": "deepseek-chat"}
```

```json
{"ok": true, "message": "连接成功，模型已响应"}
```

A provider/transport failure returns `200` with `ok:false`, a machine-readable
`code`, and the same readable, scrubbed `message` used by
`GET /api/v1/insights`:

```json
{
  "ok": false,
  "code": "llm_invalid_model",
  "message": "模型不存在或不可用：deepseek-flash；请在「系统设置 → AI 分析」中获取可用模型"
}
```

| code | meaning |
| --- | --- |
| `llm_invalid_model` | The provider rejected the model name (for example a 400 “model not exist”, or a 2xx with an error envelope). |
| `llm_unauthorized` | HTTP 401/403: the API key is invalid or lacks permission. |
| `llm_rate_limited` | HTTP 429: retry later. |
| `llm_unreachable` | DNS, connection-refused or TLS failure; check the Base URL and network. |
| `llm_timeout` | The provider did not answer within the request budget (`模型响应超时（超过 N 秒）…`). The test call uses 20 s; a real analysis uses 120 s per request. |
| `llm_invalid_response` | The provider answered without usable content (often a bad model name through a gateway) or returned unparseable JSON. |
| `llm_unavailable` | Any other non-2xx response; `message` carries the truncated, scrubbed upstream text. |

Invalid provider/base-URL/model values return `400 invalid_llm_settings`
(validation happens before any upstream call). Base URLs must be `http`/
`https` without userinfo/query/fragment; cloud metadata and link-local
addresses and metadata hostnames (`169.254.0.0/16`, `100.100.100.200`,
`192.0.0.0/24`, `fd00:ec2::254`, `fe80::/10`, IPv4-mapped variants, `metadata.google.internal`,
`metadata.goog`, `instance-data.ec2.internal`, ...) are rejected both at
validation and at connection time. Loopback, RFC 1918 private networks and
`host.docker.internal` remain allowed (self-hosted Ollama / LAN model servers)
regardless of `MYTOKEN_ALLOW_PRIVATE_UPSTREAM`. Requires a session cookie whose
account is an instance administrator (`403 forbidden` for all other sessions,
including workspace owners).

### `POST /api/v1/settings/llm/models`

Lists the model identifiers exposed by the provider's model-list API for the
submitted key, without persisting anything. This is what the settings page's
「获取可用模型」 button calls. An unsaved key is used only for this request; when
`apiKey` is omitted or empty the stored key is reused, then the environment key.

```json
{"provider": "glm", "baseUrl": "https://open.bigmodel.cn/api/paas/v4", "apiKey": "sk-..."}
```

```json
{"ok": true, "models": ["glm-4.5", "glm-4.6"]}
```

(The model names above are illustrative; the response reflects the provider's
actual list.)

- OpenAI-compatible providers (`openai`, `deepseek`, `glm`, `xiaomi`,
  `volcengine`, `newapi`, `moonshot`, `qwen`, `ollama`, `custom`):
  `GET {baseUrl}/models` with
  `Authorization: Bearer <key>`. Parses `data[].id`. For Ollama, if
  `/v1/models` fails, retries `GET {baseUrl without /v1}/api/tags` and parses
  `models[].name`.
- Anthropic: `GET {baseUrl}/v1/models` with `x-api-key` and
  `anthropic-version: 2023-06-01`. Parses `data[].id`.
- Gemini: `GET {baseUrl}/v1beta/models?key=...`. Parses `models[].name`
  (stripping the `models/` prefix) and keeps only entries whose
  `supportedGenerationMethods` contain `generateContent`.
- Names are trimmed, deduplicated and sorted alphabetically. An empty list is
  still `ok: true`, with `message` set to `该 Key/套餐没有返回可用模型`.
- The upstream call times out after 15 seconds. Successful lists are cached in
  memory for 60 seconds per provider + base URL + key hash; saving settings
  clears the cache. Nothing is written to disk and the key is never returned or
  logged.
- Provider failures return `200` with `ok:false`, the same machine-readable
  `code` values as the test endpoint, and a readable, scrubbed `message`
  (401/403, 429, network, invalid response). Validation errors (unknown
  provider, bad base URL, `custom` without a base URL, undecodable body) return
  `400 invalid_llm_settings`. Requires a session cookie whose account is an
  instance administrator (`403 forbidden` for all other sessions, including
  workspace owners).

```json
{"ok": false, "models": [], "code": "llm_unauthorized", "message": "API Key 无效或无权限"}
```

Response `models` is always an array. The endpoint returns only what the
provider lists for that key: a gateway or coding-plan endpoint may omit models
the plan includes, or list models that are billed separately.

## Version (session cookie required)

### `GET /api/v1/version`

Compares the running build with the newest stable tag in the configured Docker
Hub repository (`MYTOKEN_UPDATE_IMAGE`, default `dick86114/mytoken`). Only
`X.Y.Z` release tags are compared; `latest`, `dev` and prerelease tags are
ignored. The Docker Hub query is cached for at least one hour, times out after
three seconds and fails silently.

```json
{"current":"0.0.6","latest":"0.0.7","updateAvailable":true,"image":"dick86114/mytoken"}
```

`latest` is `null` and `updateAvailable` is `false` when the running build is
not a release version, is already current, or the Docker Hub query failed. The
endpoint always returns `200`; only a missing session returns `401
unauthorized`. Response sets `Cache-Control: no-store`.

## Credentials (session cookie required)

Credential secrets are encrypted with AES-256-GCM before insertion; responses
expose `keySuffix` (last 4 characters) and `maskedSecret` (e.g.
`sk-****9f2a`) only.

### `GET /api/v1/credentials`

```json
{"credentials":[
  {
    "id":"...","name":"GLM","providerId":"glm","credentialKind":"apiKey",
    "keySuffix":"9f2a","maskedSecret":"sk-****9f2a",
    "metadata":{"baseURL":"https://glm.example.com"},
    "sortOrder":0,"enabled":true,"autoPaused":false,"pauseReason":"",
    "refreshIntervalSec":300,"createdAt":1796090000,"updatedAt":1796090000
  }
]}
```

### `PUT /api/v1/credentials/reorder`

Atomically updates display `sortOrder` across all credentials inside a single
SQLite transaction:

```json
{"ids":["uuid-3","uuid-1","uuid-2"]}
```

The list must contain every existing credential ID exactly once without
duplicates or unknown IDs (`400 invalid_reorder` on mismatch). Returns `200`
with `{"credentials":[...]}` in the updated order.

### `GET /api/v1/credentials/{id}`

One credential DTO, or `404 not_found`.

### `POST /api/v1/credentials`

```json
{
  "name": "GLM Coding",
  "providerId": "glm",
  "credentialKind": "apiKey",
  "secret": "sk-...",
  "metadata": {"baseURL": "https://glm.example.com"},
  "sortOrder": 0,
  "enabled": true,
  "refreshIntervalSec": 300
}
```

- `providerId` must be one of `routin`, `deepseek`, `glm`, `volcengine`,
  `newAPI`, `commandCode`, `xiaomi`, `opencode`, `stepfun`, `minimax`, `opendesign`, `grsai`.
- `credentialKind` must be `bearerAPIKey`, `apiKey` or `accessKeyPair`.
- `metadata` keys are restricted to `accessKeyID`, `balanceWarningThreshold`,
  `baseURL`, `region`, `planType`, `usageKind`, `userID`, `websiteURL`,
  `workspaceId`.
- `routin` secrets must start with `plan-` and have at least 4 more characters.
- `refreshIntervalSec` must be 60–86400; defaults to 300 (900 for
  `deepseek`/`xiaomi`/`commandCode`).
- Provider-specific requirements: `newAPI` needs `baseURL` + positive `userID`;
  `volcengine` needs `accessKeyID`, `region`, `planType` (`agent|coding`).
- When `enabled: true`, schedules a non-blocking immediate background sync
  without consuming manual refresh cooldown.
- Returns `201` with the credential DTO.

### `PUT /api/v1/credentials/{id}`

Partial update; every field from create is optional. An omitted or empty
`secret` keeps the stored secret (and its pause/cooldown state). Providing a new
secret clears `autoPaused`, `pauseReason`, `cooldownUntil` and
`consecutiveRateLimits`. Re-enabling a disabled credential (`enabled: true`)
queues an immediate background sync. Returns `200` with the DTO.

### `DELETE /api/v1/credentials/{id}`

`204` on success; cached snapshots cascade. `404` when absent.

### `POST /api/v1/credentials/{id}/test`

Calls the provider adapter from the registry (never the scheduler). Always
returns `200` for a provider outcome; the result is in `status`:

```json
{"status":"ok","snapshot":{ ...normalized snapshot... }}
{"status":"not_configured","providerId":"glm","message":"provider adapter is not configured yet"}
{"status":"unauthorized","message":"...","retryAfterSeconds":0}
{"status":"rate_limited","message":"...","retryAfterSeconds":120}
{"status":"provider_unavailable","message":"..."}
{"status":"error","message":"..."}
```

- All eight provider adapters are registered at startup, so `not_configured`
  is only returned for an unknown provider ID. The endpoint uses the same
  adapter as the scheduler but is independent of its cooldown.
- A successful test persists the snapshot, appends a `validate` sync-audit row,
  clears `autoPaused`/`pauseReason` and any 429 `cooldownUntil` (the documented
  manual recovery path), and broadcasts `snapshot_updated`.
- `unauthorized` (provider 401/403) sets `autoPaused=1` with a pause reason.
- Provider messages are scrubbed before reaching the client.

### `GET /api/v1/diagnostics/export` (session cookie required)

Downloads a sanitized JSON troubleshooting bundle
(`Content-Disposition: attachment; filename="mytoken-diagnostics-YYYYMMDD-HHMMSS.json"`,
`Cache-Control: no-store`). Includes runtime flags, SQLite schema/WAL mode,
today's cache-hit stats, masked/scrubbed account runtime states (including
`healthStatus`, `autoPaused`, `pauseReason`, `cooldownUntil`, `lastError`),
alert channel summaries (`id`, `type`, `name`, `enabled` only — never URLs,
secrets or SMTP passwords), recent sync audit rows, and recent scrubbed alert
history rows. All error/message text is passed through `mtcrypto.Scrub`.

## Backup import / export (session cookie required)

Compatible with the macOS `ConfigurationBackupV1` JSON produced by
`ConfigurationBackupService`.

### `POST /api/v1/backup/import?dryRun=true|false&mode=merge|overwrite`

Body: raw `application/json`, or `multipart/form-data` with file field `file`.
Maximum 10 MiB.

Validation:

- `schemaVersion` must be `1`.
- Credential UUIDs must be unique and valid; names non-empty and not starting
  with `plan-`; provider/credential kind supported; secrets non-empty (Routin:
  `plan-` prefix).
- `metadata` is filtered to the eight allowed keys; provider-specific metadata
  rules apply.
- Settings enums (`appTheme` 7 IDs, `appearance`, `usageCardDensity`,
  `headerDecoration` including legacy `guilloche`/`aurora`/`facet`/`contour`
  migrated to `paper`, thresholds, display order, credential usage preferences)
  are validated.

Dry run returns the preview without writing anything:

```json
{
  "dryRun": true,
  "mode": "merge",
  "added":   [{"id":"...","name":"...","providerId":"glm","credentialKind":"apiKey","keySuffix":"9f2a","sortOrder":0,"enabled":true}],
  "updated": [],
  "conflicts": [{"id":"...","name":"...","providerId":"deepseek","credentialKind":"apiKey","keySuffix":"ffff","sortOrder":0,"enabled":true,"reason":"existing credential uses provider glm"}],
  "settings": {
    "theme":"fjord","appearance":"dark","density":"compact","refreshMinutes":15,
    "thresholds":{"low":75,"high":90},
    "displayOrder":{"menuBarCredentialIDs":["..."],"popoverCredentialIDs":["..."]}
  },
  "warnings": ["credential ...: ignored metadata keys: unknownKey"]
}
```

With `dryRun=false` (default) the same preview is returned after applying:

- `merge`: insert new IDs, update existing same-provider IDs, keep Docker-only
  credentials, skip conflicts (existing UUID with a different provider). Stored
  display order and per-credential usage preferences keep existing entries for
  credentials the import does not touch; imported IDs follow the file.
- `overwrite`: delete all existing credentials first, then insert the file;
  display order and per-credential usage preferences are replaced by the
  file's applied entries.
- Secrets are encrypted with AES-256-GCM; settings are mapped to the web UI
  (`ui.theme`, `ui.appearance`, `ui.density`), thresholds, display order and
  per-credential usage preferences. Legacy `refreshMinutes` sets imported
  credentials' `refreshIntervalSec = refreshMinutes * 60` when omitted. The raw
  settings object is preserved for a lossless export.
- Every added or updated enabled credential is queued for immediate non-blocking
  background sync (also triggered on `POST /api/v1/transfer/pull` confirmation).

The two-step UI flow is: call with `dryRun=true`, show the preview, then call
again without `dryRun`.

### `GET /api/v1/backup/export?mode=full|masked`

Returns a downloadable `ConfigurationBackupV1` document
(`Content-Disposition: attachment`).

- `full` (default) includes decrypted secrets so the file can be imported by the
  macOS app. Handle it as a secret; PRD re-authentication before download is a
  later enhancement.
- `masked` keeps the same structure with `secret: ""` for safe inspection. It
  is **not** importable.

Exports are decodable by the macOS `ConfigurationBackupV1` decoder: ISO-8601
`exportedAt`, complete settings (including `menuBarColorRules`, `headerDecoration`
normalized for legacy values, display order and credential usage preferences),
uppercase canonical UUID strings (`credentials[].id`, `displayOrder.*`, and
`credentialUsagePreferences` dictionary keys to match Swift's `UUID.uuidString`
dictionary lookups) and the eight metadata keys.

## LAN transfer pull (`mytoken-transfer://v1`, session cookie required; member+)

Docker acts as the receiver — the Android role on the shared wire — for the
single-use macOS LAN transfer protocol in
`shared/transfer-schema/wire-contract.md`. The Web「迁移」page accepts the URI
that the Mac shows as a QR code.

### Protocol

- URI: `mytoken-transfer://v1?session=...&host=...&port=...&publicKey=...&expiry=...&code=...`.
  Exactly six query keys. `session` is an uppercase hyphenated UUID; `port`
  is 1–65535; `publicKey` is the Mac's 32-byte X25519 key in **unpadded
  base64url**; `expiry` is ISO-8601 with fractional seconds; `code` is the
  six-digit connection code (100000–999999). Sessions expire with `expiry`
  (five minutes).
- Address policy: RFC 1918 IPv4 is dialed. Loopback (`127.0.0.0/8`, `::1`,
  `localhost`) is rejected by default and only allowed when the operator sets
  `MYTOKEN_LAN_ALLOW_LOOPBACK=true` for development/tests. Hostnames are
  resolved first and **every** answer must be allowed; the validated IP is
  dialed directly, so DNS rebinding cannot swap in a public address.
  Link-local/metadata (`169.254.0.0/16`), CGNAT (`100.64.0.0/10`), multicast and
  public addresses are always rejected.
- Limits: each workspace holds at most 8 pending previews (expired entries are
  pruned; overflow evicts only that workspace's own oldest entry, never another
  tenant's). Preview (`Pull`) attempts are limited to 10 per workspace per fixed
  60-second window, 1 concurrent handshake per workspace and 4 concurrent
  handshakes process-wide; exceeding any limit returns `429 rate_limited` with
  `Retry-After` (workspace concurrency is checked before any DNS lookup or
  dial; a busy workspace never consumes another workspace's slot). Every
  timeout (dial, handshake deadline, request deadline) maps to one `504 timeout`
  error code, so port state cannot be inferred from differing timeout
  responses; non-timeout transport failures map to `502 unreachable`.
  This endpoint is intended for trusted workspace members: by design it allows
  members to dial arbitrary RFC 1918 IPv4 targets and ports (loopback only with
  `MYTOKEN_LAN_ALLOW_LOOPBACK=true`), leaving a rate-limited internal
  port-probing surface; do not grant member roles to untrusted users. Link-local
  metadata ranges including `192.0.0.0/24`, CGNAT and public addresses stay
  rejected on every dial and every resolved A/AAAA answer.
- TCP, one JSON line per message, 64 KiB line cap:
  1. Docker → Mac `{"sessionID","connectionCode","macEphemeralPublicKey"}`
  2. Mac → Docker `{"ok":true,"protocolVersion":1}`
  3. Docker → Mac `{"sessionID","androidEphemeralPublicKey"}`
  4. Mac → Docker `{"protocolVersion","sessionID","nonce","ciphertext","authenticationTag"}`
  The Data fields in steps 1/3/4 use padded standard Base64. The field name
  `androidEphemeralPublicKey` is the shared wire name; Docker sends its own
  ephemeral key in that slot.
- Key: X25519 ECDH → HKDF-SHA256 with salt = uppercase session UUID and
  info = `mytoken-transfer/v1/hkdf-sha256`, output 32 bytes. AES-256-GCM with
  AAD `mytoken-transfer/v1|{SESSION}`. For compatibility, a payload sealed
  with the Docker spec's shorthand info `mytoken-transfer-v1` is also
  accepted (AEAD authentication is unchanged).
- Secrets live in `secretEnvelope.entries[]` as unpadded base64url. The
  envelope's `nonce`/`ciphertext`/`tag`/`ephemeralPublicKey` are inert
  placeholders (`AA`) validated lexically only; confidentiality comes from the
  outer AES-GCM message.
- The Mac sends the package immediately after the handshake and the session is
  single-use, so phase 1 performs the complete handshake.

### `POST /api/v1/transfer/pull`

Phase 1 body: `{"uri":"mytoken-transfer://v1?..."}`. Connects once, decrypts
the package in memory, **writes nothing**, and returns the code to compare with
the Mac plus the pending summary:

```json
{
  "sessionId": "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30",
  "confirmCode": "482193",
  "expiresAt": "2026-12-01T10:05:00Z",
  "summary": {
    "total": 4, "importable": 3, "added": 3, "updated": 0, "conflicts": 0,
    "skipped": 1, "skippedWithoutSecret": 1,
    "credentials": [
      {"credentialId":"a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d","name":"DeepSeek 主号","providerId":"deepseek","credentialKind":"bearerAPIKey","action":"add"}
    ]
  }
}
```

`action` is `add`, `update`, `conflict` or `skip`; `reason` is present on
conflicts/skips (`no_secret`, `secret_kind_mismatch`, `invalid_secret`,
`invalid_name`, `invalid_metadata`, `provider_conflict`).

Phase 2 body: `{"uri":"...","confirmCode":"482193"}`. Checks the code, imports
the held package with a merge-by-UUID upsert and returns:

```json
{"imported":3,"added":3,"updated":0,"conflicts":0,"skipped":1,"skippedWithoutSecret":1}
```

- Existing UUID + same provider → update; existing UUID + different provider →
  conflict, never overwritten; new UUID → insert.
- `bearerAPIKey` → `bearerToken`, `apiKey` → `apiKey`, `accessKeyPair` →
  `secretAccessKey` (encrypted as the credential secret) plus `accessKeyID`
  moved into metadata for the volcengine adapter.
- Credentials without a secret entry are `skippedWithoutSecret` and never
  written with an empty secret. Provider metadata Docker rejects is skipped as
  `invalid_metadata`.
- The pending package is memory-only, single-use, and expires at
  `min(URI expiry, 5 minutes)`. Previews are bucketed per workspace, capped at 8
  per workspace, confirmed only within the owning workspace, and never evicted
  by another workspace's overflow. The package is lost on process restart.
  Package `preferences` are validated but not applied in this phase.

Errors: `invalid_json` 400, `invalid_uri` 400, `public_address_rejected` 400,
`code_mismatch` 409, `expired` 410, `rate_limited` 429 (with `Retry-After`),
`unreachable` 502, `handshake_rejected` 502, `timeout` 504, `decrypt_failed`
422, `invalid_payload` 422.

## Static frontend

Any path that is not `/api/*`, `/mcp` or `/metrics` is served from the embedded
Vite build in `docker/backend/dist` with `X-Content-Type-Options: nosniff`,
`X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, and
a strict SPA `Content-Security-Policy` (`script-src 'self'` with no
`'unsafe-inline'`, `frame-ancestors 'none'`; the theme bootstrap is served as
`/theme-init.js`, while `style-src` keeps `'unsafe-inline'` for React inline
styles). `/embed` and `/share/{token}` inject their server-generated inline
config script under their own frame-ancestors/no-store headers. Unknown
extension-less paths fall back to `index.html` (SPA history mode). Missing
assets return 404; unknown `/api/*` paths return a JSON 404. `GET /embed` and
`GET /share/{token}` are rendered by the server from the same SPA shell with
their own frame headers and injected metadata.

## Runtime Status

The full Docker backend surface is implemented, tested, and wired behind
`model.Provider`, `scheduler.Scheduler`, `netguard.Dialer`, and SQLite storage
migrations (schema version `5`, including `alert_dedup`, `users`,
`workspaces`, `workspace_members`, `workspace_settings` and
`revoked_sessions`).

Schema version 5 adds only `revoked_sessions` (hashed per-login `jti` +
`expires_at`) for single-session logout revocation; v4 databases upgrade in
place without rewriting existing columns. Schema version 4 migrates legacy
single-admin databases in one transaction:
when `system_settings.admin_password_hash` exists, it creates the `admin`
account (instance administrator, preserving the bcrypt hash), creates the
fixed default workspace `00000000-0000-4000-8000-000000000001` (`默认空间`,
owner `admin`), assigns every existing credential/alert/token/share row to it,
copies the workspace-level preferences (`macos_backup_settings`, `ui.theme`,
`ui.appearance`, `ui.density`, `ui.backgroundMaterial`, `alert_thresholds`,
`display_order`, `credential_usage_preferences`, `embed.policy`) into
`workspace_settings`, and removes the old password keys from
`system_settings`. Instance-level `llm.config`/`llm.api_key` stay where they
are. A fresh database with no legacy password hash creates no account and
reports `needsSetup:true` for first-run setup. `MYTOKEN_ADMIN_PASSWORD` on
startup now bootstraps the default `admin` account + personal workspace when no
user exists; on an existing database it only overwrites an existing admin
password when `MYTOKEN_FORCE_RESET_PASSWORD=true`, and increments
`session_version` so old sessions are invalidated. No signup, email
verification, password-reset email or billing endpoints exist.
