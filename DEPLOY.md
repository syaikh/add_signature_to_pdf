# Deployment Guide — PDF Signer

This guide covers **five deployment methods**:

1. **[Web — Podman save/load (recommended)](#1-web--podman-saveload-recommended)**  
   Build the container on your laptop, copy it as a file to the VPS. No git, no npm, no Python venv on the server needed.

2. **[Web — Bare Metal (no containers)](#2-web--bare-metal-no-containers)**  
   Run the FastAPI server directly on the machine. Requires Python + Node.js on the server.

3. **[CLI — Bare Metal (any machine)](#3-cli--bare-metal-any-machine)**  
   Just the command-line signing tool, no web server.

4. **[Web — Windows 11 (Podman Desktop)](#4-web--windows-11-podman-desktop)**  
   Same container image, run on a Windows 11 office PC.

5. **[Web — Windows 11 (bare metal)](#5-web--windows-11-bare-metal-no-containers)**  
   No containers: Python + Node.js directly on Windows.

---

## Prerequisites

| Scenario | What you need |
|----------|---------------|
| **Option 1** (Recommended) | Your computer + a VPS. Both need **Podman** installed. |
| **Option 2** | A VPS with Python 3.10+, Node.js 20+, pip. |
| **Option 3** | Any machine with Python 3.10+ and pip. |

---

## 1. Web — Podman Save/Load (Recommended)

This method builds a complete container image on **your local machine**, saves it to a single file, copies that file to the VPS, and loads it there. **No source code, no git, no npm, no Python venv ever touches the VPS.**

### Step-by-Step

---

### Step 1: Install Podman on Both Machines

**Your local machine (laptop/desktop):**

```bash
# Linux (Debian/Ubuntu)
sudo apt update && sudo apt install -y podman podman-compose

# Linux (Fedora)
sudo dnf install -y podman podman-compose

# macOS
brew install podman
podman machine init
podman machine start

# Windows
# Download Podman Desktop from https://podman.io/
```

**The VPS (remote server):**

Same commands as above. If you use SSH to access your VPS, run these commands there.

Verify Podman is installed on both:

```bash
podman version
# You should see something like: "podman version 4.x.x"
```

---

### Step 2: Build the Container Image (on your local machine)

Run this command **on your laptop**, inside the project folder:

```bash
./deploy/build.sh
```

Or manually:

```bash
podman build -f deploy/Containerfile -t pdf-signer --format=docker .
```

What this does:
- Reads the `Containerfile` (a recipe for building the image)
- Downloads all necessary pieces (Python, Node.js, etc.)
- Installs dependencies
- Builds the frontend (Svelte app)
- Packages everything into a reusable **container image** named `pdf-signer`

This will take **1-3 minutes** the first time. Subsequent builds are faster (cached layers).

---

### Step 3: Save the Image to a File (on your local machine)

```bash
podman save -o pdf-signer.tar pdf-signer:latest
```

What this does: Creates a single file called `pdf-signer.tar` containing the entire container image.

Check the file size:

```bash
ls -lh pdf-signer.tar
# Expected: ~400-600 MB
```

---

### Step 4: Copy the tar File + Deploy Scripts to Your VPS

You need two things on the VPS: the container image (`pdf-signer.tar`) and the deploy scripts (`deploy/` folder).

```bash
# Copy image
scp pdf-signer.tar user@your-server-ip:/tmp/

# Copy deploy scripts (run-container.sh, podman-compose.yml, Caddyfile, etc.)
scp -r deploy user@your-server-ip:/opt/pdf-signer/
```

You will be prompted for your SSH password. The transfer may take a few minutes.

> **Don't have `scp`?** Alternatives: upload via SFTP (FileZilla, Cyberduck), rsync, or any file manager your VPS provider gives you.

---

### Step 5: SSH into Your VPS

```bash
ssh user@your-server-ip
```

All remaining commands run **on the VPS**.

---

### Step 6: Load the Image on the VPS

```bash
podman load -i /tmp/pdf-signer.tar
```

Verify it loaded:

```bash
podman images
# You should see "localhost/pdf-signer" in the list
```

---

### Step 7: Set Up the Project Folder

The deploy scripts were already copied in **Step 4**. Verify they are in place:

```bash
ls /opt/pdf-signer/deploy/
# Should show: build.sh  Containerfile  run-container.sh  podman-compose.yml  Caddyfile  ...
```

---

### Step 8: Create the Environment File

The deploy folder includes `.env.example` as a reference. Copy and edit it:

```bash
cp /opt/pdf-signer/deploy/.env.example /opt/pdf-signer/.env
nano /opt/pdf-signer/.env   # or vi, or any text editor
```

At minimum, configure a login. Generate the values with:

```bash
python3 -c "import secrets; print(secrets.token_urlsafe(32))"   # LOGIN_PASSWORD
python3 -c "import secrets; print(secrets.token_hex(32))"       # SESSION_SECRET
```

Example `.env` for production:

```bash
APP_ENV=production
DOMAIN=localhost
PORT=8000

# Login (required to keep the app private)
LOGIN_USERNAME=admin
LOGIN_PASSWORD=<paste-the-generated-password>
SESSION_SECRET=<paste-the-generated-secret>
SESSION_TTL_HOURS=4

# Optional: API key for scripts/curl (X-API-Key), not used by the browser
AUTH_REQUIRED=false
API_KEY=
```

Lock the file down — it holds your password and session key:

```bash
chmod 600 /opt/pdf-signer/.env
```

> `SESSION_SECRET` must stay stable across restarts, otherwise everyone is
> logged out whenever the container restarts.

---

### Step 9: Start the Web Server

Choose **one** of these two methods:

#### Option A: Standalone (loopback only, no HTTPS)

```bash
cd /opt/pdf-signer
./deploy/run-container.sh 8000
```

This runs the app container bound to **`127.0.0.1:8000`** and prints a
generated login (`admin / <password>`) — save it. Nothing outside the host can
reach the port, so this mode is for local use or an SSH tunnel:

```bash
ssh -L 8000:127.0.0.1:8000 user@your-server-ip
# then open http://localhost:8000 locally
```

To expose it on the LAN **without TLS** (only acceptable on a trusted single
subnet, and only if you accept that login credentials then cross the network in
clear text):

```bash
BIND=0.0.0.0 ./deploy/run-container.sh 8000
```

#### Option B: With Caddy proxy (production, auto-HTTPS)

```bash
cd /opt/pdf-signer
podman compose -f deploy/podman-compose.yml --env-file .env --profile production up -d
```

> Use `podman compose` (bundled with Podman 5+/Podman Desktop). The older
> Python `podman-compose` accepts the same flags.
>
> The `-f deploy/podman-compose.yml` flag is required — without it compose
> finds no file. `--env-file .env` is resolved against your **current working
> directory**, so run this from the project root (compose otherwise looks for
> `.env` next to the compose file, in `deploy/`).

This starts both the app and Caddy. Caddy listens on ports 80/443 and automatically provisions a Let's Encrypt TLS certificate for your domain.

The `-d` flag means "detached" — the server keeps running in the background.

---

### Step 10: Verify It's Running

```bash
# Check if the container started
podman ps
# You should see a container named "pdf-signer_app_1"

# Test login (use the credentials printed at startup)
curl -c /tmp/pdfsigner.cookies -X POST http://localhost:8000/api/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"<the-generated-password>"}'

# Test a protected endpoint using the session cookie
curl -b /tmp/pdfsigner.cookies http://localhost:8000/api/session

# Scripts can use an API key instead, when API_KEY is set
curl -H "X-API-Key: $API_KEY" http://localhost:8000/api/session
```

**If login returns `{"ok":true}` and the endpoints respond instead of `401`:**
it works.

**A `401` from any endpoint** means the session cookie (or API key) is missing
or expired — log in again.

**If you set `DOMAIN` to a real domain (e.g., `sign.example.com`):** Start with TLS:

```bash
podman-compose --env-file .env --profile production up -d
```

This also starts Caddy, which automatically gets a free HTTPS certificate from Let's Encrypt.

---

### Step 11: Make It Start Automatically on Boot

#### After Option A (standalone container)

```bash
# Allow your user to run background services
sudo loginctl enable-linger $(whoami)

# Generate systemd unit from the running container
podman generate systemd --new --name pdf-signer > ~/.config/systemd/user/pdf-signer-web.service

# Enable it
systemctl --user daemon-reload
systemctl --user enable --now pdf-signer-web.service
```

#### After Option B (podman-compose with Caddy)

```bash
# Allow your user to run background services
sudo loginctl enable-linger $(whoami)

# Generate systemd unit from the running compose stack
podman generate systemd --new --name pdf-signer_app_1 > ~/.config/systemd/user/pdf-signer-web.service
systemctl --user daemon-reload
systemctl --user enable --now pdf-signer-web.service
```

Now the web server starts automatically when the VPS reboots.

---

### How to Update the Image Later

When you make changes to the code and want to deploy the updated version:

```bash
# On your local machine
cd /path/to/add_signature_to_pdf
git pull                          # get latest code
./deploy/build.sh                 # rebuild (uses build.sh)
podman save -o pdf-signer.tar pdf-signer:latest  # save to file

# Copy image + updated deploy scripts to VPS
scp pdf-signer.tar user@vps:/tmp/
scp -r deploy user@vps:/opt/pdf-signer/

# On the VPS
podman load -i /tmp/pdf-signer.tar  # load new image

# If using standalone:
podman stop pdf-signer && podman rm pdf-signer
./deploy/run-container.sh 8000

# If using podman-compose:
cd /opt/pdf-signer
podman-compose --env-file .env up -d
```

---

## 2. Web — Bare Metal (No Containers)

Use this if you cannot install Podman on the VPS. You need **Python 3.10+** and **Node.js 20+** installed.

### Step 1 — Transfer Source Code

```bash
# From your local machine, copy the project to the VPS
rsync -avz --exclude '.venv' --exclude '__pycache__' --exclude 'node_modules' \
  ./add_signature_to_pdf/ user@vps:/opt/pdf-signer/
```

### Step 2 — Install Python Dependencies

```bash
cd /opt/pdf-signer
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements-web.txt
```

### Step 3 — Build the Frontend

```bash
cd frontend
npm install
npm run build    # This creates the web/static/ folder
cd ..
```

### Step 4 — Configure Environment & Start

Use the start script (recommended):

```bash
./start-web.sh
```

This generates login credentials and an API key on first run and prints them —
**save them**, and keep `.env` at `chmod 600`.
Or manually:

```bash
cp deploy/.env.example .env
nano .env   # fill LOGIN_USERNAME, LOGIN_PASSWORD, SESSION_SECRET

# Generate the secrets:
python3 -c "import secrets; print(secrets.token_urlsafe(32))"  # password
python3 -c "import secrets; print(secrets.token_hex(32))"      # session key
chmod 600 .env

# Run the server (loopback — nginx/Caddy in Step 6 sits in front):
.venv/bin/uvicorn web.app:app --host 127.0.0.1 --port 8000 --proxy-headers
```

`--proxy-headers` makes the app trust `X-Forwarded-For` **only from
`127.0.0.1`**, so the per-IP rate limiting sees real client addresses when a
local reverse proxy is in front, while direct LAN connections can't spoof them.

To keep it running after you close SSH, use **tmux** or **systemd**:

```bash
# Option A: tmux (quick & simple)
tmux new -s pdf-signer
.venv/bin/uvicorn web.app:app --host 127.0.0.1 --port 8000 --proxy-headers
# Press Ctrl+B then D to detach
# Reattach later with: tmux attach -t pdf-signer

# Option B: systemd (professional, auto-starts on boot)
sudo cp deploy/pdf-signer-web-baremetal.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now pdf-signer-web-baremetal
```

### Step 6 — Set Up HTTPS (Nginx)

```bash
sudo apt install -y nginx certbot python3-certbot-nginx
```

Create `/etc/nginx/sites-available/pdf-signer`:

```nginx
server {
    listen 80;
    server_name sign.example.com;

    client_max_body_size 50M;

    location / {
        proxy_pass http://127.0.0.1:8000;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

```bash
sudo ln -s /etc/nginx/sites-available/pdf-signer /etc/nginx/sites-enabled/
sudo nginx -t
sudo systemctl reload nginx
sudo certbot --nginx -d sign.example.com
```

---

## 3. CLI — Bare Metal (Any Machine)

Use this if you only need to sign PDFs from the command line.

### Step 1 — Transfer Source Code

```bash
# From your local machine
rsync -avz --exclude '.venv' --exclude '__pycache__' --exclude 'node_modules' \
  ./add_signature_to_pdf/ user@vps:/opt/pdf-signer/
```

### Step 2 — Install Python

```bash
# Debian / Ubuntu
sudo apt update && sudo apt install -y python3 python3-pip python3-venv

# Fedora / RHEL
sudo dnf install -y python3 python3-pip
```

### Step 3 — Install Dependencies

```bash
cd /opt/pdf-signer
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
```

### Step 4 — Run

```bash
# Place PDFs in an input folder and run:
.venv/bin/python main.py \
  --input  ./input \
  --output ./output \
  --name   "Nama Penandatangan" \
  --signature ./tanda_tangan.png \
  --workers 4
```

### Scheduled Runs (Cron)

To run the signing every hour automatically:

```bash
# Edit your crontab
crontab -e
```

Add this line:

```
0 * * * * cd /opt/pdf-signer && .venv/bin/python main.py --input ./incoming --output ./signed --name "Admin" --signature ./sig.png --workers 2 >> /var/log/pdf-signer.log 2>&1
```

---

## 4. Web — Windows 11 (Podman Desktop)

Runs the same container image on a Windows 11 PC. This section assumes the app
is used **from that PC itself** (a shared office workstation); [Step 7](#step-7--if-colleagues-access-it-from-their-own-desks)
covers serving the LAN.

Windows-specific notes up front:

| Linux advice elsewhere in this doc | On Windows 11 |
|---|---|
| `chmod 600 .env` | **No-op** — NTFS has no file modes. Use `icacls` (Step 3) |
| SELinux `:Z` volume relabel | Not applicable — WSL2 does not enforce SELinux |
| `deploy/run-container.sh`, `build.sh` | Bash. Use the `podman` / `podman build` commands below |
| `--host 127.0.0.1` systemd unit | No systemd. Use `restart: unless-stopped` + auto-start (Step 6) |

### Step 1 — Install Podman Desktop

```powershell
winget install RedHat.PodmanDesktop
```

Podman Desktop bundles `podman.exe`, the Podman machine (a WSL2 distro) and a
Compose provider — no separate Docker or WSL setup needed. Then:

```powershell
podman machine init    # once
podman machine start
podman compose version # confirms a compose provider is available
```

### Step 2 — Clone and build

```powershell
git clone <your-repo> add_signature_to_pdf
cd add_signature_to_pdf
podman build --format=docker -f deploy\Containerfile -t pdf-signer .
```

`--format=docker` is required for the `HEALTHCHECK` instruction.

> **Line endings:** `.gitattributes` (in this repo) forces the `Containerfile`
> and all `*.sh` to LF even when `core.autocrlf=true`. If you see
> `'\r': command not found` during the build, your clone predates that file —
> re-clone, or run `git add --renormalize .` after pulling it.

`.dockerignore` excludes `.env`, `input/`, `output/` and images, so no secrets
or documents end up inside the image.

### Step 3 — Create `.env` and lock it down

```powershell
Copy-Item deploy\.env.example .env
notepad .env
```

Fill in at least:

```ini
APP_ENV=production
LOGIN_USERNAME=admin
LOGIN_PASSWORD=<generate below>
SESSION_SECRET=<generate below>
SESSION_TTL_HOURS=4
```

Generate strong secrets with .NET's CSPRNG (no Python needed on Windows):

```powershell
# LOGIN_PASSWORD (32 random bytes, base64)
$b = [byte[]]::new(32)
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($b)
[Convert]::ToBase64String($b)

# SESSION_SECRET (32 random bytes, hex)
$b = [byte[]]::new(32)
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($b)
(-join ($b | ForEach-Object { $_.ToString('x2') }))
```

Then restrict the file to your account — **this replaces `chmod 600`**, which
does nothing on NTFS. Without it, every local account on the PC can read your
password:

```powershell
icacls .env /inheritance:r /grant:r "${env:USERNAME}:R"
icacls .env        # verify: only your username should be listed
```

If the container then fails to read it (`permission denied`), grant your user
Full control instead: `icacls .env /inheritance:r /grant:r "${env:USERNAME}:F"`.
Keep `.env` out of cloud-synced folders (OneDrive/Dropbox).

### Step 4 — Start (loopback only — correct for a walk-up workstation)

```powershell
podman compose -f deploy\podman-compose.yml --env-file .env up -d
```

- `-f deploy\podman-compose.yml` is required — without it compose finds no file.
- `--env-file .env` is resolved against your **current directory**, so run this
  from the project root (compose otherwise looks for `.env` inside `deploy/`).
- The compose file publishes `127.0.0.1:8000:8000`, so only this PC can reach
  the app — no firewall rule, no LAN exposure.

Verify:

```powershell
podman ps
Invoke-WebRequest http://localhost:8000/api/health
```

> **Use `localhost`, not `127.0.0.1`.** Podman's Windows port forwarder binds
> the IPv6 loopback in some versions, so `http://127.0.0.1:8000` can refuse
> connections while `http://localhost:8000` works. Check what it actually bound:
> ```powershell
> netstat -ano | findstr :8000
> ```
> You want `127.0.0.1:8000` or `[::1]:8000`. **If you see `0.0.0.0:8000` or
> `[::]:8000`, the port is reachable from the LAN** — see Step 5.

### Step 5 — Prove it is not reachable from the LAN

From a colleague's machine:

```powershell
Test-NetConnection <this-pc-ip> -Port 8000     # TcpTestSucceeded must be False
```

And on this PC:

- If Windows Firewall asks to allow **podman** on networks, untick *Public*;
  for loopback-only you need **no** inbound rule at all.
- Re-run the `netstat` check above after any change.

### Step 6 — Auto-start at login

```powershell
shell:startup
```

Add a shortcut to `podman machine start` in that folder (Podman Desktop also
has a "start on login" setting). The compose file already sets
`restart: unless-stopped`, so the container comes back with the machine.
Confirm after a reboot: `podman ps` shows the container `Up`.

### Step 7 — If colleagues access it from their own desks

Loopback means nobody else can reach it. Serving the LAN **without TLS sends
your login password across the office network in clear text**, and ARP spoofing
on a shared segment is a realistic attack — so pick one of these:

**Option A — Caddy with an internal CA (no public domain needed)**

```powershell
# in .env keep APP_ENV=production, set DOMAIN=sign.office.lan
podman compose -f deploy\podman-compose.yml --env-file .env --profile production up -d
```

1. Add `tls internal` to the site block in `deploy\Caddyfile` — Caddy issues a
   certificate from its own local CA instead of Let's Encrypt.
2. Point the name at this PC on every machine that needs access:
   `C:\Windows\System32\drivers\etc\hosts` → `192.168.1.50 sign.office.lan`
   (or add the record to office DNS).
3. Each browser must trust Caddy's local CA (Caddy prints its path in the
   logs) or accept the one-time warning.
4. Windows Firewall: allow **inbound TCP 443**, *Private* profile only.

**Option B — Tailscale (simplest, no DNS or CA work)**

Install Tailscale on this PC and on each user's device. Everyone reaches the
app at `http://<this-pc>.<tailnet>.ts.net`, and traffic is encrypted end-to-end
inside the WireGuard tunnel even over plain HTTP. It makes **outbound**
connections only, so no inbound firewall port is opened. `tailscale cert` can
issue a real trusted certificate if you want a green lock too.

### Shared Windows workstation hygiene

- **One Windows account per colleague, Standard (not Administrator).** A single
  shared Windows account shares the browser profile, saved files and session
  cookies — the app login then adds little at the physical layer.
- **Win+L** whenever the PC is left unattended. `SESSION_TTL_HOURS=4` is the
  backstop if someone forgets to log out of the app.
- Signed PDFs land in that user's `Downloads` — clear it, or point the browser's
  download folder somewhere that gets cleaned.
- Keep Windows Update current and rebuild the image periodically: MuPDF parses
  attacker-controllable PDFs, so the container is the blast radius.
- Back up `.env` — it is the only copy of your credentials (see Backup).

---

## 5. Web — Windows 11 (Bare Metal, No Containers)

Runs the app directly on Windows with Python + Node.js — no Podman, no WSL2.

**Container or bare metal?** The container version (§4) keeps MuPDF inside a
throwaway VM: a malicious PDF can at most compromise the container. Bare metal
runs MuPDF **with your Windows user's privileges** — a parser bug means code
execution on the real desktop. Prefer §4 when PDFs come from other people;
bare metal is acceptable for a locked-down PC that only signs your own
documents. Everything else (login, rate limiting, lockout, resource caps) is
identical — it is the same code.

### Step 1 — Install Python and Node.js

```powershell
winget install Python.Python.3.12
winget install OpenJS.NodeJS.LTS
```

Open a **new** terminal afterwards so `py` and `npm` are on `PATH`.

### Step 2 — Clone, venv, install dependencies

```powershell
git clone <your-repo> add_signature_to_pdf
cd add_signature_to_pdf
py -3 -m venv .venv
.venv\Scripts\python -m pip install -r requirements-web.txt
```

### Step 3 — Build the frontend

```powershell
cd frontend
npm install
npm run build      # creates ..\web\static\
cd ..
```

Re-run this whenever the frontend changes; the backend serves `web/static`
as-is.

### Step 4 — Create `.env` and lock it down

Exactly as in [§4 Step 3](#step-3--create-env-and-lock-it-down): copy
`deploy\.env.example` to `.env`, set `APP_ENV=production`,
`LOGIN_USERNAME`, `LOGIN_PASSWORD`, `SESSION_SECRET` (generate them with the
PowerShell CSPRNG snippets there), then:

```powershell
icacls .env /inheritance:r /grant:r "${env:USERNAME}:R"
```

The app **reads `.env` from the project root automatically at startup**
(existing environment variables win over the file), so this works for every
start method below — including a bare `uvicorn` typed by hand. If
`LOGIN_PASSWORD` is missing, the startup banner prints
`Auth: DISABLED` — treat that as a configuration error, not a shrug.

### Step 5 — Start

```powershell
.\start-web.ps1
```

Binds `127.0.0.1:8000` (loopback only) and prints the *effective* auth status
read from the loaded configuration. If script execution is blocked:

```powershell
powershell -ExecutionPolicy Bypass -File .\start-web.ps1
```

`start-web.bat 8000` works too. Manual equivalent:

```powershell
.venv\Scripts\python -m uvicorn web.app:app --host 127.0.0.1 --port 8000 --proxy-headers
```

Verify, same caveats as §4 — use `localhost`:

```powershell
Invoke-WebRequest http://localhost:8000/api/health
netstat -ano | findstr :8000      # must NOT show 0.0.0.0:8000 or [::]:8000
```

From a colleague's machine: `Test-NetConnection <this-pc-ip> -Port 8000`
must fail. No Windows Firewall rule is needed for loopback — and **don't add
one** unless you intentionally expose the LAN.

### Step 6 — Auto-start at logon

```powershell
schtasks /create /tn "PDF Signer Web" /sc onlogon /rl limited ^
  /tr "powershell.exe -NoProfile -ExecutionPolicy Bypass -File \"%USERPROFILE%\add_signature_to_pdf\start-web.ps1\""
```

- Runs only when the office user logs on — right for a walk-up workstation,
  and limited rights (not elevated).
- `start-web.ps1` finds its own directory, so the working folder doesn't
  matter.
- Check / remove: `schtasks /run /tn "PDF Signer Web"` ·
  `schtasks /delete /tn "PDF Signer Web"`.

### Step 7 — Serving other desks

Loopback means nobody else can reach it. Same two options as
[§4 Step 7](#step-7--if-colleagues-access-it-from-their-own-desks) — Caddy or
Tailscale.

**Caddy on Windows** (single binary, no install):
[download](https://caddyserver.com/download) `caddy_windows_amd64.exe`, then
make a `Caddyfile` from `deploy\Caddyfile` with two changes — it is written
for compose, not for this machine:

1. `reverse_proxy app:8000` → `reverse_proxy 127.0.0.1:8000` (there is no
   Docker DNS here).
2. Delete or re-path the `log { output file /data/access.log ... }` block
   (`/data` is a container volume path).

Add `tls internal` for a local-CA certificate (or point `DOMAIN` at a real
name), put the hosts-file/DNS record in place as in §4, then:

```powershell
.\caddy.exe run --config Caddyfile
```

Firewall — allow only the proxy, and only on the private profile:

```powershell
New-NetFirewallRule -DisplayName "PDF Signer (Caddy)" -Direction Inbound `
  -Protocol TCP -LocalPort 443 -Profile Private -Action Allow
```

Never expose the bare uvicorn port (`8000`) to the LAN: it speaks plain HTTP,
so the login password would cross the network in clear text.

### Bare-metal security notes

- **Run under a Standard account, not Administrator.** Combined with no
  container sandbox, this is the main blast-radius limit if a PDF exploits
  MuPDF.
- Keep Windows Update and Microsoft Defender current; the image-rebuild
  advice in §4 becomes "patch the OS" here, since MuPDF parses
  attacker-controllable files on the real desktop.
- `.env` holds the login password — keep the `icacls` restriction, and store
  the repo outside OneDrive/Dropbox-synced folders (secrets and `web/static`
  build output would be uploaded).
- Rebuild the frontend after pulling updates (Step 3), restart via
  `schtasks /run`, and verify `Auth:` in the banner.
- All the shared-workstation hygiene from §4 (Win+L, per-user Windows
  accounts, `SESSION_TTL_HOURS` backstop, clearing `Downloads`) applies
  unchanged.

---

## Security Checklist

Before exposing the web app — to the internet **or to an office LAN** — verify each:

| Item | How to check |
|------|--------------|
| Login is enabled | `.env` has `LOGIN_USERNAME` **and** `LOGIN_PASSWORD` |
| Password is a long random string | Generated with `secrets.token_urlsafe(32)` |
| Session key is stable | `SESSION_SECRET` set (otherwise restarts log everyone out) |
| `.env` is not world-readable | `stat -c '%a' .env` → `600` |
| HTTPS is enforced | Visit `https://your-domain.com` — no security warnings |
| App is not reachable directly | `podman port pdf-signer_app_1` shows `127.0.0.1:8000` |
| Firewall blocks unused ports | `sudo ufw status` — only 22, 80, 443 open |
| API docs hidden | `APP_ENV=production` → `/docs` serves the SPA, not Swagger |
| Container runs as non-root | Already set in `Containerfile` (`USER appuser`) |
| Upload size is limited | `.env` has `MAX_UPLOAD_SIZE_MB=50` |
| Concurrent jobs are capped | `.env` has `MAX_CONCURRENT_JOBS=4` |
| Sessions expire | `.env` has `SESSION_TTL_HOURS=4` |
| Expired tasks are cleaned up | `.env` has `CLEANUP_INTERVAL_MINUTES=30` |
| SELinux volume mounts relabelled | Volume paths end in `:ro,Z` (Fedora/RHEL) |

### Office LAN & shared workstations

Deploying this on a PC that colleagues can reach — or share physically — has a
different threat model than a VPS:

1. **Never serve login over plain HTTP to a LAN.** The password and session
   cookie cross the wire unencrypted; anyone able to sniff the segment
   (or spoof ARP on it) gets a working session. Pick one:
   - **TLS via Caddy on the office host** (recommended): give the PC a name in
     your office DNS/hosts file and run the `production` profile with
     `DOMAIN=office-signer.lan`. Use `tls internal` in the Caddyfile if you
     don't have a public domain — Caddy will trust its own local CA; browsers
     will warn once, which you can accept for an internal name.
   - **Loopback + SSH tunnel**: run standalone (`BIND=127.0.0.1`, the default)
     and have each user connect with `ssh -L 8000:127.0.0.1:8000 <host>`.
     No TLS setup, but every user needs SSH access.
   - Plain `BIND=0.0.0.0` HTTP is only acceptable if you have verified the
     office network is a single trusted segment with no guests — and even
     then it is a compromise, not a recommendation.

2. **Bind to loopback when a proxy exists.** The compose file publishes
   `127.0.0.1:8000` precisely so LAN clients cannot bypass Caddy's TLS,
   headers and logging.

3. **The browser is shared too.** A session cookie lives in the browser
   profile, and signed PDFs land in `~/Downloads`:
   - Tell users to click **Keluar** and close the browser when finished.
   - `SESSION_TTL_HOURS` is the backstop — it ends the session even if they
     walk away without logging out.
   - Anyone walking up to an unlocked, logged-in browser has full access.
     Screen lock policy is part of this feature.

4. **There is no per-user audit trail.** One shared password means the server
   cannot tell *which* colleague signed a document; the Caddy access log
   records only IP addresses. If you need attribution, give each person their
   own account (not implemented — see `PLAN_AUTH_HARDENING.md`).

5. **Rotate when someone leaves.** Change `LOGIN_PASSWORD` in `.env` and
   restart — old sessions stay valid until they expire, so also change
   `SESSION_SECRET` to invalidate every session at once.

### Set Up the Firewall

```bash
# Ubuntu / Debian
sudo ufw allow 22/tcp
sudo ufw allow 80/tcp
sudo ufw allow 443/tcp
sudo ufw enable
sudo ufw status
```

---

## Environment Variables Reference

| Variable | Default | Description |
|----------|---------|-------------|
| `APP_ENV` | `development` | `production` hides `/docs` + `/openapi.json` (cookie `Secure` follows the request scheme, not this) |
| `LOGIN_USERNAME` | — | Login username; set **both** login vars to require login |
| `LOGIN_PASSWORD` | — | Login password — `secrets.token_urlsafe(32)` |
| `SESSION_SECRET` | random | Cookie signing key — `secrets.token_hex(32)`; keep stable across restarts |
| `SESSION_TTL_HOURS` | `4` | How long a login stays valid |
| `AUTH_REQUIRED` | `false` | Set to `true` to require `X-API-Key` on all endpoints |
| `API_KEY` | — | Secret key for scripts (`secrets.token_hex(32)`); never sent to the browser |
| `MAX_CONCURRENT_JOBS` | `4` | PDFs parsed simultaneously across all requests |
| `DOMAIN` | `localhost` | Your domain name (e.g., `sign.example.com`) |
| `PORT` | `8000` | Port the container listens on (published on `127.0.0.1` by default) |
| `MAX_UPLOAD_SIZE_MB` | `50` | Maximum file upload size |
| `CLEANUP_INTERVAL_MINUTES` | `30` | How often to clean up old signing tasks |
| `TASK_TTL_MINUTES` | `60` | How long to keep completed tasks |
| `BIND` | `127.0.0.1` | `run-container.sh` only — host address to publish |

---

## Troubleshooting

### "port is already allocated"

Something else is using port 80 or 443. Stop the other service:

```bash
sudo systemctl stop nginx    # if using Nginx
podman-compose down
podman-compose --env-file .env up -d
```

### Container won't start

```bash
podman logs pdf-signer_app_1
```

If it says "No module named 'fitz'", the image build failed. Rebuild:

```bash
podman build -f deploy/Containerfile -t pdf-signer .
```

### Connection reset by peer (standalone container)

Rootless Podman uses `pasta` networking which may drop IPv6 loopback connections. If `curl http://localhost:8000/` fails but `curl http://127.0.0.1:8000/` works, use the IPv4 address:

```bash
curl http://127.0.0.1:8000/api/health
```

### SELinux blocks file access (Fedora/RHEL)

Symptoms: `Permission denied` from the container, or an **SELinux Alert**
saying `container_t` was denied read access on a file under your home
directory (`user_home_t`).

Fix: relabel the mounted path with `:Z` (single container) or `:z` (shared by
several containers):

```yaml
volumes:
  - ./Caddyfile:/etc/caddy/Caddyfile:ro,Z
```

For a one-off diagnostic container you can use `--security-opt label=disable`
instead — that is what `caddy validate` runs need:

```bash
podman run --rm --security-opt label=disable \
  -v "$PWD/deploy/Caddyfile:/etc/caddy/Caddyfile:ro" \
  docker.io/library/caddy:2 caddy validate --config /etc/caddy/Caddyfile
```

**Do not "fix" this by weakening the policy:**

```bash
# DON'T — disables protection for the whole host
sudo setenforce 0

# DON'T — permanently allows every container to read your home files
ausearch -c caddy --raw | audit2allow -M my-caddy && sudo semodule -i my-caddy.pp
```

`setenforce 0` reverts on reboot anyway (so it silently stops working), and an
`audit2allow` module is a permanent, host-wide hole that no audit trail will
remind you to remove.

### Can't connect to the web app

```bash
# Check if the container is running
podman ps

# Check if it's listening
curl http://localhost:8000/api/health

# Check if firewall allows it
sudo ufw status
```

### 401 on every endpoint

```bash
# The session cookie is missing or expired. Log in:
curl -c cookies.txt -X POST http://localhost:8000/api/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"<password>"}'
curl -b cookies.txt http://localhost:8000/api/session
```

For scripts, send `X-API-Key: $API_KEY` instead (when `API_KEY` is set).

### 429 "Terlalu banyak percobaan login"

That IP failed 10 login attempts and is locked for 15 minutes. The lockout is
per-IP and in-memory: other people are unaffected, and it clears on its own or
when the container restarts (`podman restart pdf-signer_app_1`).

### Everyone gets logged out on every restart

`SESSION_SECRET` is not set, so the server generates an ephemeral key that dies
with the process. Put a fixed value in `.env`:

```bash
python3 -c "import secrets; print(secrets.token_hex(32))"
```

### Caddy fails with `unrecognized directive: rate_limit`

The stock `caddy:2` image does not include the rate-limit module. This guide's
`deploy/Caddyfile` no longer uses it (rate limiting now lives in the app). If
you added your own `rate_limit` block, remove it or build a custom image with
`xcaddy`.

---

## Backup

What to back up from the VPS:

```bash
# Back up configuration
tar czf pdf-signer-backup-$(date +%Y%m%d).tar.gz \
  /opt/pdf-signer/.env \
  /opt/pdf-signer/Caddyfile

# Back up TLS certificates (if using Caddy)
podman volume inspect caddy_data
sudo tar czf caddy-backup-$(date +%Y%m%d).tar.gz /path/to/caddy_data/
```

The container image itself is not critical — you can always rebuild it from your local machine.
