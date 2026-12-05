#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$SCRIPT_DIR"

echo "=== SakhiSafe WhatsApp Bridge Setup ==="

for cmd in node npm openssl; do
  if ! command -v "$cmd" >/dev/null 2>&1; then
    echo "ERROR: '$cmd' is not installed. On EndeavourOS / Arch run: sudo pacman -S nodejs npm openssl"
    exit 1
  fi
done

NODE_MAJOR="$(node -p "process.versions.node.split('.')[0]")"
if [ "$NODE_MAJOR" -lt 20 ]; then
  echo "ERROR: Node.js 20+ is required (found $(node -v))."
  exit 1
fi

echo "Installing npm packages..."
npm install

ENV_FILE="$SCRIPT_DIR/.env"
if [ ! -f "$ENV_FILE" ]; then
  cp "$SCRIPT_DIR/.env.example" "$ENV_FILE"
  chmod 600 "$ENV_FILE"
  echo "Created $ENV_FILE from .env.example."
else
  echo "Keeping existing $ENV_FILE (will only fill empty keys you choose to update)."
fi

set_env_var() {
  local key="$1"
  local val="$2"
  node -e '
    const fs = require("node:fs");
    const file = process.argv[1];
    const key = process.argv[2];
    const val = process.argv[3];
    const lines = fs.readFileSync(file, "utf8").split(/\r?\n/);
    let found = false;
    const out = lines.map((line) => {
      if (line.startsWith(key + "=")) {
        found = true;
        return key + "=" + val;
      }
      return line;
    });
    if (!found) out.push(key + "=" + val);
    fs.writeFileSync(file, out.filter((l, i, arr) => i < arr.length - 1 || l !== "").join("\n") + "\n", { mode: 0o600 });
  ' "$ENV_FILE" "$key" "$val"
}

get_env_var() {
  local key="$1"
  node -e '
    const fs = require("node:fs");
    const lines = fs.readFileSync(process.argv[1], "utf8").split(/\r?\n/);
    const key = process.argv[2] + "=";
    const match = lines.find((l) => l.startsWith(key));
    process.stdout.write(match ? match.slice(key.length).trim() : "");
  ' "$ENV_FILE" "$key"
}

CURRENT_ENC_KEY="$(get_env_var SESSION_ENCRYPTION_KEY)"
if [ -z "$CURRENT_ENC_KEY" ]; then
  GENERATED_KEY="$(openssl rand -hex 32)"
  set_env_var "SESSION_ENCRYPTION_KEY" "$GENERATED_KEY"
  echo "Generated fresh 32-byte SESSION_ENCRYPTION_KEY."
else
  echo "Keeping existing SESSION_ENCRYPTION_KEY."
fi

CURRENT_OR_KEY="$(get_env_var OPENROUTER_API_KEY)"
if [ -z "$CURRENT_OR_KEY" ]; then
  echo ""
  echo "Enter your free OpenRouter API key (input hidden, get one free at https://openrouter.ai/keys):"
  read -rs OPENROUTER_INPUT
  echo ""
  if [ -n "$OPENROUTER_INPUT" ]; then
    set_env_var "OPENROUTER_API_KEY" "$OPENROUTER_INPUT"
    echo "Saved OPENROUTER_API_KEY to .env."
  else
    echo "Skipped OPENROUTER_API_KEY (you can add it later in bridge/.env)."
  fi
fi

CURRENT_SA_PATH="$(get_env_var FIREBASE_SERVICE_ACCOUNT_PATH)"
if [ -z "$CURRENT_SA_PATH" ]; then
  echo ""
  echo "Enter full path to your Firebase service account JSON (must live OUTSIDE this git repo, e.g. ~/.config/sakhisafe/service-account.json):"
  read -r SA_PATH_RAW
  SA_PATH_EXPANDED="${SA_PATH_RAW/#\~/$HOME}"
  if [ -n "$SA_PATH_EXPANDED" ]; then
    RESOLVED_SA="$(realpath -m "$SA_PATH_EXPANDED")"
    RESOLVED_REPO="$(realpath -m "$REPO_ROOT")"
    if command -v git >/dev/null 2>&1 && git -C "$SCRIPT_DIR" rev-parse --show-toplevel >/dev/null 2>&1; then
      RESOLVED_REPO="$(realpath -m "$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel)")"
    fi
    if [[ "$RESOLVED_SA" == "$RESOLVED_REPO" || "$RESOLVED_SA" == "$RESOLVED_REPO/"* ]]; then
      echo "ERROR: Refusing service account file inside the git repository ($RESOLVED_REPO)."
      echo "Move the JSON to ~/.config/sakhisafe/service-account.json first so secrets are never committed."
      exit 1
    fi
    if [ ! -f "$RESOLVED_SA" ]; then
      echo "ERROR: File not found: $RESOLVED_SA"
      exit 1
    fi
    PROJECT_FROM_SA="$(node -e '
      const fs = require("node:fs");
      const raw = fs.readFileSync(process.argv[1], "utf8");
      const data = JSON.parse(raw);
      if (data.type !== "service_account" || !data.project_id || !data.private_key || !data.client_email) {
        process.exit(2);
      }
      process.stdout.write(String(data.project_id));
    ' "$RESOLVED_SA")" || {
      echo "ERROR: Service account JSON failed validation (must contain type=service_account, project_id, private_key, client_email)."
      exit 1
    }
    set_env_var "FIREBASE_SERVICE_ACCOUNT_PATH" "$RESOLVED_SA"
    set_env_var "FIREBASE_PROJECT_ID" "$PROJECT_FROM_SA"
    echo "Validated service account JSON for Firebase project: $PROJECT_FROM_SA"
  fi
fi

echo ""
echo "Running doctor checks..."
npm run doctor
