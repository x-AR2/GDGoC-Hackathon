#!/usr/bin/env bash
set -euo pipefail

resolve_script_dir() {
  local source="${BASH_SOURCE[0]}"
  while [ -L "$source" ]; do
    local dir
    dir="$(cd -P "$(dirname "$source")" >/dev/null 2>&1 && pwd)"
    source="$(readlink "$source")"
    [[ "$source" != /* ]] && source="$dir/$source"
  done
  cd -P "$(dirname "$source")" >/dev/null 2>&1 && pwd
}

SCRIPT_DIR="$(resolve_script_dir)"
PARENT_DIR="$(cd "$SCRIPT_DIR/.." 2>/dev/null && pwd || true)"
REPO_DIR=""

for candidate in \
  "$SCRIPT_DIR" \
  "${SELLER_SHIELD_DIR:-}" \
  "$PARENT_DIR" \
  "$HOME/Projects/Seller-Shield" \
  "$HOME/Seller-Shield"; do
  if [ -n "$candidate" ] && [ -f "$candidate/bridge/scripts/tunnelLauncher.js" ]; then
    REPO_DIR="$candidate"
    break
  fi
done

if [ -z "$REPO_DIR" ]; then
  echo "ERROR: Could not locate Seller-Shield repository (bridge/scripts/tunnelLauncher.js not found)." >&2
  echo "Run this script from the Seller-Shield folder or set SELLER_SHIELD_DIR=/path/to/Seller-Shield." >&2
  exit 1
fi

if ! command -v node >/dev/null 2>&1; then
  echo "ERROR: 'node' (Node.js 20+) is not installed or not on PATH." >&2
  echo "Install Node.js 20+ (e.g. Arch: sudo pacman -S nodejs npm | macOS: brew install node | https://nodejs.org/)." >&2
  exit 1
fi

exec node "$REPO_DIR/bridge/scripts/tunnelLauncher.js" "$@"
