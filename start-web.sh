#!/bin/bash
# start-web.sh - Start PDF Signer web interface
# Usage: ./start-web.sh [port]

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PORT="${1:-8000}"
HOST="${HOST:-0.0.0.0}"
PYTHON_EXE="$SCRIPT_DIR/.venv/bin/python"
ENV_FILE="$SCRIPT_DIR/.env"

if [ ! -f "$PYTHON_EXE" ]; then
    echo "Error: Virtual environment not found at $PYTHON_EXE"
    echo "Create one with: uv sync --extra web"
    exit 1
fi

if ! "$PYTHON_EXE" -c "import uvicorn" 2>/dev/null; then
    echo "Error: uvicorn not installed. Run: uv sync --extra web"
    exit 1
fi

# Load existing .env (kalau ada) dan kunci aksesnya — berisi rahasia.
if [ -f "$ENV_FILE" ]; then
    set -a; source "$ENV_FILE"; set +a
    chmod 600 "$ENV_FILE"
fi

# API key untuk skrip non-browser (opsional, dipakai lewat header X-API-Key)
if [ -z "$API_KEY" ] && [ "${AUTH_REQUIRED:-true}" != "false" ]; then
    API_KEY=$(openssl rand -base64 32)
    echo "API_KEY=$API_KEY" >> "$ENV_FILE"
    echo "AUTH_REQUIRED=true" >> "$ENV_FILE"
    echo "  Created .env with auto-generated API key"
fi

# Kredensial login — tanpa ini aplikasi terbuka untuk semua orang di jaringan.
LOGIN_USERNAME="${LOGIN_USERNAME:-admin}"
if [ -z "$LOGIN_PASSWORD" ]; then
    LOGIN_PASSWORD=$(openssl rand -base64 24)
    GENERATED_LOGIN=1
    {
        echo "LOGIN_USERNAME=$LOGIN_USERNAME"
        echo "LOGIN_PASSWORD=$LOGIN_PASSWORD"
    } >> "$ENV_FILE"
fi
if [ -z "$SESSION_SECRET" ]; then
    SESSION_SECRET=$(openssl rand -hex 32)
    echo "SESSION_SECRET=$SESSION_SECRET" >> "$ENV_FILE"
fi
SESSION_TTL_HOURS="${SESSION_TTL_HOURS:-4}"

export API_KEY AUTH_REQUIRED
export LOGIN_USERNAME LOGIN_PASSWORD SESSION_SECRET SESSION_TTL_HOURS
chmod 600 "$ENV_FILE"

echo "=== PDF Signer Web ==="
echo "  URL:      http://localhost:$PORT"
if [ -n "$GENERATED_LOGIN" ]; then
    echo "  Login:    $LOGIN_USERNAME / $LOGIN_PASSWORD   (SIMPAN INI!)"
else
    echo "  Login:    $LOGIN_USERNAME"
fi
if [ -n "$API_KEY" ]; then
    echo "  API Key:  $API_KEY (untuk skrip/curl)"
fi

if [ "$HOST" != "127.0.0.1" ] && [ "$HOST" != "localhost" ]; then
    echo ""
    echo "  PERINGATAN: HOST=$HOST mengekspos server ke jaringan tanpa TLS."
    echo "  Kata sandi akan terkirim polos di jaringan lokal."
    echo "  Untuk akses lintas-jaringan, jalankan di belakang reverse proxy"
    echo "  dengan TLS (lihat DEPLOY.md), atau set HOST=127.0.0.1 dan"
    echo "  akses lewat SSH tunnel."
fi
echo ""
echo "Starting server..."

exec "$PYTHON_EXE" -m uvicorn web.app:app \
    --host "$HOST" \
    --port "$PORT" \
    --proxy-headers
