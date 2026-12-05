#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PORT_VAL="${PORT:-}"
if [ -z "$PORT_VAL" ] && [ -f "$SCRIPT_DIR/.env" ]; then
  PORT_VAL="$(grep -E '^PORT=' "$SCRIPT_DIR/.env" | head -n1 | cut -d= -f2- | tr -d '[:space:]' || true)"
fi
PORT_VAL="${PORT_VAL:-3000}"

if ! command -v cloudflared >/dev/null 2>&1; then
  echo "ERROR: 'cloudflared' is not installed."
  echo "On EndeavourOS / Arch install with: sudo pacman -S cloudflared"
  exit 1
fi

echo "Starting free Cloudflare Quick Tunnel to http://127.0.0.1:${PORT_VAL} (no account required)..."
echo "Waiting for public HTTPS URL..."

PRINTED_URL=0
cloudflared tunnel --no-autoupdate --url "http://127.0.0.1:${PORT_VAL}" 2>&1 | while IFS= read -r line; do
  printf '%s\n' "$line"
  if [ "$PRINTED_URL" -eq 0 ]; then
    FOUND_URL="$(printf '%s\n' "$line" | grep -oE 'https://[a-zA-Z0-9-]+\.trycloudflare\.com' | head -n1 || true)"
    if [ -n "$FOUND_URL" ]; then
      PRINTED_URL=1
      echo ""
      echo "================================================================"
      echo "Paste this into Bot Setup > WhatsApp Bridge URL:"
      echo "$FOUND_URL"
      echo "================================================================"
      echo ""
    fi
  fi
done
