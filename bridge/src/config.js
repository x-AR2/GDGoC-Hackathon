import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const DEFAULT_DATABASE_ID = "ai-studio-android-sakhisaf-25e35b2a-b457-46f9-a8a2-91d019b84431";

export function loadDotEnvFile(envFilePath) {
  if (!envFilePath || !fs.existsSync(envFilePath)) return false;
  const content = fs.readFileSync(envFilePath, "utf8");
  for (const rawLine of content.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith("#")) continue;
    const eqIndex = line.indexOf("=");
    if (eqIndex <= 0) continue;
    const key = line.slice(0, eqIndex).trim();
    let value = line.slice(eqIndex + 1).trim();
    if (
      (value.startsWith('"') && value.endsWith('"')) ||
      (value.startsWith("'") && value.endsWith("'"))
    ) {
      value = value.slice(1, -1);
    }
    if (process.env[key] === undefined) {
      process.env[key] = value;
    }
  }
  return true;
}

export function loadBridgeEnv() {
  const __dirname = path.dirname(fileURLToPath(import.meta.url));
  const bridgeRoot = path.resolve(__dirname, "..");
  loadDotEnvFile(path.join(bridgeRoot, ".env"));
  // Fallback to repo root .env without overriding already-set variables.
  loadDotEnvFile(path.resolve(bridgeRoot, "..", ".env"));
}

/**
 * Reads PUBLIC_URL dynamically from env at call time (never cached across restarts).
 */
export function readPublicUrl(env = process.env) {
  const raw = String(env?.PUBLIC_URL || "").trim().replace(/\/+$/, "");
  if (!raw) return "";
  try {
    const parsed = new URL(raw);
    if (parsed.protocol === "http:" || parsed.protocol === "https:") {
      return raw;
    }
  } catch {
    // Invalid URL returns empty string
  }
  return "";
}

function clampInt(raw, fallback, min, max) {
  const parsed = Number.parseInt(String(raw ?? ""), 10);
  if (!Number.isFinite(parsed)) return fallback;
  return Math.min(Math.max(parsed, min), max);
}

export function getBridgeConfig(env = process.env) {
  const port = clampInt(env.PORT, 3000, 1, 65535);
  const host = String(env.HOST || "0.0.0.0").trim() || "0.0.0.0";
  const delayMinMs = clampInt(env.WA_REPLY_DELAY_MIN_MS, 300, 0, 30000);
  const delayMaxMs = Math.max(delayMinMs, clampInt(env.WA_REPLY_DELAY_MAX_MS, 900, 0, 60000));

  const sessionTtlDays = clampInt(env.WA_SESSION_TTL_DAYS, 7, 1, 90);
  const sessionTtlMs = clampInt(
    env.WA_SESSION_TTL_MS,
    sessionTtlDays * 86_400_000,
    60_000,
    90 * 86_400_000
  );

  return {
    port,
    host,
    firebaseProjectId: String(env.FIREBASE_PROJECT_ID || "").trim(),
    firestoreDatabaseId:
      String(env.FIRESTORE_DATABASE_ID || DEFAULT_DATABASE_ID).trim() || DEFAULT_DATABASE_ID,
    firebaseServiceAccountPath: String(
      env.FIREBASE_SERVICE_ACCOUNT_PATH || env.GOOGLE_APPLICATION_CREDENTIALS || ""
    ).trim(),
    firebaseServiceAccountJson: String(env.FIREBASE_SERVICE_ACCOUNT_JSON || "").trim(),
    sessionEncryptionKeyRaw: String(env.SESSION_ENCRYPTION_KEY || "").trim(),
    openRouterApiKey: String(env.OPENROUTER_API_KEY || "").trim(),
    openRouterTextModels: String(env.OPENROUTER_TEXT_MODELS || "").trim(),
    dailyCap: clampInt(env.WA_DAILY_CAP, 500, 1, 5000),
    repliesPerMinCap: clampInt(env.WA_REPLIES_PER_MIN, 25, 1, 120),
    customerHourlyCap: clampInt(env.WA_CUSTOMER_HOURLY_CAP, 50, 1, 500),
    delayMinMs,
    delayMaxMs,
    customerMemoryTtlMs: clampInt(env.WA_CUSTOMER_MEMORY_TTL_MS, 15 * 60 * 1000, 60_000, 3_600_000),
    profileRefreshMs: clampInt(env.WA_PROFILE_REFRESH_MS, 5 * 60 * 1000, 30_000, 3_600_000),
    apiRateLimitPerMin: clampInt(env.BRIDGE_API_RATE_LIMIT_PER_MIN, 120, 5, 300),
    payRateLimitPerMin: clampInt(env.PAY_RATE_LIMIT_PER_MIN, 60, 5, 300),
    sessionTtlDays,
    sessionTtlMs,
    fcmProbeEnabled: String(env.FCM_PROBE_ENABLED || "true").trim().toLowerCase() !== "false",
    cronSecret: String(env.BRIDGE_CRON_SECRET || "").trim(),
  };
}
