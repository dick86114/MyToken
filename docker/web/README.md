# MyToken Web (Docker Edition)

Phase 2 web client for the MyToken Docker service. React 18 + TypeScript + Vite +
Tailwind CSS. The production build is written to `../backend/dist` so the Go
server can package it with `embed.FS`. Phase 2 adds the trends page and the
`MCP & API` page (token management, MCP/REST access snippets and an online tool
debugger).

## Commands

```bash
pnpm install
pnpm dev      # Vite dev server, mock fixtures by default (.env.development)
pnpm lint     # tsc --noEmit
pnpm test     # vitest
pnpm build    # tsc --noEmit + production bundle → ../backend/dist
```

Use a real backend during development with `VITE_MOCK=0 pnpm dev` (the Vite
server proxies `/api`, `/healthz`, `/metrics` and `/mcp` to
`http://127.0.0.1:8080`, override with `VITE_DEV_API_TARGET`).

Mock mode is explicit: when enabled the sidebar and status bar read 「演示数据」
and no EventSource is opened, so the UI never implies a live connection. All
mock names, key suffixes and amounts are fabricated. The mock bundle is only
produced when `VITE_MOCK=1` is set at build time.

## Preview parameters

`?theme=default|amber|obsidian|fjord|celadon|sand|iris&mode=system|light|dark&density=full|compact`

These parameters are useful for visual QA and are honoured over stored
preferences for the current load (the same shape later serves `/embed`).

## API contract used by the client

The client is aligned with `docker/backend/API.md` (the Go worker's published
Phase 1 contract). Reads stay tolerant: `src/api/normalize.ts` also accepts
camelCase/snake_case aliases, `data`/`result` envelopes, and JSON-string
columns (`metrics_json`, `metadata_json`).

| Call | Request | Response |
| --- | --- | --- |
| `GET /api/auth/session` | cookie | `{authenticated, needsSetup}`; 401 = signed out |
| `POST /api/auth/login` | `{password}` | session; 401 invalid credentials, 429 locked, 409 setup required |
| `POST /api/auth/setup` | `{password}` | session (first-run initialisation) |
| `GET /api/v1/summary` | cookie | `{accounts[], kpis{total,enabled,warning,critical,stale}, settings, refreshedAt}` |
| `GET /api/v1/accounts/:id` | cookie | account DTO or `404 not_found` |
| `GET /api/v1/events` | cookie, SSE | `ready` / `snapshot_updated` / `sync_status` / `alert_fired` |
| `POST /api/v1/refresh` | `{credentialId?}` / `{accountId?}` | `{accepted, reason, cooldownRemainingSeconds}` |
| `POST /api/v1/backup/import?dryRun=true` | raw `ConfigurationBackupV1` JSON | `{dryRun, mode, added[], updated[], conflicts[], settings?, warnings?}` |
| `POST /api/v1/backup/import?mode=merge\|overwrite` | same JSON | same preview after applying |
| `GET /api/v1/backup/export?mode=full\|masked` | cookie | downloadable `ConfigurationBackupV1` |
| `PUT /api/v1/settings` | `{theme, appearance, density}` | persisted settings |
| `GET /api/v1/tokens` | cookie | `{tokens[]}` with prefix, scopes, expiry, last use and revoked state |
| `POST /api/v1/tokens` | `{name, scopes, expiresInDays?, allowedCredentialIds?}` | `{token, plaintext}` — plaintext shown once |
| `DELETE /api/v1/tokens/:id` | cookie | `204`, token rejected immediately |

Settings arrive inside `GET /api/v1/summary` and are applied once when this
browser has no stored preference. `PUT /api/v1/settings` persists a partial
update. All requests use the same-origin session cookie
(`credentials: include`); any 401 raises a global sign-out event.

## MCP & API page

`/pages/mcp` contains:

