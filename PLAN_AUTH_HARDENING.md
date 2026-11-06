# Plan — Login Feature + Security Hardening

**Scope:** A + B + C (full hardening)
**Deployment target:** container + `podman-compose`, shared office PC on the LAN
**Decisions confirmed:** per-IP login lockout (10 failures → 15 min, attacker IP only, never whole office); container path for deploy changes.

---

## Threat model

Shared office PC, reachable by colleagues on the LAN. Goals: only authorized
users may drive the signing pipeline, secrets don't leak, one user can't freeze
the machine, LAN traffic isn't sniffable, shared-browser residue is minimized.

## Findings being fixed

| # | Severity | Finding | Location |
|---|----------|---------|----------|
| 1 | Critical | `/api/config` returns `API_KEY` in plaintext to anonymous callers | `web/app.py` |
| 2 | Critical | No auth by default | `web/dependencies.py` |
| 3 | Critical | Port 8000 published on `0.0.0.0` even with Caddy → LAN bypasses TLS/limits | `deploy/podman-compose.yml` |
| 4 | Critical | Caddy `rate_limit` directive doesn't exist in stock `caddy:2` image | `deploy/Caddyfile`, `deploy/podman-compose.yml` |
| 5 | Critical | `.env` world-readable (644) | `.env` |
| 6 | Medium | Resource exhaustion: `asyncio.gather` over 20 PDFs, full uploads in RAM | `web/routers/bulk.py`, `web/services.py` |
| 7 | Medium | `_access_counts` grows for any random task id, never pruned | `web/session.py` |
| 8 | Medium | Untrusted-input parser (MuPDF) exposed — keep containerized, keep updated | (deployment) |
| 9 | Medium | `/docs` + `/openapi.json` public in production | `web/app.py` |
| 10 | Medium | Security headers only exist behind Caddy | `deploy/Caddyfile` |
| 11 | Medium | Plain HTTP on office LAN: password + cookie sniffable | (deployment docs) |
| 12 | Medium | Shared-PC residue: cookie, downloads, cache | (UX + docs) |
| 13 | Low | Loose dep pins, deprecated `X-XSS-Protection`, no audit trail | (docs only) |

---

## Phase 1 — Session & login backend

### `web/auth.py` (new)
- Stdlib only: `hmac`, `hashlib`, `base64`, `json`, `time`, `secrets`.
- `sign_session(data) -> str` / `verify_session(token) -> dict | None`
  — HMAC-SHA256 over base64url payload, `exp` claim, constant-time compare.
