import crypto from "node:crypto";
import { timingSafeHexEqual } from "./safepay.js";

function formatJazzCashDateTime(date) {
  const pad = (n) => String(n).padStart(2, "0");
  return (
    String(date.getUTCFullYear()) +
    pad(date.getUTCMonth() + 1) +
    pad(date.getUTCDate()) +
    pad(date.getUTCHours()) +
    pad(date.getUTCMinutes()) +
    pad(date.getUTCSeconds())
  );
}

/**
 * Standard JazzCash v1.1 pp_SecureHash:
 * sort non-empty fields alphabetically (excluding pp_SecureHash), join values with '&',
 * prepend IntegritySalt + '&', and compute uppercase HMAC-SHA256 with IntegritySalt.
 */
export function computeJazzCashSecureHash(fields = {}, salt = "") {
  const keys = Object.keys(fields)
    .filter((k) => {
      if (k === "pp_SecureHash") return false;
      const v = fields[k];
      return v !== undefined && v !== null && String(v) !== "";
    })
    .sort();
  const payloadStr = [String(salt), ...keys.map((k) => String(fields[k]))].join("&");
  return crypto.createHmac("sha256", String(salt)).update(payloadStr, "utf8").digest("hex").toUpperCase();
}

function extractRequestFields(request = {}) {
  const query = request.query && typeof request.query === "object" ? request.query : {};
  const body = request.body && typeof request.body === "object" ? request.body : {};
  return { ...query, ...body };
}

/**
 * JazzCash-style local mock hosted checkout adapter posting to JC_URL.
 */
export function createMockJazzCashProvider(env = process.env) {
  const readEnv = (key) => String(env?.[key] || "").trim();

  const verifyFields = (request) => {
    const salt = readEnv("JC_SALT");
    const fields = extractRequestFields(request);
    const receivedHash = String(fields.pp_SecureHash || "").trim();
    const orderId = String(fields.ppmpf_1 || fields.pp_BillReference || fields.orderId || "").trim();
    const reference = String(fields.pp_TxnRefNo || fields.pp_RetrievalReferenceNo || "").trim();

    if (!salt || !receivedHash) {
      return {
        valid: false,
        paid: false,
        orderId,
        reference,
        provider: "mock",
        reason: !salt ? "missing_salt" : "missing_signature",
      };
    }

    const expectedHash = computeJazzCashSecureHash(fields, salt);
    const valid = timingSafeHexEqual(receivedHash, expectedHash);
    const responseCode = String(fields.pp_ResponseCode || "").trim();
    const paid = valid && responseCode === "000";

    return {
      valid,
      paid,
      failed: valid && !paid,
      cancelled: valid && responseCode === "124",
      orderId,
      reference,
      provider: "mock",
      responseCode,
    };
  };

  return {
    name: "mock",

    hasWebhookSecret() {
      return Boolean(readEnv("JC_SALT"));
    },

    async createPayment(order, { publicUrl } = {}) {
      const jcUrl = readEnv("JC_URL");
      const merchantId = readEnv("JC_MERCHANT_ID");
      const password = readEnv("JC_PASSWORD");
      const salt = readEnv("JC_SALT");
      const basePublic = String(publicUrl || "").trim().replace(/\/+$/, "");

      if (!jcUrl || !merchantId || !password || !salt || !basePublic) {
        throw new Error("Mock payment gateway configuration is incomplete.");
      }

      let parsedUrl;
      try {
        parsedUrl = new URL(jcUrl);
      } catch {
        throw new Error("Mock payment gateway URL is invalid.");
      }
      if (parsedUrl.protocol !== "http:" && parsedUrl.protocol !== "https:") {
        throw new Error("Mock payment gateway URL must use http or https.");
      }

      const amountPkr = Number(order?.amount ?? order?.totalAmount ?? 0);
      if (!Number.isFinite(amountPkr) || amountPkr <= 0) {
        throw new Error("Order amount must be positive.");
      }

      const now = new Date();
      const expiry = new Date(now.getTime() + 24 * 60 * 60 * 1000);
      const suffix = String(order?.id || "").replace(/[^a-zA-Z0-9]/g, "").slice(-6).toUpperCase() || "ORDER";
      const txnRefNo = `T${formatJazzCashDateTime(now)}${suffix}`.slice(0, 20);

      const formFields = {
        pp_Version: "1.1",
        pp_TxnType: "MWALLET",
        pp_Language: "EN",
        pp_MerchantID: merchantId,
        pp_Password: password,
        pp_TxnRefNo: txnRefNo,
        pp_Amount: String(Math.round(amountPkr * 100)),
        pp_TxnCurrency: String(order?.currency || "PKR").trim().toUpperCase() || "PKR",
        pp_TxnDateTime: formatJazzCashDateTime(now),
        pp_BillReference: String(order?.orderRef || order?.id || txnRefNo).slice(0, 30),
        pp_Description: String(order?.itemNote || "SakhiSafe Order").slice(0, 100),
        pp_TxnExpiryDateTime: formatJazzCashDateTime(expiry),
        pp_ReturnURL: `${basePublic}/pay/return`,
        ppmpf_1: String(order?.id || ""),
        ppmpf_2: String(order?.userId || ""),
      };

      formFields.pp_SecureHash = computeJazzCashSecureHash(formFields, salt);

      return {
        provider: "mock",
        trackerToken: txnRefNo,
        redirectUrl: `${basePublic}/pay/mock-checkout/${encodeURIComponent(String(order?.payToken || ""))}`,
        formAction: jcUrl,
        formFields,
      };
    },

    verifyReturn(request) {
      return verifyFields(request);
    },

    verifyWebhook(request) {
      return verifyFields(request);
    },
  };
}
