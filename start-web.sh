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
echo "  Auth:     $(if [ "$AUTH_REQUIRED" = "true" ]; then echo "enabled (set API_KEY)"; else echo "disabled"; fi)"
echo ""
echo "Starting server..."

exec "$PYTHON_EXE" -m uvicorn web.app:app \
    --host "$HOST" \
    --port "$PORT" \
    --reload
