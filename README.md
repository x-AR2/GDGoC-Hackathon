<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="96" height="96" alt="Seller Shield Logo" />

# Seller Shield

**Your friendly WhatsApp shop assistant and payment scam shield for small Women-led businesses.**

[![Download APK](https://img.shields.io/badge/Download%20APK-V1.0-C2185B?style=for-the-badge&logo=android&logoColor=white)](https://github.com/x-AR2/GDGoC-Hackathon/releases)
[![Android App](https://img.shields.io/badge/Android-App-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/x-AR2/GDGoC-Hackathon/releases)
[![Free Tier](https://img.shields.io/badge/Free%20Tier-Ready-157A4F?style=for-the-badge)](#tech-stack)

<br />

<p>
  <img src="https://img.shields.io/badge/Android-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android" />
  <img src="https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/Material%203-757575?style=for-the-badge&logo=materialdesign&logoColor=white" alt="Material 3" />
  <img src="https://img.shields.io/badge/Gradle-02303A?style=for-the-badge&logo=gradle&logoColor=white" alt="Gradle" />
  <img src="https://img.shields.io/badge/Firebase-DD2C00?style=for-the-badge&logo=firebase&logoColor=white" alt="Firebase" />
  <img src="https://img.shields.io/badge/Google%20Cloud-4285F4?style=for-the-badge&logo=googlecloud&logoColor=white" alt="Google Cloud Firestore" />
  <img src="https://img.shields.io/badge/Cloudflare%20Workers-F38020?style=for-the-badge&logo=cloudflareworkers&logoColor=white" alt="Cloudflare Workers" />
  <img src="https://img.shields.io/badge/Cloudflare%20Tunnel-F38020?style=for-the-badge&logo=cloudflare&logoColor=white" alt="Cloudflare Tunnel" />
  <img src="https://img.shields.io/badge/Node.js-339933?style=for-the-badge&logo=nodedotjs&logoColor=white" alt="Node.js" />
  <img src="https://img.shields.io/badge/JavaScript-F7DF1E?style=for-the-badge&logo=javascript&logoColor=black" alt="JavaScript" />
  <img src="https://img.shields.io/badge/WhatsApp%20Bridge-25D366?style=for-the-badge&logo=whatsapp&logoColor=white" alt="WhatsApp" />
  <img src="https://img.shields.io/badge/Groq%20Qwen-F55036?style=for-the-badge&logo=groq&logoColor=white" alt="Groq" />
  <img src="https://img.shields.io/badge/Google%20Gemini-8E75B2?style=for-the-badge&logo=googlegemini&logoColor=white" alt="Gemini" />
  <img src="https://img.shields.io/badge/OpenRouter-6366F1?style=for-the-badge&logo=openai&logoColor=white" alt="OpenRouter" />
  <img src="https://img.shields.io/badge/Safepay%20Checkout-0F766E?style=for-the-badge&logo=contactlesspayment&logoColor=white" alt="Safepay" />
  <img src="https://img.shields.io/badge/Docker-2496ED?style=for-the-badge&logo=docker&logoColor=white" alt="Docker" />
  <img src="https://img.shields.io/badge/GitHub%20Actions-2088FF?style=for-the-badge&logo=githubactions&logoColor=white" alt="GitHub Actions" />
</p>

</div>

---

## Welcome! Why Seller Shield Exists

Running an online shop on WhatsApp, Instagram, or Facebook in Pakistan takes real heart and hustle. Yet everyday sellers still lose time and money to two frustrating problems:

1. **Payment Proof Scams:** Buyers sometimes send edited EasyPaisa, JazzCash, or bank transfer screenshots, fake SMS messages from personal phone numbers, or reused Transaction IDs (`TID`) hoping a busy seller ships before noticing.
2. **Order & Chat Overload:** Manually replying to hundreds of `"price?"` DMs, calculating totals, reminding buyers to pay, and matching wallet notifications to the right order gets exhausting fast.

**Seller Shield** solves both in one friendly Android app: it automates polite WhatsApp customer conversations in Urdu, English, and Roman Urdu, generates locked checkout links and QR codes, verifies real wallet/SMS and Safepay gateway payments automatically, and notifies you the moment money is genuinely confirmed.

---

## How It Works

1. **Buyer Messages on WhatsApp:** A customer writes naturally in Urdu, English, or Roman Urdu, and the AI automatically picks up their language and follows your custom seller bot rules.
2. **Smart Order Booking:** The AI assistant checks your live product catalogue, quotes exact PKR prices, answers questions warmly, and books the order only when the buyer confirms.
3. **Locked Payment Portal & QR:** Seller Shield immediately sends a scannable payment QR image and a secure checkout link tied strictly to the exact order amount.
4. **Two Smooth Ways for Buyers to Pay:**
   - **Direct Transfer & TID Verification:** Buyer pays via EasyPaisa, JazzCash, SadaPay, NayaPay, or bank transfer and pastes their official SMS or Transaction ID on the portal, while the Android Notification & SMS Watcher also listens for real incoming alerts.
   - **Safepay Card / Wallet Demo & Checkout:** Buyer pays directly through the Safepay Gateway or tests the built-in Demo Card / Mobile Wallet simulator.
5. **Instant Confirmation & Alert:** Once verified and matched, duplicate TIDs and fake personal-number SMS alerts are blocked, the order marks **PAID**, the buyer gets a confirmation on WhatsApp, and you receive an instant **"Payment Confirmed of Rs. ..."** notification on your phone.

---

## Tech Stack

| Layer | Technologies Used | Purpose |
| --- | --- | --- |
| **Android App** | Kotlin, Jetpack Compose (Material 3), Gradle, OkHttp | Seller dashboard, payment watcher, notification & SMS listener, receipt scanner, Bot Setup |
| **Cloud Backend** | Firebase Authentication, Cloud Firestore, Firebase Cloud Messaging (FCM) | Google Sign-In, real-time orders/catalogue sync, encrypted session storage, push alerts |
| **AI & Edge Proxy** | Cloudflare Workers, Groq (`qwen/qwen3.8-27b`), Gemini, OpenRouter | Low-latency multi-provider AI fallback chain for WhatsApp replies, receipt OCR, and SMS verification |
| **WhatsApp Bridge** | Node.js, JavaScript, Baileys (`@whiskeysockets/baileys`), Cloudflare Tunnel | Linked-Devices WhatsApp automation, interactive language & cart memory, hosted buyer `/pay` portal |
| **Payments** | Safepay Sandbox & Demo Card/Wallet Simulator, EasyPaisa / JazzCash / Raast Parsers | Hosted card/wallet checkout UI, webhook/tracker signature verification, TID replay protection |
| **DevOps & Hosting** | GitHub Actions, Docker | Automated APK builds & tagged releases, containerized WhatsApp bridge deployment |

---

## Quick Start & Installation

### 1. Install the Android App (GitHub Releases)

1. Head over to the **[Releases](https://github.com/x-AR2/GDGoC-Hackathon/releases)** page on GitHub.
2. Download the latest APK asset (`*-release-*.apk` or `*-debug-*.apk`) on your Android phone.
3. Allow installation from your browser/file manager if Android asks, and open **Seller Shield**.
4. Sign in with Google, then grant **Notification Access** (and optional **SMS Access**) under **Payments -> Privacy / Keep Running** so Seller Shield can automatically match incoming wallet alerts.

> **Android 13+ Tip:** If Notification Access looks greyed out for a sideloaded APK, open **App Info -> Three-dot menu -> Allow restricted settings**, then switch **Seller Shield** ON.

---

### 2. Firebase & Cloudflare Setup

- **Firebase:** Powers Google Sign-In, real-time Firestore collections (`orders`, `catalogue`, `shop_profile`, encrypted `bridge_sessions`), and live tunnel discovery (`bridge_config/current`). Configure your Firebase Project ID in [wrangler.toml](backend/wrangler.toml) and place your service account key outside the repository for the Node bridge (`bridge/.env`).
- **Cloudflare Worker (`backend/`):** Acts as the authenticated edge proxy (`/ai`) sitting in front of Groq, OpenRouter, and Gemini so API keys never ship inside the APK. Deploy it anytime with `npx wrangler deploy` from `backend/` and set secrets via `npx wrangler secret put`.
- **WhatsApp Bridge (`bridge/`):** Connects your shop WhatsApp number and runs a free **Cloudflare Quick Tunnel** (`./tunnel.sh` on Linux/macOS or `tunnel.bat` on Windows from the repo root, or `npm run dev:all` inside `bridge/`) that automatically publishes its live HTTPS URL to Firestore for seamless pairing via QR code or pairing code.

---

### 3. Demo Payment Integration (Safepay Sandbox)

Want to try the complete checkout experience without spending real money?

1. Open **Bot Setup** and add your shop name, payout wallet number, and at least one product.
2. Create an order manually or chat with the WhatsApp bot until you receive a payment link.
3. Open the link in your browser and choose **Launch Safepay Demo Card / Wallet UI**.
4. Complete the simulated Visa/Mastercard or Mobile Wallet test flow using the pre-filled demo credentials and test OTP **`123456`**.
5. Watch the order flip to **PAID** automatically on your phone, trigger a **"Payment Confirmed"** notification, and message the buyer on WhatsApp!

---

## Important Note: Role of the Tunnel (`tunnel.sh` / `tunnel.bat`)

> [!CAUTION]
> Seller Shield's automated WhatsApp bot and buyer `/pay` checkout portal depend on the **WhatsApp Bridge + Cloudflare Quick Tunnel** staying online.
>
> - **What the tunnel does:** Running `./tunnel.sh` (Linux/macOS) or `tunnel.bat` (Windows) from the repo root starts the local Node.js WhatsApp Bridge (`bridge/`), opens a free HTTPS **Cloudflare Quick Tunnel** (`https://*.trycloudflare.com`) to your machine, copies the URL to your clipboard, and automatically publishes it to Firestore (`bridge_config/current`) so the Android app discovers it without manual copy-paste.
> - **Why it is important:**
>   - **Zero paid hosting or Meta API fees:** The tunnel exposes your local bridge securely over HTTPS so you do not need a cloud VPS or paid WhatsApp Business API account.
>   - **Enables phone-to-bridge pairing:** The Android app calls the tunnel URL to generate WhatsApp QR / 8-character pairing codes, check bridge health/status, and manage sessions.
>   - **Hosts live buyer `/pay` checkout links:** Every WhatsApp order generates a `/pay/<token>` checkout link and QR code backed by this tunnel URL so buyers can open the payment portal, complete Safepay/demo checkout, or submit transfer proof from any phone.
> - **Disclaimer & practical tips:**
>   - **Keep your machine online:** Automated WhatsApp replies, `/pay` checkout links, and online payment verification only work while your computer is powered on, connected to the internet, and both the bridge and tunnel are running.
>   - **Dynamic quick-tunnel URLs:** Free `trycloudflare.com` quick tunnels assign a new URL each time you restart the tunnel. Re-running `./tunnel.sh` or `tunnel.bat` updates Firestore automatically for future links, while links sent under an older stopped tunnel URL will stop loading once that tunnel closes.
>   - **Use a spare business number:** The bridge connects via unofficial WhatsApp Web Linked Devices (`@whiskeysockets/baileys`). Always use a dedicated or spare business WhatsApp number rather than a critical personal number.

---

<div align="center">
Made with care for everyday sellers. Check out <a href="backend/README.md">backend/README.md</a> and <a href="bridge/README.md">bridge/README.md</a> if you want to customize self-hosting!
</div>