- Token list and creation (scopes, expiry, optional account allowlist) plus the
  one-time plaintext reveal, revoke action, and a secondary "复制带 Token 的 URL"
  button available only while the one-time plaintext is visible. The copied URL
  is built from the current MCP endpoint (`window.location.origin` + `/mcp`) and
  shows a short security hint (URL credentials enter proxy logs/browser history;
  use a dedicated `mcp`-only token and enable `MYTOKEN_MCP_QUERY_TOKEN` on the
  server, default off). The plaintext URL is never written to storage, history
  or the address bar; MCP client configuration files and system clipboards /
  Universal Clipboard can still retain a token-bearing URL, so revoke the token
  when finished.
- A copyable MCP client snippet for `POST /mcp` with the `Authorization` header,
  and the REST endpoint/scope table.
- An online tool debugger that sends one JSON-RPC `tools/call` with the pasted
  `mt_` token and shows the raw result or JSON-RPC error. The token lives only
  in component state; it is never written to storage or logs.
- Mock mode returns a local JSON-RPC response so the page can be reviewed
  without a backend.

Unit tests cover the token form validation, request construction, response
parsing, clipboard fallback and the one-time token rendering.

Phase 1 does not expose a next-refresh timestamp, so the bottom "下次同步"
countdown shows `—` against the real backend and is populated in mock/preview
data. The manual refresh button uses the 30 s cooldown response instead.

Summary account fields consumed by the UI: `id`, `name`, `providerId`,
`kind` (`periodic` / `balance` / `tokenPack`; the card form `progress` /
`balance` / `valueGrid` is inferred from the metrics), `healthStatus`,
`planName`, `statusText`, `keySuffix` (rendered as `****9f2a`), `metadata`,
`metrics[]`, `balance`, `fetchedAt`, `subscriptionEndAt`. Optional fields
`subtitle`, `keyMasked`, `refreshIntervalSec`, `cooldownUntil`, `uptime24h`
and `allowedModels` are used when present. Timestamps may be ISO strings or
Unix seconds; `0` means "never fetched" and renders as `—`.

## Support page

The desktop sidebar, tablet top nav, and mobile 「更多」 sheet all list 「支持」
last, after 「系统设置」, and route it to its own `#/support` page (kept separate
from `#/settings`). The page mirrors the macOS settings Support page: the
black-circle white-heart badge (inverted in dark mode), 「帮助 MyToken 继续成长」,
the summary paragraph, a white static WeChat donation QR card, the GitHub star
card, and the 「谢谢你的到来。♥」 footer.

- The QR image is an unmodified byte-for-byte copy of the macOS
  `RoutinUsage/Assets.xcassets/DonationQRCode.imageset/donation-qr-code.png`
  (813×813) stored at `public/donation-qr-code.png`. It renders at 200 px on
  an always-white card with 10 px padding (plus the image's own quiet zone) so
  it stays scannable in both light and dark modes.
- The page is static: it makes no API calls, uses no payment SDK or analytics,
  and requests nothing beyond the same-origin QR image. The GitHub button is
  the only external link and opens `https://github.com/dick86114/MyToken` in a
  new tab with `rel="noopener noreferrer"`.
- Colors come from the `--mt-support-*` light/dark tokens in `src/index.css`
  (ported from macOS `SupportPageDesign`).

## Structure

- `src/theme/palettes.ts` — seven light/dark palettes copied from the locked UI
  design (`AppTheme.swift` ids); `ThemeProvider` injects CSS variables.
- `src/components/FocusRingGauge.tsx` — 270° / 12-segment gauge, geometry
  exported for tests.
- `src/components/AccountCard.tsx`, `InspectorPanel.tsx` — full/compact cards and
  the 300 px inspector / mobile drawer.
- `src/pages` — dashboard, migration & backup, settings, support, login/init.
- `src/api` — typed client, tolerant normalizer, mock fixtures.
- `public` — `manifest.webmanifest`, `sw.js` (static shell only; `/api` and SSE
  are never cached), icons, `donation-qr-code.png` (unmodified macOS
  `DonationQRCode`).

## Security notes

No real credentials are present in the source. Mock secrets are labelled demo
values. Backup JSON is held in memory only for the duration of an import and is
never logged. Full backup export requires an explicit confirmation dialog.
