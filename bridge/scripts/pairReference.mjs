import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import makeWASocket, {
  Browsers,
  DisconnectReason,
  makeCacheableSignalKeyStore,
  useMultiFileAuthState,
} from "@whiskeysockets/baileys";
import pino from "pino";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const AUTH_REF_DIR = path.resolve(__dirname, "..", "auth-ref");
const FALLBACK_VERSION = [2, 3000, 1056633114];
const WHATSAPP_SW_URL = "https://web.whatsapp.com/sw.js";

const logger = pino({ level: process.env.BAILEYS_LOG_LEVEL || "warn" });

function maskJidLast4(rawJid) {
  const digits = String(rawJid || "").split("@")[0].split(":")[0].replace(/\D+/g, "");
  return digits.length >= 4 ? `***${digits.slice(-4)}` : "***";
}

async function resolveWhatsAppVersion() {
  try {
    const res = await fetch(WHATSAPP_SW_URL, {
      method: "GET",
      headers: { "User-Agent": "Mozilla/5.0" },
      signal: AbortSignal.timeout(5000),
    });
    if (!res.ok) {
      console.warn(`[pairReference] sw.js lookup failed: HTTP ${res.status} ${res.statusText}`);
      return { version: [...FALLBACK_VERSION], source: "fallback" };
    }
    const body = await res.text();
    const match = body.match(/client_revision[^0-9]*([0-9]+)/);
    const rev = match ? Number.parseInt(match[1], 10) : NaN;
    if (Number.isSafeInteger(rev) && rev > 1_000_000_000 && rev >= FALLBACK_VERSION[2]) {
      return { version: [2, 3000, rev], source: "sw.js" };
    }
    console.warn(`[pairReference] sw.js lookup rejected revision=${rev}; using fallback.`);
  } catch (err) {
    const code = err?.cause?.code || err?.code || "";
    console.warn(
      `[pairReference] sw.js lookup error: ${err?.message || err}${code ? ` [code=${code}]` : ""}`
    );
  }
  return { version: [...FALLBACK_VERSION], source: "fallback" };
}

async function tryLoadQrTerminal() {
  try {
    const mod = await import("qrcode-terminal");
    return mod.default || mod;
  } catch {
    return null;
  }
}

let activeSock = null;
let shuttingDown = false;
let qrTerminalPromise = null;

function cleanupActiveSocket() {
  if (!activeSock) return;
  try {
    activeSock.ev.removeAllListeners();
    activeSock.ws?.close?.();
    activeSock.end?.(undefined);
  } catch {
    // Ignore teardown errors
  }
  activeSock = null;
}

async function start() {
  if (shuttingDown) return;
  cleanupActiveSocket();

  fs.mkdirSync(AUTH_REF_DIR, { recursive: true, mode: 0o700 });
  try {
    fs.chmodSync(AUTH_REF_DIR, 0o700);
  } catch {
    // Ignore chmod errors on non-POSIX filesystems
  }

  const credsPresent = fs.existsSync(path.join(AUTH_REF_DIR, "creds.json"));
  const { state, saveCreds } = await useMultiFileAuthState(AUTH_REF_DIR);
  const { version, source } = await resolveWhatsAppVersion();

  let hadMe = Boolean(state?.creds?.me?.id);
  console.log(
    `[pairReference] auth_state: creds_present=${credsPresent ? "yes" : "no"} me=${hadMe ? "yes" : "no"} source=disk`
  );
  console.log(
    `[pairReference] Connecting with WhatsApp version ${version.join(".")} (source=${source})`
  );

  const sock = makeWASocket({
    version,
    auth: {
      creds: state.creds,
      keys: makeCacheableSignalKeyStore(state.keys, logger),
    },
    browser: Browsers.macOS("Desktop"),
    logger,
  });
  activeSock = sock;

  let saveQueue = Promise.resolve();
  sock.ev.on("creds.update", () => {
    if (activeSock !== sock) return;
    const meId = state?.creds?.me?.id || "";
    if (meId && !hadMe) {
      hadMe = true;
      console.log(`[pairReference] pairing_success: paired as ${maskJidLast4(meId)}`);
    }
    saveQueue = saveQueue
      .catch(() => {})
      .then(() => saveCreds())
      .catch((err) => {
        console.error(`[pairReference] saveCreds failed: ${err?.message || err}`);
      });
  });

  sock.ev.on("connection.update", async (update) => {
    if (activeSock !== sock) return;
    const { connection, lastDisconnect, qr } = update || {};

    if (qr) {
      if (state?.creds?.me?.id) {
        console.error("[pairReference] ERROR qr_with_paired_creds: QR emitted while creds.me is set");
      } else {
        if (!qrTerminalPromise) {
          qrTerminalPromise = tryLoadQrTerminal();
        }
        const qrTerminal = await qrTerminalPromise;
        console.log("\n[pairReference] Scan this WhatsApp QR code:");
        if (qrTerminal && typeof qrTerminal.generate === "function") {
          qrTerminal.generate(qr, { small: true });
        } else {
          console.log(qr);
        }
      }
    }

    if (connection === "open") {
      const meId = sock.user?.id || state?.creds?.me?.id || "";
      console.log(`[pairReference] WhatsApp connected as ${maskJidLast4(meId)}`);
    }

    if (connection === "close") {
      cleanupActiveSocket();
      await saveQueue.catch(() => {});
      if (shuttingDown) return;

      const err = lastDisconnect?.error;
      const statusCode = Number(err?.output?.statusCode ?? err?.data?.statusCode ?? err?.statusCode ?? 0);
      const message = String(err?.message || "").toLowerCase();

      if (statusCode === DisconnectReason.restartRequired || statusCode === 515) {
        console.log("[pairReference] restart_after_pairing: closed 515 -> restarting immediately");
        await start();
        return;
      }

      if (
        statusCode === DisconnectReason.loggedOut ||
        statusCode === 401 ||
        message.includes("device_removed")
      ) {
        fs.rmSync(AUTH_REF_DIR, { recursive: true, force: true });
        console.warn("[pairReference] creds_deleted (reason=logged_out_401)");
        process.exit(1);
      }

      if (statusCode === DisconnectReason.connectionReplaced || statusCode === 440) {
        console.error("[pairReference] another instance is using this session (440). Stopping.");
        process.exit(1);
      }

      console.warn(`[pairReference] Connection closed (status=${statusCode}). Reconnecting in 2000ms...`);
      setTimeout(() => {
        start().catch((startErr) => {
          console.error(`[pairReference] Reconnect failed: ${startErr?.message || startErr}`);
        });
      }, 2000);
    }
  });
}

process.on("SIGINT", () => {
  shuttingDown = true;
  cleanupActiveSocket();
  process.exit(0);
});

process.on("SIGTERM", () => {
  shuttingDown = true;
  cleanupActiveSocket();
  process.exit(0);
});

start().catch((err) => {
  console.error(`[pairReference] Fatal error: ${err?.message || err}`);
  process.exit(1);
});
