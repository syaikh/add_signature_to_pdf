# Deployment Guide — PDF Signer

This document covers **four deployment scenarios**:

1. [CLI — Bare Metal (any machine)](#1-cli-bare-metal)
2. [Web — Bare Metal (VPS without containers)](#2-web-bare-metal)
3. [Web — Podman (recommended for VPS)](#3-web-podman-recommended)
4. [CLI — Podman (headless batch processing)](#4-cli-podman)

---

## Prerequisites

| Scenario | Requires |
|----------|----------|
| CLI (bare metal) | Python 3.10+, pip |
| Web (bare metal) | Python 3.10+, pip, Node.js 20+ |
| Web (Podman) | Podman 4+, podman-compose |
| CLI (Podman) | Podman 4+ |

**Hardware minimum:** 1 CPU core, 512 MB RAM, 1 GB disk.
**Hardware recommended:** 2 CPU cores, 1 GB RAM, 10 GB disk (for concurrent signing).

---

## 1. CLI — Bare Metal

### 1.1 — Transfer Source Code

```bash
# Option A: Clone from git (if hosted remotely)
git clone https://github.com/YOUR_USER/add_signature_to_pdf.git /opt/pdf-signer
cd /opt/pdf-signer

# Option B: Copy from local machine to VPS
rsync -avz --exclude '.venv' --exclude '__pycache__' --exclude 'node_modules' \
  ./add_signature_to_pdf/ user@vps:/opt/pdf-signer/
```

### 1.2 — Install System Dependencies

```bash
# Debian / Ubuntu
sudo apt update && sudo apt install -y python3 python3-pip python3-venv

# Fedora / RHEL
sudo dnf install -y python3 python3-pip
```

### 1.3 — Install Python Dependencies

```bash
cd /opt/pdf-signer
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
```

### 1.4 — Run

```bash
# Single directory batch
.venv/bin/python main.py \
  --input  ./input \
  --output ./output \
  --name   "Nama Penandatangan" \
  --signature ./tanda_tangan.png \
  --workers 4
```

**Cron job for recurring signing:**

```bash
# Run every hour
echo "*/60 * * * * cd /opt/pdf-signer && .venv/bin/python main.py --input ./incoming --output ./signed --name 'Admin' --signature ./sig.png --workers 2 >> /var/log/pdf-signer.log 2>&1" | sudo crontab -u pdfsigner -
```

---

## 2. Web — Bare Metal

### 2.1 — Transfer & Install Python Dependencies

```bash
cd /opt/pdf-signer
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements-web.txt
```

### 2.2 — Build Frontend

```bash
cd frontend
npm install
npm run build    # outputs to ../web/static/
cd ..
```

### 2.3 — Configure Environment

```bash
cp deploy/.env.example .env
# Edit .env with your settings:
#   APP_ENV=production
#   AUTH_REQUIRED=true
#   API_KEY=<generate a 64-char random string>
```

Generate a secure API key:

```bash
python3 -c "import secrets; print(secrets.token_hex(32))"
```

### 2.4 — Run with Systemd

```bash
sudo cp deploy/pdf-signer-web-baremetal.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now pdf-signer-web-baremetal
```

Check status:

```bash
sudo systemctl status pdf-signer-web-baremetal
journalctl -u pdf-signer-web-baremetal -f
```

### 2.5 — Set Up Reverse Proxy (Nginx example)

```nginx
server {
    listen 80;
    server_name sign.example.com;
    return 301 https://$server_name$request_uri;
}

server {
    listen 443 ssl;
    server_name sign.example.com;

    ssl_certificate /etc/letsencrypt/live/sign.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/sign.example.com/privkey.pem;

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
# Obtain TLS cert
sudo apt install -y certbot python3-certbot-nginx
sudo certbot --nginx -d sign.example.com
```

---

## 3. Web — Podman (Recommended)

This is the **recommended production deployment** — self-contained, rootless, no system package conflicts.

### 3.1 — Install Podman & podman-compose

```bash
# Debian / Ubuntu
sudo apt update && sudo apt install -y podman podman-compose

# Fedora / RHEL (podman-compose via pip)
sudo dnf install -y podman
pip3 install podman-compose
```

Verify:

```bash
podman version
podman-compose version
```

### 3.2 — Enable Rootless Podman (VPS setup)

```bash
# Allow user to run rootless containers with lingering
sudo loginctl enable-linger $(whoami)

# Check cgroup v2 is enabled
cat /sys/fs/cgroup/cgroup.controllers
```

### 3.3 — Transfer Source Code

```bash
# On your local machine
rsync -avz --exclude '.venv' --exclude '__pycache__' --exclude 'node_modules' --exclude '.git' \
  ./add_signature_to_pdf/ user@vps:/opt/pdf-signer/

# On VPS
cd /opt/pdf-signer
```

### 3.4 — Configure Environment

```bash
cp deploy/.env.example .env
```

Edit `.env`:

```bash
APP_ENV=production
AUTH_REQUIRED=true
API_KEY=<64-char-hex-key>
DOMAIN=sign.example.com
```

Generate the API key:

```bash
python3 -c "import secrets; print(secrets.token_hex(32))"
```

### 3.5 — Build and Start

```bash
# Build the container image
podman build -f deploy/Containerfile -t pdf-signer .

# Start without TLS (for testing behind your own reverse proxy)
podman-compose --env-file .env up -d

# Start with TLS (Caddy auto-provisions Let's Encrypt certs)
podman-compose --env-file .env --profile production up -d
```

Verify:

```bash
curl -s http://localhost:8000/api/health
# Wait for Caddy TLS
curl -s https://sign.example.com/api/health
```

### 3.6 — Systemd Service (Auto-start on Boot)

```bash
# Generate systemd unit from the running container
podman generate systemd --new --name pdf-signer_app_1 > ~/.config/systemd/user/pdf-signer-web.service
systemctl --user daemon-reload
systemctl --user enable --now pdf-signer-web.service

# Enable user service on boot (run this as root once)
sudo loginctl enable-linger $(whoami)
```

### 3.7 — Monitoring & Logs

```bash
# Container logs
podman logs -f pdf-signer_app_1

# Systemd journal
journalctl --user -u pdf-signer-web -f

# Resource usage
podman stats pdf-signer_app_1
```

### 3.8 — Updates

```bash
cd /opt/pdf-signer
git pull                                    # pull latest code
podman build -f deploy/Containerfile -t pdf-signer .  # rebuild image
podman-compose --env-file .env up -d        # restart with new image
```

---

## 4. CLI — Podman

For headless batch processing where you don't want to install Python on the host.

### 4.1 — Build the Image

```bash
cd /opt/pdf-signer
podman build -f deploy/Containerfile -t pdf-signer .
```

### 4.2 — Run One-off Signing

```bash
podman run --rm \
  -v ./input:/input:Z \
  -v ./output:/output:Z \
  pdf-signer \
  python -m cli.main \
    --input /input \
    --output /output \
    --name "Nama" \
    --signature /app/web/static/sig.png
```

(The `:Z` flag is for SELinux — omit if not using SELinux.)

### 4.3 — Systemd Timer for Scheduled Batch

Create `deploy/pdf-signer-cli.service`:

```ini
[Unit]
Description=PDF Signer CLI Batch

[Service]
Type=oneshot
ExecStart=podman run --rm \
  -v /opt/pdf-signer/input:/input:Z \
  -v /opt/pdf-signer/output:/output:Z \
  pdf-signer \
  python -m cli.main --input /input --output /output --name "Admin" --signature /app/web/static/sig.png
```

Create `deploy/pdf-signer-cli.timer`:

```ini
[Unit]
Description=Run PDF Signer CLI every hour

[Timer]
OnCalendar=hourly
Persistent=true

[Install]
WantedBy=timers.target
```

```bash
sudo cp deploy/pdf-signer-cli.service /etc/systemd/system/
sudo cp deploy/pdf-signer-cli.timer /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now pdf-signer-cli.timer
```

---

## Security Checklist

| Item | Status |
|------|--------|
| API authentication enabled (`AUTH_REQUIRED=true`) | ☐ |
| API key is a strong random hex string (64+ chars) | ☐ |
| HTTPS enforced (Caddy or Nginx + Let's Encrypt) | ☐ |
| Firewall: only ports 80/443 open | ☐ |
| Container runs as non-root user (`USER appuser`) | ☐ |
| Filesystem is read-only except tmpfs | ☐ |
| Rate limiting enabled on API | ☐ |
| Upload size limited (`MAX_UPLOAD_SIZE_MB`) | ☐ |
| Expired task cleanup enabled | ☐ |
| No secrets in git or container image | ☐ |

Verify firewall:

```bash
sudo ufw allow 80/tcp
sudo ufw allow 443/tcp
sudo ufw allow 22/tcp
sudo ufw enable
sudo ufw status
```

---

## Environment Variables Reference

| Variable | Default | Required | Description |
|----------|---------|----------|-------------|
| `APP_ENV` | `development` | No | `development` or `production` |
| `AUTH_REQUIRED` | `false` | No | Require `X-API-Key` header |
| `API_KEY` | — | If auth on | 64-char hex key for auth |
| `DOMAIN` | `localhost` | If TLS | Domain for Caddy TLS cert |
| `PORT` | `8000` | No | Container port mapping |
| `MAX_UPLOAD_SIZE_MB` | `50` | No | Max upload file size (MB) |
| `CLEANUP_INTERVAL_MINUTES` | `30` | No | Expired task cleanup interval |
| `TASK_TTL_MINUTES` | `60` | No | Task retention duration |

---

## Troubleshooting

### "port is already allocated"

```bash
podman-compose down
# Wait 5 seconds
podman-compose --env-file .env up -d
```

### Container exits immediately

```bash
podman logs pdf-signer_app_1
# Common fix: rebuild with latest code
podman build -f deploy/Containerfile -t pdf-signer .
```

### SELinux blocking volume mounts

```bash
# Use :Z flag on volume mounts, or disable SELinux for testing:
sudo setenforce 0
```

### "Cannot connect to the Docker daemon"

This is a Podman deployment — you don't need Docker. Ensure `podman` and `podman-compose` are installed:

```bash
which podman-compose
podman info
```

### "No module named 'fitz'"

The venv is missing PyMuPDF. Reinstall:

```bash
source .venv/bin/activate
pip install -r requirements-web.txt
```

---

## Backup & Restore

### What to Back Up

| Item | Location | Frequency |
|------|----------|-----------|
| Environment config | `/opt/pdf-signer/.env` | Once (after setup) |
| Signature image | `/opt/pdf-signer/*.png` | Once |
| Input PDFs (optional) | `/opt/pdf-signer/input/` | As needed |
| Caddy data (TLS certs) | `caddy_data` volume | Monthly |

### Backup Commands

```bash
# Back up config and signatures
tar czf pdf-signer-backup-$(date +%Y%m%d).tar.gz \
  /opt/pdf-signer/.env \
  /opt/pdf-signer/*.png \
  /opt/pdf-signer/*.jpeg

# Back up Caddy TLS certs
podman volume inspect caddy_data
sudo tar czf caddy-backup-$(date +%Y%m%d).tar.gz /var/lib/containers/storage/volumes/caddy_data/_data/
```
