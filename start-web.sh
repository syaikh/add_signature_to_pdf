#!/bin/bash
# start-web.sh - Start PDF Signer web interface
# Usage: ./start-web.sh [port]

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PORT="${1:-8000}"
HOST="${HOST:-0.0.0.0}"
PYTHON_EXE="$SCRIPT_DIR/.venv/bin/python"

if [ ! -f "$PYTHON_EXE" ]; then
    echo "Error: Virtual environment not found at $PYTHON_EXE"
    echo "Create one with: uv sync --extra web"
    exit 1
fi

# Check if uvicorn is available
if ! "$PYTHON_EXE" -c "import uvicorn" 2>/dev/null; then
    echo "Error: uvicorn not installed. Run: uv sync --extra web"
    exit 1
fi

echo "=== PDF Signer Web ==="
echo "  URL:      http://localhost:$PORT"

if [ -n "$API_KEY" ]; then
    echo "  Auth:     enabled"
elif [ "$AUTH_REQUIRED" = "true" ]; then
    echo "  Auth:     enabled"
else
    echo "  Auth:     disabled"
    echo "  Hint:     export API_KEY=\"\$(openssl rand -base64 32)\""
    echo "            then re-run this script"
fi
echo ""
echo "Starting server..."

exec "$PYTHON_EXE" -m uvicorn web.app:app \
    --host "$HOST" \
    --port "$PORT"
