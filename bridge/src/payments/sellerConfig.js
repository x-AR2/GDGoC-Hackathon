import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
export const DEFAULT_DATA_ROOT_DIR = path.resolve(__dirname, "..", "..", "data");
const SAFE_UID_PATTERN = /^[A-Za-z0-9_.-]{1,128}$/;

function maskSecretPrefix(val) {
  const raw = String(val || "").trim();
  if (!raw) return "";
  if (raw.length <= 8) return `${raw.slice(0, 2)}****`;
  return `${raw.slice(0, 6)}...${raw.slice(-4)}`;
}

function resolveSellerPaymentConfigPath(uid, dataRootDir = DEFAULT_DATA_ROOT_DIR) {
  const cleanUid = String(uid || "").trim();
  if (!cleanUid || cleanUid === "." || cleanUid === ".." || !SAFE_UID_PATTERN.test(cleanUid)) {
    throw new Error("Invalid seller uid for payment configuration.");
  }
  const resolvedRoot = path.resolve(dataRootDir || DEFAULT_DATA_ROOT_DIR);
  const sellerDir = path.resolve(resolvedRoot, cleanUid);
  if (!sellerDir.startsWith(`${resolvedRoot}${path.sep}`)) {
    throw new Error("Resolved payment config directory escapes data root.");
  }
  return { resolvedRoot, sellerDir, filePath: path.join(sellerDir, "payment-config.json") };
}

export function loadSellerPaymentConfig(uid, dataRootDir = DEFAULT_DATA_ROOT_DIR) {
  try {
    const { filePath } = resolveSellerPaymentConfigPath(uid, dataRootDir);
    if (!fs.existsSync(filePath)) return {};
    const parsed = JSON.parse(fs.readFileSync(filePath, "utf8"));
    return parsed && typeof parsed === "object" ? parsed : {};
  } catch {
    return {};
  }
}

export function saveSellerPaymentConfig(uid, updates = {}, dataRootDir = DEFAULT_DATA_ROOT_DIR) {
  const { resolvedRoot, sellerDir, filePath } = resolveSellerPaymentConfigPath(uid, dataRootDir);
  fs.mkdirSync(resolvedRoot, { recursive: true, mode: 0o700 });
  fs.mkdirSync(sellerDir, { recursive: true, mode: 0o700 });

  const prev = loadSellerPaymentConfig(uid, dataRootDir);
  const next = { ...prev };

  if (typeof updates.safepayPublicKey === "string") {
    next.safepayPublicKey = updates.safepayPublicKey.trim().slice(0, 200);
  }
  if (typeof updates.safepaySecret === "string") {
    // Allow blank to clear, keep existing when omitted/undefined
    next.safepaySecret = updates.safepaySecret.trim().slice(0, 200);
  }
  if (typeof updates.safepayWebhookSecret === "string") {
    next.safepayWebhookSecret = updates.safepayWebhookSecret.trim().slice(0, 200);
  }
  if (typeof updates.safepayEnv === "string") {
    const cleanEnv = updates.safepayEnv.trim().toLowerCase();
    next.safepayEnv = cleanEnv === "production" || cleanEnv === "live" ? "production" : "sandbox";
  }
  if (typeof updates.demoEnabled === "boolean") {
    next.demoEnabled = updates.demoEnabled;
  }
  if (typeof updates.paymentProvider === "string") {
    const prov = updates.paymentProvider.trim().toLowerCase();
    if (prov === "safepay" || prov === "mock" || prov === "") {
      next.paymentProvider = prov;
    }
  }
  next.updatedAt = new Date().toISOString();

  const tmpPath = `${filePath}.${process.pid}.${Date.now()}.tmp`;
  fs.writeFileSync(tmpPath, JSON.stringify(next, null, 2), { mode: 0o600 });
  fs.renameSync(tmpPath, filePath);
  return next;
}

/**
 * Merges server baseEnv with per-seller Safepay/demo overrides (per-seller takes precedence when non-empty).
 */
export function buildEffectivePaymentEnv(baseEnv = process.env, uid = "", dataRootDir = DEFAULT_DATA_ROOT_DIR) {
  const sellerCfg = uid ? loadSellerPaymentConfig(uid, dataRootDir) : {};
  const merged = { ...(baseEnv || {}) };
  if (sellerCfg.paymentProvider) {
    merged.PAYMENT_PROVIDER = sellerCfg.paymentProvider;
  }
  if (sellerCfg.safepayPublicKey) {
    merged.SAFEPAY_PUBLIC_KEY = sellerCfg.safepayPublicKey;
  }
  if (sellerCfg.safepaySecret) {
    merged.SAFEPAY_SECRET = sellerCfg.safepaySecret;
  }
  if (sellerCfg.safepayWebhookSecret) {
    merged.SAFEPAY_WEBHOOK_SECRET = sellerCfg.safepayWebhookSecret;
  }
  if (sellerCfg.safepayEnv) {
    merged.SAFEPAY_ENV = sellerCfg.safepayEnv;
  }
  if (typeof sellerCfg.demoEnabled === "boolean") {
    merged.SAFEPAY_DEMO_ENABLED = sellerCfg.demoEnabled ? "true" : "false";
  }
  return merged;
}

export function buildPublicPaymentStatusView(effectiveEnv = {}, aiProviders = []) {
  const pubKey = String(effectiveEnv.SAFEPAY_PUBLIC_KEY || effectiveEnv.SAFEPAY_API_KEY || "").trim();
  const secret = String(effectiveEnv.SAFEPAY_SECRET || effectiveEnv.SAFEPAY_SECRET_KEY || "").trim();
  const webhookSecret = String(effectiveEnv.SAFEPAY_WEBHOOK_SECRET || "").trim();
  const safepayEnv =
    String(effectiveEnv.SAFEPAY_ENV || "sandbox").trim().toLowerCase() === "production"
      ? "production"
      : "sandbox";
  const demoEnabled =
    safepayEnv !== "production" &&
    String(effectiveEnv.SAFEPAY_DEMO_ENABLED ?? "true").trim().toLowerCase() !== "false";

  let activeMode = "manual";
  if (pubKey) {
    activeMode = safepayEnv === "production" ? "safepay_production" : "safepay_sandbox";
  } else if (demoEnabled) {
    activeMode = "demo_sandbox";
  }

  return {
    activeMode,
    safepayEnv,
    demoEnabled,
    hasSafepayPublicKey: Boolean(pubKey),
    safepayPublicKeyMasked: maskSecretPrefix(pubKey),
    hasSafepaySecret: Boolean(secret),
    hasWebhookSecret: Boolean(webhookSecret),
    aiProviders: aiProviders.map((p) => p.name),
  };
}
