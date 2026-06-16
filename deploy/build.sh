#!/bin/bash
# build.sh - Build PDF Signer container image
# Usage: ./build.sh [tag]
#   tag defaults to pdf-signer:latest
#
# For deployment to another machine:
#   ./build.sh
#   podman save -o pdf-signer.tar pdf-signer:latest
#   scp pdf-signer.tar user@host:
#   # On target machine:
#   podman load -i pdf-signer.tar
#   ./run-container.sh

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TAG="${1:-pdf-signer:latest}"

echo "=== Building PDF Signer container ==="
echo "  Tag:      $TAG"
echo ""

cd "$SCRIPT_DIR/.."

# --format=docker is required for HEALTHCHECK support
podman build \
    -f deploy/Containerfile \
    -t "$TAG" \
    --format=docker \
    .

echo ""
echo "Done: $TAG"
echo ""
echo "To export for another machine:"
echo "  podman save -o pdf-signer.tar $TAG"
echo "  scp pdf-signer.tar user@target-host:"
echo ""
echo "On target machine:"
echo "  podman load -i pdf-signer.tar"
echo "  ./deploy/run-container.sh"
