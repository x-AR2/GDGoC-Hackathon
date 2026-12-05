import { isDemoCheckoutEnabled } from "./demo.js";
import { createMockJazzCashProvider } from "./mock.js";
import { createSafepayProvider } from "./safepay.js";

/**
 * Returns true when the selected online checkout provider has its required config present.
 */
export function hasConfiguredOnlinePayment(env = process.env) {
  const selected = String(env?.PAYMENT_PROVIDER || "safepay").trim().toLowerCase() || "safepay";
  if (selected === "safepay") {
    return Boolean(
      String(env?.SAFEPAY_PUBLIC_KEY || env?.SAFEPAY_API_KEY || "").trim()
    );
  }
  if (selected === "mock") {
    return Boolean(
      String(env?.JC_URL || "").trim() &&
        String(env?.JC_MERCHANT_ID || "").trim() &&
        String(env?.JC_PASSWORD || "").trim() &&
        String(env?.JC_SALT || "").trim()
    );
  }
  return false;
}

export function getEffectivePaymentMode(env = process.env) {
  const selected = String(env?.PAYMENT_PROVIDER || "safepay").trim().toLowerCase() || "safepay";
  if (selected === "mock" && hasConfiguredOnlinePayment(env)) {
    return "mock";
  }
  if (selected === "safepay" && hasConfiguredOnlinePayment(env)) {
    const safepayEnv = String(env?.SAFEPAY_ENV || "sandbox").trim().toLowerCase();
    return safepayEnv === "production" || safepayEnv === "live"
      ? "safepay_production"
      : "safepay_sandbox";
  }
  if (isDemoCheckoutEnabled(env)) {
    return "demo_sandbox";
  }
  return "manual";
}

/**
 * Selects the configured payment provider adapter via env.PAYMENT_PROVIDER (defaults to safepay).
 */
export function getPaymentProvider(env = process.env, deps = {}) {
  const selected = String(env?.PAYMENT_PROVIDER || "safepay").trim().toLowerCase() || "safepay";
  if (selected === "safepay") {
    return createSafepayProvider(env, deps);
  }
  if (selected === "mock") {
    return createMockJazzCashProvider(env, deps);
  }
  throw new Error(`Unsupported PAYMENT_PROVIDER '${selected}'. Use 'safepay' or 'mock'.`);
}
