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
cd /path/to/add_signature_to_pdf
podman build -f deploy/Containerfile -t pdf-signer .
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
podman save -o pdf-signer.tar pdf-signer
```

What this does: Creates a single file called `pdf-signer.tar` containing the entire container image.

Check the file size:

```bash
ls -lh pdf-signer.tar
# Expected: ~400-600 MB
```

---

### Step 4: Copy the tar File to Your VPS

Use `scp` (secure copy). Replace `user@your-server-ip` with your actual VPS details:

```bash
scp pdf-signer.tar user@your-server-ip:/tmp/
```

You will be prompted for your SSH password. The transfer may take a few minutes.

> **Don't have `scp`?** Alternative: upload via SFTP (FileZilla, Cyberduck) or any file manager your VPS provider gives you.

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

Create a folder for the project on the VPS and copy the necessary config files:

```bash
mkdir -p /opt/pdf-signer
```

You need to create these two files in `/opt/pdf-signer/`:

**File 1: `podman-compose.yml`** — Tells Podman how to run the container.

Create it:

```bash
cat > /opt/pdf-signer/podman-compose.yml << 'COMPOSE'
version: "3.9"

services:
  app:
    image: pdf-signer:latest
    ports:
      - "${PORT:-8000}:8000"
    environment:
      - APP_ENV=${APP_ENV:-development}
      - AUTH_REQUIRED=${AUTH_REQUIRED:-false}
      - API_KEY=${API_KEY:-}
      - MAX_UPLOAD_SIZE_MB=${MAX_UPLOAD_SIZE_MB:-50}
      - CLEANUP_INTERVAL_MINUTES=${CLEANUP_INTERVAL_MINUTES:-30}
      - TASK_TTL_MINUTES=${TASK_TTL_MINUTES:-60}
    security_opt:
      - no-new-privileges:true
    read_only: true
    tmpfs:
      - /tmp:noexec,nosuid,size=256M
    restart: unless-stopped

  proxy:
    image: docker.io/library/caddy:2
    ports:
      - "80:80"
      - "443:443"
    volumes:
      - ./Caddyfile:/etc/caddy/Caddyfile:ro
      - caddy_data:/data
    environment:
      - DOMAIN=${DOMAIN:-localhost}
    restart: unless-stopped
    profiles:
      - production
    depends_on:
      - app

volumes:
  caddy_data:
COMPOSE
```

**File 2: `Caddyfile`** — The web server that handles HTTPS automatically.

Create it:

```bash
cat > /opt/pdf-signer/Caddyfile << 'CADDY'
{$DOMAIN:localhost} {
    reverse_proxy app:8000 {
        trusted_proxies private_ranges
    }

    header {
        X-Content-Type-Options "nosniff"
        X-Frame-Options "DENY"
        X-XSS-Protection "1; mode=block"
        Referrer-Policy "no-referrer"
        Permissions-Policy "camera=(), microphone=(), geolocation=()"
    }

    rate_limit {
        zone api {
            key {remote_host}
            events 100
            window 1m
        }
    }

    log {
        output file /data/access.log {
            roll_size 50mb
            roll_keep 5
        }
    }

    encode gzip
}
CADDY
```

---

### Step 8: Create the Environment File

```bash
cat > /opt/pdf-signer/.env << 'ENV'
APP_ENV=production
AUTH_REQUIRED=true
API_KEY=<YOUR_SECRET_KEY>
DOMAIN=localhost
PORT=8000
MAX_UPLOAD_SIZE_MB=50
CLEANUP_INTERVAL_MINUTES=30
TASK_TTL_MINUTES=60
ENV
```

> **Important:** Replace `<YOUR_SECRET_KEY>` with a random key. Run this command to generate one:
> ```bash
> python3 -c "import secrets; print(secrets.token_hex(32))"
> ```

---

### Step 9: Start the Web Server

```bash
cd /opt/pdf-signer
podman-compose --env-file .env up -d
```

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

```bash
# Allow your user to run background services
sudo loginctl enable-linger $(whoami)

# Save the container as a systemd service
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
podman build -f deploy/Containerfile -t pdf-signer .  # rebuild
podman save -o pdf-signer.tar pdf-signer              # save to file
scp pdf-signer.tar user@vps:/tmp/                      # copy to VPS

# On the VPS
podman load -i /tmp/pdf-signer.tar                     # load new image
podman-compose --env-file .env up -d                   # restart with new image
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

### Step 4 — Configure Environment

```bash
cp deploy/.env.example .env
```

Edit `.env` using a text editor (like `nano .env`). Set at minimum:

```
APP_ENV=production
AUTH_REQUIRED=true
API_KEY=<your-generated-key>
```

Generate an API key:

```bash
python3 -c "import secrets; print(secrets.token_hex(32))"
```

### Step 5 — Run the Server

```bash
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
