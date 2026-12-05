# SakhiSafe Linked-Devices WhatsApp Bridge (Free / No Meta Fees)

Node.js multi-seller WhatsApp bridge built on `@whiskeysockets/baileys` (`6.7.24`), `firebase-admin`, AES-256-GCM encrypted Firestore session storage (`bridge_sessions/{uid}`), and shared `/backend/src` OpenRouter free-model + order reconciliation modules.

## Honest Expectations & Safety Warning (Read Before Linking)

- **Unofficial WhatsApp Web Client:** Baileys emulates WhatsApp Web over Linked Devices. It is NOT an official Meta Business API.
- **Ban / Restriction Risk:** WhatsApp can temporarily restrict or disconnect numbers that trigger automated spam heuristics. **Always use a dedicated or spare business WhatsApp number**, never a critical personal number.
- **Always Online Requirement:** Automated buyer replies and `PAID` / `PARTIAL` status updates only run while this Node.js bridge process (and its HTTPS tunnel) is running and connected to the internet.
- **Zero Local Sessions:** WhatsApp session credentials are encrypted with `AES-256-GCM` (`SESSION_ENCRYPTION_KEY`) and stored in Firestore (`bridge_sessions/{uid}`). Client SDK access to `bridge_sessions` is completely blocked by `firestore.rules`.

---

## EndeavourOS / Arch Linux Laptop Setup (Free)

### 1. Install Prerequisites

```bash
sudo pacman -S --needed nodejs npm openssl cloudflared
```

### 2. Download Your Firebase Service Account JSON

1. Open Firebase Console -> **Project Settings** -> **Service Accounts** -> **Generate new private key**.
2. Save the file **outside** this git repository, for example:

```bash
mkdir -p ~/.config/sakhisafe
chmod 700 ~/.config/sakhisafe
mv ~/Downloads/*firebase-adminsdk*.json ~/.config/sakhisafe/service-account.json
chmod 600 ~/.config/sakhisafe/service-account.json
```

### 3. Run Interactive Setup & Doctor

```bash
cd bridge
chmod +x setup.sh tunnel.sh
./setup.sh
```

`setup.sh` verifies `node`, `npm`, and `openssl`, installs npm packages, creates `bridge/.env` from `.env.example`, generates a 32-byte `SESSION_ENCRYPTION_KEY`, prompts (hidden input) for your free `OPENROUTER_API_KEY`, validates your Firebase service account JSON without printing it, refuses files inside the git repository, and runs `npm run doctor`.

You can re-run diagnostics anytime:

```bash
npm run doctor
```

### 4. One-Command Bridge + Quick Tunnel Launcher (Linux/macOS & Windows)

From the repository root:

```bash
# Linux / macOS
chmod +x tunnel.sh
./tunnel.sh
```

```bat
REM Windows (Command Prompt / PowerShell / double-click)
tunnel.bat
```

Optional flags: pass a custom port (e.g. `./tunnel.sh 3005` or `tunnel.bat 3005`) or `--no-pull` to skip `git pull`.

What this launcher does automatically:
- Pulls the latest git updates (when inside a git clone) and ensures `bridge/` npm dependencies are installed.
- Stops any old bridge running on the target port and starts a detached background bridge process (logs saved to `bridge/bridge.log`).
- Starts a free Cloudflare Quick Tunnel, saves the URL to `bridge/last-url.txt`, copies it to your clipboard, and publishes it to Firestore (`bridge_config/current`) so the Android app discovers it automatically.
- Pressing `Ctrl+C` stops only the tunnel while leaving the bridge running in the background.

### 5. Manual Foreground Mode (`npm run dev:all`)

```bash
cd bridge
npm run dev:all
```

Look for the line:

```text
Paste this into Bot Setup > WhatsApp Bridge URL:
https://<random-words>.trycloudflare.com
```

Paste that HTTPS URL into the SakhiSafe Android app under **Bot Setup -> WhatsApp Bridge Server -> Bridge Server URL**, tap **Save Bridge**, tick the safety checkbox, and tap **Link with a code** (enter `03XX` or `923XX`) or **Scan a QR**.

---

## Docker Usage (Build From Repo Root)

Because `/bridge` imports shared modules from `/backend/src`, build with the repository root as the Docker build context:

```bash
docker build -f bridge/Dockerfile -t sakhisafe-bridge .
docker run --rm -p 3000:3000 \
  --env-file bridge/.env \
  -v "$HOME/.config/sakhisafe/service-account.json:/run/secrets/sa.json:ro" \
  -e FIREBASE_SERVICE_ACCOUNT_PATH=/run/secrets/sa.json \
  sakhisafe-bridge
```

---

## API Endpoints

All endpoints except `GET /health` require `Authorization: Bearer <Firebase ID Token>`. Seller identity (`uid`) is read **only** from the verified Firebase ID token.

| Method & Path | Auth | Purpose |
| --- | --- | --- |
| `GET /health` | None | Liveness probe (`{ ok: true, service, activeSessions }`) |
| `GET /status` | Bearer ID token | `{ state, phoneMasked, repliesToday, dailyCap, lastError }` |
| `POST /link/code` | Bearer ID token | `{ phone }` -> 8-character WhatsApp pairing code + `expiresAtMs` |
| `GET /link/qr` | Bearer ID token | Current WhatsApp Linked-Devices QR string + `expiresAtMs` |
| `POST /disconnect` | Bearer ID token | Logs out socket and deletes `bridge_sessions/{uid}` |

---

## Troubleshooting Table

| Symptom | Likely Cause | Fix |
| --- | --- | --- |
| `/health` fails or times out in app | Bridge not running, wrong port, or tunnel stopped | Run `npm run dev:all` in `bridge/`, verify `npm run doctor`, and paste the latest tunnel URL into Bot Setup. |
| `401 Unauthorized` from bridge | Seller not signed into Google in app, stale ID token, or wrong `FIREBASE_PROJECT_ID` | Sign out and sign back in inside SakhiSafe Android app; check `FIREBASE_PROJECT_ID` in `bridge/.env`. |
| 8-char pairing code does not appear | Wrong phone format, WhatsApp socket still handshaking, or phone offline | Use `03XXXXXXXXX` or `923XXXXXXXXX`; wait 5 seconds and tap **Link with a code** again (bridge auto-retries once). |
| Session logged out or `"connection replaced"` error | Logged out from phone Linked Devices, another bridge running with same account, or restriction warning | Stop duplicate bridge instances, tap **Disconnect** in Bot Setup, and re-link (use a spare number if restricted). |
| Tunnel URL changed after restart | Free `trycloudflare.com` quick tunnels issue a new URL on each restart | Copy the newly printed `https://*.trycloudflare.com` URL and paste it into **Bot Setup -> Bridge Server URL**. |
