# PDF Signer — CLI + Web

Sisipkan gambar tanda tangan ke file PDF secara otomatis berdasarkan placeholder `{{SIGNATURE}}`. Tersedia sebagai **CLI tool** dan **Web application** (FastAPI + Svelte 5).

---

> **Production deployment guide** → see [DEPLOY.md](DEPLOY.md) for VPS setup, Podman/container deployment, systemd services, security hardening, and scheduled batch processing.

---

## Features

- Automatic `{{SIGNATURE}}` placeholder detection on every page
- White background removal from signature image (NumPy vectorized)
- Auto-alignment detection (CENTER / LEFT)
- Aspect ratio preserved, balanced 5pt top/bottom margins
- Parallel batch processing (ThreadPoolExecutor)
- **Single PDF signing with preview** (web)
- **Bulk signing** with progress tracking (web)
- **Login (username/password) with signed HttpOnly session cookie** (web)
- Per-IP rate limiting + login lockout

---

## Quick Start (CLI)

```bash
# Install dependencies
pip install pymupdf pillow numpy

# Run
python main.py \
  --input  ./input \
  --output ./output \
  --name   "Nama Penandatangan" \
  --signature ./tanda_tangan.png
```

### Arguments

| Argument     | Required | Default   | Description                        |
|-------------|----------|-----------|------------------------------------|
| `--input`   | No       | `./input` | Folder with source PDFs            |
| `--output`  | No       | `./output`| Output folder (auto-created)       |
| `--name`    | **Yes**  | —         | Signer name text below placeholder |
| `--signature`| **Yes** | —         | Path to signature image (PNG/JPG)  |
| `--workers` | No       | auto      | Parallel threads (min(8, cpu_count))|

### Wrappers

```bash
# Interactive prompts with defaults
./run_signature.sh

# Or non-interactive
./run_signature.sh ./input ./output "Nama" ./ttd.png
```

Windows: `run_signature.bat` or `run_signature.ps1`

---

## Quick Start (Web)

### Development

```bash
# Terminal 1: Backend
pip install fastapi uvicorn
LOGIN_USERNAME=admin LOGIN_PASSWORD=dev-password \
SESSION_SECRET=dev-secret uvicorn web.app:app --reload --port 8000

# Terminal 2: Frontend (Svelte 5)
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173` — the Vite dev server proxies `/api` to FastAPI.
Sign in with the credentials above. Omitting the three variables runs the app
**without** login (fine for local development only — never for a shared or
networked machine).

### Production (Podman)

```bash
podman build -f deploy/Containerfile -t pdf-signer .
podman-compose --env-file deploy/.env up -d

# With TLS (Caddy reverse proxy)
podman-compose --env-file .env.prod --profile production up -d
```

---

## Project Structure

```
add_signature_to_pdf/
├── src/
│   ├── core/              # Pure domain logic (zero I/O)
│   │   ├── models.py      # Data classes, constants
│   │   ├── layout.py      # PageLayout: text parsing, alignment detection
│   │   ├── dimensions.py  # compute_img_dimensions()
│   │   ├── position.py    # compute_signature_position()
│   │   └── transparency.py# make_transparent() — PIL in, PIL out
│   ├── pdf/               # PDF I/O operations
│   │   ├── writer.py      # remove_placeholder, insert_image (stream-based)
│   │   └── space_finder.py# Space and name detection helpers
│   └── processing/
│       ├── pipeline.py    # process_pdf(bytes → bytes)
│       └── batch.py       # Directory-based batch processing (CLI)
├── web/                   # FastAPI backend
│   ├── app.py             # FastAPI app factory + security headers
│   ├── auth.py            # Signed session cookies, login throttle
│   ├── ratelimit.py       # Per-IP sliding-window rate limiter
│   ├── dependencies.py    # require_login (cookie / X-API-Key)
│   ├── session.py         # In-memory task store
│   └── routers/
│       ├── auth.py        # POST /api/login, /api/logout, GET /api/session
│       ├── sign.py        # POST /api/sign
│       ├── bulk.py        # POST /api/bulk/sign + status + download
│       └── preview.py     # POST /api/preview/detect + /confirm
├── cli/
│   ├── main.py            # CLI entry point (argparse → batch)
│   └── wrappers/          # Shell wrappers
├── frontend/              # Svelte 5 SPA
│   └── src/
│       ├── App.svelte
│       ├── lib/api.js     # API client
│       └── components/    # Login, UploadForm, PdfPreview, BatchProgress
├── deploy/
│   ├── Containerfile      # Multi-stage podman build
│   ├── podman-compose.yml
│   ├── .env.example
│   └── Caddyfile          # TLS reverse proxy config
├── main.py                # Shim → cli.main (backward compat)
├── pyproject.toml
└── test_main.py
```

