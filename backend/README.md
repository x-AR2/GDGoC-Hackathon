# SakhiSafe Cloudflare Worker Backend (Zero-Cost / No Credit Card)

This directory contains the Cloudflare Worker backend for:
- `POST /ai` (OpenRouter free-model proxy with ordered fallback, Firebase ID token auth, per-user rate limit, and output sanitizer)
- `GET` & `POST /whatsapp-webhook` (optional official Meta WhatsApp Cloud API webhook with strict `$0` cost guardrails)

## Why a Worker Proxy?
- Keeps `OPENROUTER_API_KEY`, `META_ACCESS_TOKEN`, `META_APP_SECRET`, and `META_VERIFY_TOKEN` completely out of the Android APK, `BuildConfig`, and Git repo.
- Verifies each Android request using the user's **Firebase Auth ID Token** (`Authorization: Bearer <idToken>`).
- Applies per-user rate limiting (`RATE_LIMIT_MAX_PER_MIN`, default `18/min`).
- Tries an ordered chain of `:free` OpenRouter models (`OPENROUTER_TEXT_MODELS` and `OPENROUTER_VISION_MODELS` in `wrangler.toml`), automatically failing over on timeouts, `429`, provider errors, empty replies, or invalid JSON.

## OpenRouter Free-Tier Rate Limits (Verified)
- **20 requests/minute** across all `:free` models combined.
- **50 requests/day (UTC)** on `$0` accounts (no credit card required). Purchasing `$10+` lifetime credits permanently upgrades the free-model daily quota to **1,000 requests/day**.
- **What this means for real usage:** On a completely `$0` / zero-card OpenRouter account (`50 RPD`), a single small boutique can comfortably run roughly **10 to 15 multi-turn customer chats plus receipt checks per day**. SakhiSafe defaults its WhatsApp auto-reply daily guardrail to **35/day** (configurable 20, 35, or 50 in Bot Setup) to reserve headroom for manual receipt verification.

## Zero-Cost WhatsApp Integration & Cost Guardrails
SakhiSafe supports **two zero-cost WhatsApp modes**:
1. **On-Device WhatsApp Notification Bridge (Recommended, $0 forever, no card, no Meta review):**
   - Works with regular WhatsApp & WhatsApp Business on the seller's phone via Android's `NotificationListenerService`.
   - Enforces daily free-tier cap (default `35/day`, 80% warning), per-sender cap (`10/day`), 4-second burst cooldown, empty-catalogue suppression, and 2-minute duplicate order suppression.
2. **Optional Meta WhatsApp Cloud API Webhook (`/whatsapp-webhook`, $0 within 1,000 free conversations/month):**
   - Verifies Meta `GET` webhook challenges (`hub.verify_token`) and `POST` `X-Hub-Signature-256` HMAC-SHA256 signatures before running AI.
   - **Never sends paid template messages** (`type: "text"` only) and refuses replies outside Meta's **24-hour free customer-initiated service window**.
   - Tracks monthly usage against `FREE_MONTHLY_LIMIT = "1000"` with a warning flag at `FREE_WARN_THRESHOLD = "800"` and daily/per-sender anti-loop caps.

## Deploy on EndeavourOS (Free Tier, No Credit Card)

1. Install Node.js & npm (if not installed):
   ```bash
   sudo pacman -S nodejs npm
   ```
2. Log in to Cloudflare (free account, no card required for Workers Free):
   ```bash
   cd backend
   npx wrangler login
   ```
3. Set your Firebase Project ID in `wrangler.toml` (`FIREBASE_PROJECT_ID = "your-project-id"`) or as a secret:
   ```bash
   npx wrangler secret put FIREBASE_PROJECT_ID
   ```
4. Store your OpenRouter API key as a Cloudflare Worker secret (never in code or `wrangler.toml`):
   ```bash
   npx wrangler secret put OPENROUTER_API_KEY
   ```
5. *(Optional, only if enabling Cloud API Webhook)* Set your Meta WhatsApp Cloud API secrets on Cloudflare:
   ```bash
   npx wrangler secret put META_VERIFY_TOKEN
   npx wrangler secret put META_APP_SECRET
   npx wrangler secret put META_ACCESS_TOKEN
   npx wrangler secret put META_PHONE_NUMBER_ID
   ```
6. Deploy to Cloudflare Workers:
   ```bash
   npx wrangler deploy
   ```
   Copy the deployed `https://sakhisafe-worker.<your-subdomain>.workers.dev` URL into the root `.env` (`AI_PROXY_URL=...`) before building the APK, or enter it inside **Bot Setup -> Free AI Connection**.

## Changing Free Models Without Rebuilding the App
Edit `OPENROUTER_TEXT_MODELS` or `OPENROUTER_VISION_MODELS` in `wrangler.toml` (or in the Cloudflare Dashboard -> Worker -> Settings -> Variables) and run `npx wrangler deploy`.

## Local Testing (Dev-Only Fallback)
For local testing on your machine with `wrangler dev` when you want to bypass Firebase ID token verification on localhost/emulator (`10.0.2.2`):
1. Copy `.dev.vars.example` to `.dev.vars`:
   ```bash
   cp .dev.vars.example .dev.vars
   ```
2. Put your OpenRouter key in `.dev.vars` and ensure `DEV_ALLOW_UNAUTH_LOCAL=true` (this fallback ONLY activates on `localhost`, `127.0.0.1`, or `10.0.2.2` and is ignored in production).
3. Start the local Worker:
   ```bash
   npm run dev
   ```
4. Set `AI_PROXY_URL=http://10.0.2.2:8787` in the Android root `.env` (or `.env.example` default).
5. Run Worker tests anytime:
   ```bash
   npm test
   ```
