#!/bin/bash
# run-container.sh - Run PDF Signer container standalone
# Usage: ./run-container.sh [port] [image_tag]
#   port      Host port to bind (default: 8000)
#   image_tag Container image to use (default: pdf-signer:latest)
#
# First build with: ./build.sh
# Or load from tar: podman load -i pdf-signer.tar
#
# Environment variables (set before running):
#   LOGIN_USERNAME     Login username (default: admin, generated on first run)
#   LOGIN_PASSWORD     Login password (generated & printed if empty)
#   SESSION_SECRET     Session signing key (generated if empty)
#   API_KEY            Optional, for scripts using X-API-Key
#   AUTH_REQUIRED      true/false (default: auto if API_KEY is set)
#   MAX_UPLOAD_SIZE_MB 50
#   BIND               Host address to publish (default: 127.0.0.1 — loopback only.
#                      Use 0.0.0.0 ONLY if you understand that login credentials
#                      then travel over the network in clear text)

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PORT="${1:-8000}"
IMAGE_TAG="${2:-pdf-signer:latest}"
CONTAINER_NAME="pdf-signer"
BIND="${BIND:-127.0.0.1}"

# Check if image exists
if ! podman image exists "$IMAGE_TAG" 2>/dev/null; then
    echo "Error: Image $IMAGE_TAG not found."
    echo "Build it first: ./build.sh"
    echo "Or load from tar: podman load -i pdf-signer.tar"
    exit 1
fi

# Stop and remove existing container with same name
if podman ps --format '{{.Names}}' | grep -q "^$CONTAINER_NAME$"; then
    echo "Stopping existing container..."
    podman stop "$CONTAINER_NAME" >/dev/null
    podman rm "$CONTAINER_NAME" >/dev/null
fi

# Generate login credentials if not set — the app is never left wide open
if [ -z "$LOGIN_PASSWORD" ]; then
    LOGIN_PASSWORD=$(openssl rand -base64 24)
    GENERATED_LOGIN=1
fi
LOGIN_USERNAME="${LOGIN_USERNAME:-admin}"
if [ -z "$SESSION_SECRET" ]; then
    SESSION_SECRET=$(openssl rand -hex 32)
fi

ENV_FILE=$(mktemp)
trap 'rm -f "$ENV_FILE"' EXIT
chmod 600 "$ENV_FILE"

cat > "$ENV_FILE" <<-EOF
LOGIN_USERNAME=${LOGIN_USERNAME}
LOGIN_PASSWORD=${LOGIN_PASSWORD}
SESSION_SECRET=${SESSION_SECRET}
SESSION_TTL_HOURS=${SESSION_TTL_HOURS:-4}
API_KEY=${API_KEY:-}
AUTH_REQUIRED=${AUTH_REQUIRED:-true}
MAX_UPLOAD_SIZE_MB=${MAX_UPLOAD_SIZE_MB:-50}
EOF

echo "=== PDF Signer Container ==="
echo "  URL:      http://${BIND}:$PORT"
if [ "$BIND" != "127.0.0.1" ] && [ "$BIND" != "localhost" ]; then
    echo ""
    echo "  PERINGATAN: BIND=$BIND mengekspos port ke jaringan tanpa TLS."
    echo "  Kata sandi login akan terkirim polos. Gunakan reverse proxy TLS"
    echo "  (podman-compose --profile production) untuk akses lintas-jaringan."
    echo ""
fi
if [ -n "$GENERATED_LOGIN" ]; then
    echo "  Login:    $LOGIN_USERNAME / $LOGIN_PASSWORD   (SIMPAN INI!)"
else
    echo "  Login:    $LOGIN_USERNAME"
fi
if [ -n "$API_KEY" ]; then
    echo "  API Key:  $API_KEY"
fi
echo ""

podman run -d \
    --name "$CONTAINER_NAME" \
    --env-file "$ENV_FILE" \
    -p "$BIND:$PORT:8000" \
    --restart unless-stopped \
    --security-opt no-new-privileges \
    --read-only \
    --tmpfs /tmp:noexec,nosuid,size=256M \
    --tmpfs /app/web/static/upload:noexec,nosuid,size=256M \
    "$IMAGE_TAG"

echo "Container started. Logs: podman logs -f $CONTAINER_NAME"
echo "Stop with:     podman stop $CONTAINER_NAME"
echo "Remove with:   podman rm $CONTAINER_NAME"
