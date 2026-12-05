import crypto from "node:crypto";
import { timingSafeHexEqual } from "./safepay.js";

const EPHEMERAL_DEMO_HMAC_SECRET = crypto.randomBytes(32).toString("hex");

function resolveDemoHmacSecret(env = {}) {
  const configured = String(env?.SAFEPAY_DEMO_SECRET || env?.SESSION_ENCRYPTION_KEY || "").trim();
  return configured || EPHEMERAL_DEMO_HMAC_SECRET;
}

export function isDemoCheckoutEnabled(env = {}) {
  const safepayEnv = String(env?.SAFEPAY_ENV || "sandbox").trim().toLowerCase();
  if (safepayEnv === "production" || safepayEnv === "live") {
    return false;
  }
  const flag = String(env?.SAFEPAY_DEMO_ENABLED ?? "true").trim().toLowerCase();
  return flag !== "false" && flag !== "0" && flag !== "off";
}

export function signDemoTracker({ payToken, tracker, amountPkr, orderId, env = {} }) {
  const payload = `${String(payToken || "")}|${String(tracker || "")}|${Math.round(Number(amountPkr) || 0)}|${String(orderId || "")}`;
  return crypto
    .createHmac("sha256", resolveDemoHmacSecret(env))
    .update(payload, "utf8")
    .digest("hex");
}

export function verifyDemoSessionToken({ payToken, tracker, amountPkr, orderId, sig, env = {} }) {
  if (!payToken || !tracker || !sig) return false;
  const expected = signDemoTracker({ payToken, tracker, amountPkr, orderId, env });
  return timingSafeHexEqual(sig, expected);
}

/**
 * Creates a cryptographically signed Safepay Demo Sandbox checkout session
 * when live/sandbox Safepay keys are not configured on non-production servers.
 */
export function createDemoCheckoutSession(order, { publicUrl, env = {} } = {}) {
  const basePublic = String(publicUrl || "").trim().replace(/\/+$/, "");
  const payToken = String(order?.payToken || "").trim();
  const amountPkr = Math.round(Number(order?.amount ?? order?.totalAmount ?? 0));
  if (!basePublic) {
    throw new Error("Public tunnel URL is not configured on the server.");
  }
  if (!payToken || amountPkr <= 0) {
    throw new Error("Order details are incomplete for demo checkout.");
  }

  const trackerToken = `track_demo_${crypto.randomBytes(10).toString("hex")}`;
  const sig = signDemoTracker({
    payToken,
    tracker: trackerToken,
    amountPkr,
    orderId: order.id || order.orderRef || "",
    env,
  });

  const params = new URLSearchParams({
    tracker: trackerToken,
    sig,
  });

  return {
    provider: "safepay-demo",
    trackerToken,
    sig,
    redirectUrl: `${basePublic}/pay/demo-checkout/${encodeURIComponent(payToken)}?${params.toString()}`,
  };
}
