# MyToken Web (Docker Edition)

Phase 1 web client for the MyToken Docker service. React 18 + TypeScript + Vite +
Tailwind CSS. The production build is written to `../backend/dist` so the Go
server can package it with `embed.FS`.

## Commands

```bash
pnpm install
pnpm dev      # Vite dev server, mock fixtures by default (.env.development)
pnpm lint     # tsc --noEmit
pnpm test     # vitest
pnpm build    # tsc --noEmit + production bundle → ../backend/dist
```

Use a real backend during development with `VITE_MOCK=0 pnpm dev` (the Vite
server proxies `/api` and `/healthz` to `http://127.0.0.1:8080`, override with
`VITE_DEV_API_TARGET`).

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
| `PUT /api/v1/settings` | `{theme, appearance, density}` | **not implemented in Phase 1** |

Phase 1 settings arrive inside `GET /api/v1/summary` and are applied once when
this browser has no stored preference. There is no settings write endpoint yet,
so `saveSettings` targets the intended `PUT /api/v1/settings`, and the UI keeps
a local copy when the backend answers 404, 405 or 501 (`TODO(backend)` in
`src/api/client.ts`). All requests use the same-origin session cookie
(`credentials: include`); any 401 raises a global sign-out event.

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

## Structure

- `src/theme/palettes.ts` — seven light/dark palettes copied from the locked UI
  design (`AppTheme.swift` ids); `ThemeProvider` injects CSS variables.
- `src/components/FocusRingGauge.tsx` — 270° / 12-segment gauge, geometry
  exported for tests.
- `src/components/AccountCard.tsx`, `InspectorPanel.tsx` — full/compact cards and
  the 300 px inspector / mobile drawer.
- `src/pages` — dashboard, migration & backup, settings, login/init.
- `src/api` — typed client, tolerant normalizer, mock fixtures.
- `public` — `manifest.webmanifest`, `sw.js` (static shell only; `/api` and SSE
  are never cached), icons.

## Security notes

No real credentials are present in the source. Mock secrets are labelled demo
values. Backup JSON is held in memory only for the duration of an import and is
never logged. Full backup export requires an explicit confirmation dialog.
