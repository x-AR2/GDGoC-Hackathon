import { getConfiguredAiProviders } from "../../backend/src/config.js";
import { getBridgeConfig, loadBridgeEnv, readPublicUrl } from "./config.js";
import { parseEncryptionKey } from "./crypto.js";
import { initializeBridgeFirebase } from "./firebaseAdmin.js";
import { createBridgeHttpServer } from "./server.js";
import { SessionManager } from "./sessionManager.js";

export { initializeBridgeFirebase };

function normalizeSyncedBridgeUrl(raw) {
  const trimmed = String(raw || "").trim().replace(/\/+$/, "");
  if (!trimmed) return "";
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== "https:") return "";
    return parsed.origin;
  } catch {
    return "";
  }
}

async function main() {
  loadBridgeEnv();
  const config = getBridgeConfig(process.env);
  const encryptionKey = parseEncryptionKey(config.sessionEncryptionKeyRaw);

  const configuredAiProviders = getConfiguredAiProviders(process.env);
  if (configuredAiProviders.length === 0) {
    throw new Error(
      "At least one AI provider key (OPENROUTER_API_KEY, GEMINI_API_KEY, GROQ_API_KEY, CEREBRAS_API_KEY, or MISTRAL_API_KEY) is required in bridge/.env to answer WhatsApp messages."
    );
  }
  console.log(
    `Configured AI providers (${configuredAiProviders.length}): ${configuredAiProviders
      .map((p) => {
        const count = (p.apiKeys || (p.apiKey ? [p.apiKey] : [])).length;
        return count > 1 ? `${p.name} (${count} keys)` : p.name;
      })
      .join(" -> ")}`
  );

  const hasStaticEnvPublicUrl = Boolean(readPublicUrl(process.env));
  const selectedProvider = String(process.env.PAYMENT_PROVIDER || "safepay").trim().toLowerCase();
  if (selectedProvider === "safepay" && !String(process.env.SAFEPAY_WEBHOOK_SECRET || "").trim()) {
    console.warn(
      "WARNING: SAFEPAY_WEBHOOK_SECRET is empty; verified browser return URLs will be accepted as a fallback for Safepay."
    );
  }

  const { auth, db, messaging, projectId } = initializeBridgeFirebase(config);

  let stopBridgeConfigWatcher = null;
  if (!hasStaticEnvPublicUrl) {
    console.log(
      "PUBLIC_URL not set in .env; watching Firestore bridge_config/current for active tunnel URL."
    );
    stopBridgeConfigWatcher = db
      .collection("bridge_config")
      .doc("current")
      .onSnapshot(
        (snap) => {
          if (!snap.exists) return;
          const nextUrl = normalizeSyncedBridgeUrl(snap.data()?.url);
          if (nextUrl && process.env.PUBLIC_URL !== nextUrl) {
            process.env.PUBLIC_URL = nextUrl;
            console.log(`Active PUBLIC_URL synced from Firestore bridge_config/current: ${nextUrl}`);
          }
        },
        (err) => {
          console.warn(
            `[bridge_config] Firestore bridge_config/current watcher error: ${err?.message || err}`
          );
        }
      );
  }

  const sessionManager = new SessionManager({
    db,
    encryptionKey,
    config,
    env: process.env,
    sendFcmFn: config.fcmProbeEnabled ? (msg) => messaging.send(msg) : null,
  });

  const server = createBridgeHttpServer({
    sessionManager,
    verifyIdTokenFn: (token) => auth.verifyIdToken(token, false),
    db,
    env: process.env,
    rateLimitMaxPerMin: config.apiRateLimitPerMin,
    payRateLimitMaxPerMin: config.payRateLimitPerMin,
  });

  server.requestTimeout = 35_000;
  server.headersTimeout = 15_000;

  await new Promise((resolve, reject) => {
    server.once("error", reject);
    server.listen(config.port, config.host, () => {
      server.off("error", reject);
      resolve();
    });
  });

  process.on("unhandledRejection", (reason) => {
    console.error(
      `[bridge] Unhandled rejection: ${reason?.stack || reason?.message || String(reason)}`
    );
  });

  process.on("uncaughtException", (err) => {
    console.error(
      `[bridge] Uncaught exception: ${err?.stack || err?.message || String(err)}`
    );
  });

  console.log(
    `SakhiSafe WhatsApp bridge listening on http://${config.host}:${config.port} (project=${projectId}, db=${config.firestoreDatabaseId})`
  );

  sessionManager.prewarmBaileysVersion();

  sessionManager
    .startAllStoredSessions()
    .then((count) => {
      console.log(`Startup session restore scheduled for ${count} stored seller session(s).`);
    })
    .catch((err) => {
      console.error(`Startup session restore error: ${err?.message || err}`);
    });

  const reaperInterval = setInterval(() => {
    sessionManager.reapStaleSessions().catch((err) => {
      console.error(`[reaper] Periodic stale session reap failed: ${err?.message || err}`);
    });
  }, 6 * 60 * 60 * 1000);
  reaperInterval.unref();

  setTimeout(() => {
    sessionManager.reapStaleSessions().catch((err) => {
      console.error(`[reaper] Initial stale session reap failed: ${err?.message || err}`);
    });
  }, 60_000).unref();

  const handleSignal = async (sig) => {
    console.log(`Received ${sig}, shutting down WhatsApp bridge cleanly...`);
    clearInterval(reaperInterval);
    if (typeof stopBridgeConfigWatcher === "function") {
      try {
        stopBridgeConfigWatcher();
      } catch {
        // Ignore cleanup errors
      }
      stopBridgeConfigWatcher = null;
    }
    await sessionManager.shutdown();
    server.close(() => process.exit(0));
    setTimeout(() => process.exit(0), 5000).unref();
  };

  process.on("message", (msg) => {
    if (msg?.type === "public_url" && typeof msg.url === "string" && msg.url.startsWith("https://")) {
      process.env.PUBLIC_URL = msg.url;
      console.log(`Active public checkout URL synced from tunnel: ${msg.url}`);
    }
  });

  process.on("SIGINT", () => handleSignal("SIGINT"));
  process.on("SIGTERM", () => handleSignal("SIGTERM"));
}

main().catch((err) => {
  console.error(`Bridge startup failed: ${err?.message || err}`);
  process.exit(1);
});
