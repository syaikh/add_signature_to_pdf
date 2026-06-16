# Deployment Guide — PDF Signer

This guide covers **three deployment methods**:

1. **[Web — Podman save/load (recommended)](#1-web--podman-saveload-recommended)**  
   Build the container on your laptop, copy it as a file to the VPS. No git, no npm, no Python venv on the server needed.

2. **[Web — Bare Metal (no containers)](#2-web--bare-metal-no-containers)**  
   Run the FastAPI server directly on the machine. Requires Python + Node.js on the server.

3. **[CLI — Bare Metal (any machine)](#3-cli--bare-metal-any-machine)**  
   Just the command-line signing tool, no web server.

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

At minimum, set `API_KEY` to a random key. Generate one with:

```bash
python3 -c "import secrets; print(secrets.token_hex(32))"
```

Example `.env` for production:

```bash
APP_ENV=production
AUTH_REQUIRED=true
API_KEY=<paste-the-generated-key>
DOMAIN=localhost
PORT=8000
```

---

### Step 9: Start the Web Server

Choose **one** of these two methods:

#### Option A: Standalone (simple, no HTTPS)

```bash
cd /opt/pdf-signer
./deploy/run-container.sh 8000
```

This runs the app container directly on port 8000. Access at `http://<vps-ip>:8000`.  
If you need auth, set `API_KEY` and `AUTH_REQUIRED=true` in `.env` beforehand.

#### Option B: With Caddy proxy (production, auto-HTTPS)

```bash
cd /opt/pdf-signer
podman-compose --env-file .env up -d --profile production
```

This starts both the app and Caddy. Caddy listens on ports 80/443 and automatically provisions a Let's Encrypt TLS certificate for your domain.

The `-d` flag means "detached" — the server keeps running in the background.

---

### Step 10: Verify It's Running

```bash
# Check if the container started
podman ps
# You should see a container named "pdf-signer_app_1"

# Test the API
curl http://localhost:8000/api/sign -X POST \
  -F "pdf=@/path/to/some/file.pdf" \
  -F "signature_image=@/path/to/signature.png" \
  -F "signer_name=Test"
```

**If the API returns a signed PDF:** It works.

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

This auto-generates a random API key on first run and prints it.  
Or manually:

```bash
cp deploy/.env.example .env
nano .env   # set API_KEY and AUTH_REQUIRED=true

# Generate an API key:
python3 -c "import secrets; print(secrets.token_hex(32))"

# Run the server:
.venv/bin/uvicorn web.app:app --host 0.0.0.0 --port 8000
```

To keep it running after you close SSH, use **tmux** or **systemd**:

```bash
# Option A: tmux (quick & simple)
tmux new -s pdf-signer
.venv/bin/uvicorn web.app:app --host 0.0.0.0 --port 8000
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

## Security Checklist

Before exposing the web app to the internet, verify each:

| Item | How to check |
|------|--------------|
| API authentication enabled | `.env` has `AUTH_REQUIRED=true` |
| API key is a strong random hex string | Generated with `secrets.token_hex(32)` (64 chars) |
| HTTPS is enforced | Visit `https://your-domain.com` — no security warnings |
| Firewall blocks unused ports | `sudo ufw status` — only 22, 80, 443 open |
| Container runs as non-root | Already set in `Containerfile` (`USER appuser`) |
| Upload size is limited | `.env` has `MAX_UPLOAD_SIZE_MB=50` |
| Expired tasks are cleaned up | `.env` has `CLEANUP_INTERVAL_MINUTES=30` |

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
| `APP_ENV` | `development` | `development` or `production` |
| `AUTH_REQUIRED` | `false` | Set to `true` to require API key |
| `API_KEY` | — | Your secret key (generate with `secrets.token_hex(32)`) |
| `DOMAIN` | `localhost` | Your domain name (e.g., `sign.example.com`) |
| `PORT` | `8000` | Port the container listens on |
| `MAX_UPLOAD_SIZE_MB` | `50` | Maximum file upload size |
| `CLEANUP_INTERVAL_MINUTES` | `30` | How often to clean up old signing tasks |
| `TASK_TTL_MINUTES` | `60` | How long to keep completed tasks |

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

### SELinux blocks file access

If you see "Permission denied" errors with volumes, add `:Z` to the volume path or temporarily disable SELinux:

```bash
sudo setenforce 0
```

### Can't connect to the web app

```bash
# Check if the container is running
podman ps

# Check if it's listening
curl http://localhost:8000/api/health

# Check if firewall allows it
sudo ufw status
```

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