---

## API Endpoints

| Method | Path | Description |
|--------|------|-------------|
| POST | `/api/login` | Login → sets HttpOnly session cookie |
| POST | `/api/logout` | Clear session cookie |
| GET | `/api/session` | Current auth status (public) |
| POST | `/api/sign` | Sign single PDF (sync) |
| POST | `/api/preview/detect` | Detect placeholder positions |
| POST | `/api/preview/confirm` | Sign with confirmed placement |
| POST | `/api/bulk/sign` | Start bulk signing task |
| GET | `/api/bulk/tasks/{id}/status` | Poll bulk progress |
| GET | `/api/bulk/tasks/{id}/download` | Download ZIP of all signed PDFs |
| GET | `/api/bulk/tasks/{id}/download/{file}` | Download single signed PDF |

**Auth:** the browser signs in with `LOGIN_USERNAME`/`LOGIN_PASSWORD` and receives
a signed `HttpOnly` cookie (`SameSite=Lax`; `Secure` is set automatically when
the request arrives over HTTPS, including behind Caddy via `--proxy-headers`).
Every `/api/*` endpoint except `health`, `config`, `login`, `logout`, `session`
requires it and returns `401` otherwise.

Scripts/curl may instead send `X-API-Key` when `API_KEY` is set. The server
never sends the key to the browser — if login credentials are absent and an API
key is configured, the login screen asks for it and keeps it in
`sessionStorage` (cleared when the tab closes).

All endpoints are rate-limited per client IP; login locks that IP for 15
minutes after 10 failed attempts. See `PLAN_AUTH_HARDENING.md` for the full
security assessment behind these controls.

---

## Configuration

### Environment Variables

The server loads a `.env` file from the project root at startup (values
already present in the environment win over the file) — so bare-metal runs
work the same way as container runs. See `deploy/.env.example`.

| Variable | Default | Description |
|----------|---------|-------------|
| `APP_ENV` | `development` | `production` disables `/docs` + `/openapi.json` (cookie `Secure` follows the request scheme, not this) |
| `LOGIN_USERNAME` | — | Login username; **set both to enable login** |
| `LOGIN_PASSWORD` | — | Login password (`secrets.token_urlsafe(32)`) |
| `SESSION_SECRET` | random | Cookie signing key (`secrets.token_hex(32)`); set it or sessions die on restart |
| `SESSION_TTL_HOURS` | `4` | Session lifetime |
| `AUTH_REQUIRED` | `false` | Require API key on all endpoints (scripts) |
| `API_KEY` | — | Validated against `X-API-Key` header (never sent to the browser) |
| `MAX_CONCURRENT_JOBS` | `4` | Concurrent PDF parses across all requests |
| `MAX_UPLOAD_SIZE_MB` | `50` | Upload limit |
| `CLEANUP_INTERVAL_MINUTES` | `30` | Expired task cleanup interval |
| `TASK_TTL_MINUTES` | `60` | Task retention duration |
| `PORT` | `8000` | Server port |
| `DOMAIN` | `localhost` | Used by Caddy for TLS cert |

### Signing Constants (src/core/models.py)

| Constant | Default | Description |
|----------|---------|-------------|
| `PLACEHOLDER` | `{{SIGNATURE}}` | Placeholder text |
| `LEFT_MARGIN` | `15` pt | Left margin for LEFT alignment |
| `SPACE_HEIGHT_FACTOR` | `0.90` | % of space used for image |
| `SPACE_TOP_MARGIN` | `2` pt | Top margin within space |
| `SPACE_BOTTOM_MARGIN` | `2` pt | Bottom margin within space |
| `ALIGN_TOLERANCE` | `8` pt | Alignment detection tolerance |
| `MIN_HEIGHT_FACTOR` | `1.0` | Min height = placeholder × factor |
| `FALLBACK_IMG_HEIGHT` | `60` pt | Fallback height when no name found |

---

## Testing

```bash
python -m unittest test_main.py -v
```

---

## License

MIT
