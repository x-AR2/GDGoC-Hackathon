import crypto from "node:crypto";

const SAFEPAY_SANDBOX_BASE = "https://sandbox.api.getsafepay.com";
const SAFEPAY_PRODUCTION_BASE = "https://api.getsafepay.com";
const SAFEPAY_CHECKOUT_SANDBOX = "https://sandbox.api.getsafepay.com/checkout/pay";
const SAFEPAY_CHECKOUT_PRODUCTION = "https://getsafepay.com/checkout/pay";

export function resolveSafepayEnvironment(env = {}) {
  const raw = String(env?.SAFEPAY_ENV || "sandbox").trim().toLowerCase();
  if (raw === "production" || raw === "live") {
    return {
      envName: "production",
      apiBase: SAFEPAY_PRODUCTION_BASE,
      checkoutBase: SAFEPAY_CHECKOUT_PRODUCTION,
    };
  }
  return {
    envName: "sandbox",
    apiBase: SAFEPAY_SANDBOX_BASE,
    checkoutBase: SAFEPAY_CHECKOUT_SANDBOX,
  };
}

export function timingSafeHexEqual(receivedHex, expectedHex) {
  const actual = String(receivedHex || "").trim().toLowerCase();
  const expected = String(expectedHex || "").trim().toLowerCase();
  if (!actual || !expected || !/^[a-f0-9]+$/.test(actual) || !/^[a-f0-9]+$/.test(expected)) {
    return false;
  }
  const bufA = Buffer.from(actual, "utf8");
  const bufB = Buffer.from(expected, "utf8");
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

function sanitizeInitFailurePayload(payload) {
  if (!payload || typeof payload !== "object") return payload;
  const clone = structuredClone(payload);
  if (clone.data && typeof clone.data === "object" && "client" in clone.data) {
    delete clone.data.client;
  }
  if ("client" in clone) delete clone.client;
  return clone;
}

function extractRequestFields(request = {}) {
  const query = request.query && typeof request.query === "object" ? request.query : {};
  const body = request.body && typeof request.body === "object" ? request.body : {};
  return { ...query, ...body };
}

/**
 * Safepay adapter (/order/v1/init + /components + HMAC-SHA256 return + Reporter + HMAC-SHA512 webhook).
 * Supports both sandbox and production via env.SAFEPAY_ENV.
 */
export function createSafepayProvider(env = process.env, { fetchImpl = fetch, logger = console } = {}) {
  const readEnv = (key) => String(env?.[key] || "").trim();
  const readPublicKey = () => readEnv("SAFEPAY_PUBLIC_KEY") || readEnv("SAFEPAY_API_KEY");
  const readSecretKey = () => readEnv("SAFEPAY_SECRET") || readEnv("SAFEPAY_SECRET_KEY");
  const { envName, apiBase, checkoutBase } = resolveSafepayEnvironment(env);

  return {
    name: "safepay",
    environment: envName,

    hasWebhookSecret() {
      return Boolean(readEnv("SAFEPAY_WEBHOOK_SECRET"));
    },

    async createPayment(order, { publicUrl } = {}) {
      const publicKey = readPublicKey();
      if (!publicKey) {
        throw new Error("Payment configuration is missing on the server.");
      }

      const basePublic = String(publicUrl || "").trim().replace(/\/+$/, "");
      if (!basePublic) {
        throw new Error("Public tunnel URL is not configured on the server.");
      }

      // Safepay /order/v1/init expects PKR amount in whole/decimal Rupees (major currency unit).
      const amount = Number(order?.amount ?? order?.totalAmount ?? 0);
      if (!Number.isFinite(amount) || amount <= 0) {
        throw new Error("Order amount must be positive.");
      }
      const currency = String(order?.currency || "PKR").trim().toUpperCase() || "PKR";

      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort("timeout"), 10_000);
      let initRes;
      let rawText = "";
      try {
        initRes = await fetchImpl(`${apiBase}/order/v1/init`, {
          method: "POST",
          signal: controller.signal,
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            client: publicKey,
            amount,
            currency,
            environment: envName,
          }),
        });
        rawText = await initRes.text();
      } catch (err) {
        const isTimeout =
          err?.name === "AbortError" || String(err).toLowerCase().includes("timeout");
        logger.error?.(
          `Safepay /order/v1/init ${isTimeout ? "timed out" : "network error"}: ${err?.message || err}`
        );
        throw new Error(
          isTimeout
            ? "Safepay checkout timed out. Please try again."
            : "Could not reach Safepay payment service."
        );
      } finally {
        clearTimeout(timer);
      }
      let parsed = null;
      try {
        parsed = rawText ? JSON.parse(rawText) : null;
      } catch {
        parsed = { rawText };
      }

      const token = String(parsed?.data?.token || "").trim();
      if (!initRes.ok || !token) {
        // Log full sanitized init response for debugging without ever exposing API keys.
        logger.error?.(
          `Safepay /order/v1/init failed (status=${initRes.status}):`,
          JSON.stringify(sanitizeInitFailurePayload(parsed))
        );
        throw new Error("Could not initialize Safepay payment session.");
      }

      const params = new URLSearchParams({
        env: envName,
        beacon: token,
        source: "custom",
        order_id: String(order.id || order.orderRef || ""),
        redirect_url: `${basePublic}/pay/return`,
        cancel_url: `${basePublic}/pay/cancel`,
        webhooks: "true",
      });

      return {
        provider: "safepay",
        trackerToken: token,
        redirectUrl: `${checkoutBase}?${params.toString()}`,
      };
    },

    verifyReturn(request) {
      const secret = readSecretKey();
      const fields = extractRequestFields(request);
      const tracker = String(fields.tracker || fields.beacon || "").trim();
      const sig = String(fields.sig || "").trim();
      const orderId = String(fields.order_id || fields.orderId || "").trim();

      if (!secret || !tracker || !sig) {
        return {
          valid: false,
          paid: false,
          orderId,
          reference: tracker,
          provider: "safepay",
          reason: !secret ? "missing_secret" : "missing_params",
        };
      }

      const expectedHex = crypto.createHmac("sha256", secret).update(tracker).digest("hex");
      const valid = timingSafeHexEqual(sig, expectedHex);
      return {
        valid,
        paid: valid,
        orderId,
        reference: tracker,
        provider: "safepay",
        reason: valid ? "verified" : "invalid_signature",
      };
    },

    async verifyTrackerStatus(tracker) {
      const secret = readSecretKey();
      const cleanTracker = String(tracker || "").trim();
      if (!secret || !cleanTracker) {
        return { ok: false, paid: false, reason: "missing_params" };
      }

      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort("timeout"), 8000);
      try {
        const res = await fetchImpl(
          `${apiBase}/reporter/api/v1/payments/${encodeURIComponent(cleanTracker)}`,
          {
            method: "GET",
            signal: controller.signal,
            headers: {
              "X-SFPY-MERCHANT-SECRET": secret,
              Accept: "application/json",
            },
          }
        );
        if (!res.ok) {
          return { ok: false, paid: false, statusCode: res.status };
        }
        const payload = await res.json().catch(() => null);
        const state = String(payload?.data?.state || payload?.data?.tracker?.state || "")
          .trim()
          .toUpperCase();
        const paid = state === "TRACKER_ENDED" || state === "TRACKER_PAID" || state === "PAID";
        const failed = state.includes("FAIL");
        const cancelled = state.includes("CANCEL");
        return { ok: true, paid, failed, cancelled, state };
      } catch (err) {
        return { ok: false, paid: false, reason: err?.message || "network_error" };
      } finally {
        clearTimeout(timer);
      }
    },

    verifyWebhook(request) {
      const webhookSecret = readEnv("SAFEPAY_WEBHOOK_SECRET");
      const headers = request?.headers || {};
      const rawSig = headers["x-sfpy-signature"] ?? headers["X-SFPY-SIGNATURE"];
      const signature = Array.isArray(rawSig) ? String(rawSig[0] || "") : String(rawSig || "");

      let body = request?.body;
      if (!body && request?.rawBody) {
        try {
          body = JSON.parse(Buffer.isBuffer(request.rawBody) ? request.rawBody.toString("utf8") : String(request.rawBody));
        } catch {
          body = null;
        }
      }

      if (!webhookSecret || !signature || !body || body.data === undefined) {
        return {
          valid: false,
          paid: false,
          orderId: "",
          reference: "",
          provider: "safepay",
          reason: !webhookSecret ? "missing_webhook_secret" : "missing_signature_or_data",
        };
      }

      // Official @sfpy/node-sdk signing rule: HMAC-SHA512 over JSON.stringify(body.data).
      const dataBuf = Buffer.from(JSON.stringify(body.data));
      const expectedHex = crypto.createHmac("sha512", webhookSecret).update(dataBuf).digest("hex");
      const valid = timingSafeHexEqual(signature, expectedHex);

      if (!valid) {
        return {
          valid: false,
          paid: false,
          orderId: "",
          reference: "",
          provider: "safepay",
          reason: "invalid_signature",
        };
      }

      const data = body.data && typeof body.data === "object" ? body.data : {};
      const tracker = String(
        typeof data.tracker === "string" ? data.tracker : data.tracker?.token || data.token || ""
      ).trim();
      const orderId = String(data.metadata?.order_id || data.order_id || data.reference || "").trim();
      const state = String(data.state || "").trim().toUpperCase();
      const eventType = String(body.type || body.webhook_event_type || "").trim().toLowerCase();

      const paid =
        state === "TRACKER_ENDED" ||
        state === "TRACKER_PAID" ||
        state === "PAID" ||
        eventType === "payment.succeeded" ||
        eventType === "tracker.ended";
      const failed = state.includes("FAIL") || eventType === "payment.failed";
      const cancelled = state.includes("CANCEL") || eventType === "payment.cancelled";

      return {
        valid: true,
        paid,
        failed,
        cancelled,
        orderId,
        reference: tracker,
        provider: "safepay",
        state,
        eventType,
      };
    },
  };
}