- Env: `SESSION_SECRET`, `LOGIN_USERNAME`, `LOGIN_PASSWORD`, `SESSION_TTL_HOURS` (default 4).
- Missing `SESSION_SECRET` while login enabled → loud warning + ephemeral secret (sessions die on restart); never a hardcoded default.
- Cookie `pdfsign_session`: `HttpOnly`, `SameSite=Lax`, `Path=/`,
  `Secure` when the request arrives over HTTPS (derived from the actual
  scheme — behind Caddy it comes from `X-Forwarded-Proto` via
  `--proxy-headers`, so a plain-HTTP deployment doesn't silently break login
  by getting a `Secure` cookie it can't send back).
- Lockout: in-memory per-IP failure counter, 10 failures → 15 min, pruned periodically.

### `web/routers/auth.py` (new)
- `POST /api/login` → constant-time compare, generic error, sets cookie, `{ok, expires_at}`.
- `POST /api/logout` → clears cookie.
- `GET /api/session` → `{authenticated, username}`.
- All rate-limited.

### `web/ratelimit.py` (new)
- In-memory sliding window per client IP.
- Applied to login, `/api/sign`, `/api/preview/*`, `/api/bulk/sign`.
- Trusts `X-Forwarded-For` only when uvicorn runs with `--proxy-headers`
  (update Containerfile CMD + bare-metal systemd unit).

### `web/dependencies.py`
- Add `require_login` (cookie → verify → 401 `{"detail":"unauthorized"}`).
- Keep `verify_api_key` as an alternative credential for scripts (`X-API-Key`).
- `LOGIN_ENABLED` = `LOGIN_USERNAME` set and `LOGIN_PASSWORD` set.

### `web/app.py`
- Include auth router; add security-header middleware (#10):
  `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`,
  `Referrer-Policy: no-referrer`, `Permissions-Policy`, CSP.
- `/api/config` → `{auth_required, login_enabled}` only — **no `api_key`** (#1).
- `/docs`, `/redoc`, `/openapi.json` disabled when `APP_ENV=production` (#9).
- Public: `/api/health`, `/api/login`, `/api/logout`, `/api/session`,
  `/api/config`, static assets.

### `web/routers/{sign,bulk,preview}.py`
- One-line swap: `Depends(verify_api_key)` → `Depends(require_login)`.

## Phase 2 — Resource safety

- **Bulk concurrency (#6):** process-wide semaphore caps concurrent MuPDF work
  across all requests (per-request `_CONCURRENCY_LIMIT` stays).
- **Streaming size check (#6):** abort uploads once `MAX_UPLOAD_SIZE_MB` is
  exceeded instead of buffering fully (`services.py`, `bulk.py`).
- **`_access_counts` (#7):** only count existing task ids; prune with periodic
  cleanup; cap dict size.

## Phase 3 — Deployment hardening

- `deploy/podman-compose.yml` (#3): `127.0.0.1:${PORT:-8000}:8000`;
  pass `LOGIN_*`, `SESSION_SECRET`, `SESSION_TTL_HOURS` through.
- `deploy/Containerfile`: `--proxy-headers` on uvicorn CMD.
- `deploy/pdf-signer-web-baremetal.service`: add `--proxy-headers`.
- `deploy/Caddyfile` (#4): remove unparseable `rate_limit` blocks (app now
  limits); drop deprecated `X-XSS-Protection`; keep header/log/encode.
- `.env` (#5): `chmod 600`; DEPLOY.md checklist line; `start-web.sh` warns.
- `deploy/.env.example`: new vars with `secrets.token_urlsafe(32)` /
  `secrets.token_hex(32)` generation commands.
- DEPLOY.md: TLS options for the office LAN (Caddy `tls internal`, or loopback
  + SSH tunnel). Plain HTTP + login on a shared LAN documented as unacceptable.

## Phase 4 — Shared-PC UX (#12)

- Default `SESSION_TTL_HOURS=4`.
- `App.svelte`: visible **Logout** button; any 401 → back to login with
  "Sesi berakhir, silakan login kembali".
- DEPLOY.md shared-workstation section (close browser, downloads, no per-user audit).

## Phase 5 — Frontend

- `frontend/src/lib/api.js`: remove `getApiKey()`/`X-API-Key`;
  add `login()`, `logout()`, `getSession()`; typed `AuthError` on 401.
- `frontend/src/components/Login.svelte` (new): form, Enter submit, loading,
  error state, matches existing styling.
- `frontend/src/App.svelte`: `loading → login → upload` gate, logout button,
  401 handling in every handler.

## Phase 6 — Tests & docs

- `test_main.py`: login success/failure, lockout, cookie expiry, tampered token,
  401 without cookie, `X-API-Key` still accepted, `/api/config` leaks no key,
  `/docs` hidden in production, rate limiter triggers, `_access_counts` stable.
- README: env table, API table, auth paragraph.
- DEPLOY.md: security checklist, TLS, shared-PC section.
- Local `.env`: dev credentials (gitignored).

---

## Status: implemented & verified

All six phases are implemented. Verification performed:

| Check | Result |
|-------|--------|
| `python -m unittest test_main` | **43 tests pass** (9 pre-existing + 34 new) |
| `npm run build` (Svelte 5) | Builds clean, no warnings |
| `caddy validate` on new `deploy/Caddyfile` | **Valid configuration** |
| `caddy validate` on the *old* Caddyfile | **Fails**: `line 16: unrecognized directive: rate_limit` — finding #4 confirmed empirically |
| Live smoke test (uvicorn + real PDFs) | login 401→200, cookie grants access, logout revokes, `/api/config` leaks nothing, security headers present, SPA served |
| Single sign / preview detect / bulk (2 files) / ZIP download | All 200, correct output PDFs |
| `X-API-Key` path (legacy scripts) | Accepted with valid key, 401 with invalid key |
| `bash -n` on shell scripts, YAML parse of compose | Clean |

### Findings discovered during implementation

- **SELinux (Fedora):** mounting `deploy/Caddyfile` into a container without a
  `:Z` relabel produces `avc: denied { read } ... tcontext=user_home_t`. This
  was a *real* production bug in `podman-compose.yml`, now fixed with `:ro,Z`.
  DEPLOY.md now documents the fix and explicitly warns against `setenforce 0`
  and `audit2allow` (the latter would be a permanent host-wide hole).
- **Event-loop blocking:** `/api/sign` and `/api/preview/*` ran MuPDF
  synchronously inside `async def`, freezing the whole server during a sign.
  Now routed through `asyncio.to_thread` under a global
  `PROCESSING_SEMAPHORE` (`MAX_CONCURRENT_JOBS`, default 4).
- **Browser/API-key compatibility:** `/api/config` no longer serves the key, so
  legacy API-key-only setups need a place to enter it — the login screen now
  shows an API-key field when `login_enabled=false && auth_required=true`,
  kept in `sessionStorage` (cleared on tab close) instead of being handed out
  by the server.

### Explicitly not done (follow-ups)

- Per-user accounts / audit trail (single shared password — see DEPLOY.md
  "Office LAN & shared workstations" #4).
- TLS on the office LAN is documented, not automated (needs your office DNS
  or SSH access decision).
- Dependency lockfile / pinned versions (finding #13).

