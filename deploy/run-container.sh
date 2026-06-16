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
#   API_KEY             Auto-generated if empty (shown at startup)
#   AUTH_REQUIRED       true/false (default: auto if API_KEY is set)
#   MAX_UPLOAD_SIZE_MB  50

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PORT="${1:-8000}"
IMAGE_TAG="${2:-pdf-signer:latest}"
CONTAINER_NAME="pdf-signer"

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

# Generate API key if not set
if [ -z "$API_KEY" ] && [ "${AUTH_REQUIRED:-true}" != "false" ]; then
    API_KEY=$(openssl rand -base64 32)
    GENERATED_KEY=1
fi

ENV_FILE=$(mktemp)
trap 'rm -f "$ENV_FILE"' EXIT

cat > "$ENV_FILE" <<-EOF
API_KEY=${API_KEY:-}
AUTH_REQUIRED=${AUTH_REQUIRED:-true}
MAX_UPLOAD_SIZE_MB=${MAX_UPLOAD_SIZE_MB:-50}
EOF

echo "=== PDF Signer Container ==="
echo "  URL:      http://127.0.0.1:$PORT"
if [ -n "$API_KEY" ]; then
    echo "  Auth:     enabled"
    if [ -n "$GENERATED_KEY" ]; then
        echo "  API Key:  $API_KEY (save this!)"
    fi
else
    echo "  Auth:     disabled"
fi
echo ""

podman run -d \
    --name "$CONTAINER_NAME" \
    --env-file "$ENV_FILE" \
    -p "$PORT:8000" \
    --restart unless-stopped \
    --security-opt no-new-privileges \
    --read-only \
    --tmpfs /tmp:noexec,nosuid,size=256M \
    --tmpfs /app/web/static/upload:noexec,nosuid,size=256M \
    "$IMAGE_TAG"

echo "Container started. Logs: podman logs -f $CONTAINER_NAME"
echo "Stop with:     podman stop $CONTAINER_NAME"
echo "Remove with:   podman rm $CONTAINER_NAME"
