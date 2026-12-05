import crypto from "node:crypto";
import fs from "node:fs";
import http from "node:http";
import QRCode from "qrcode";
import { getConfiguredAiProviders } from "../../backend/src/config.js";
import { executeAiTask } from "../../backend/src/index.js";
import { computeCheckCode } from "../../backend/src/orderReconciler.js";
import { runOpenRouterChain } from "../../backend/src/openrouter.js";
import { authenticateBridgeRequest, createPerUidRateLimiter } from "./auth.js";
import { readPublicUrl } from "./config.js";
import { renderCheckoutPortalPage, renderDemoSafepayGatewayPage, renderOutcomePage } from "./payments/checkoutHtml.js";
import { createDemoCheckoutSession, isDemoCheckoutEnabled, verifyDemoSessionToken } from "./payments/demo.js";
import { getEffectivePaymentMode, getPaymentProvider, hasConfiguredOnlinePayment } from "./payments/index.js";
import {
  findOrderByPayToken,
  findOrderByReference,
  isOrderExpired,
  isOrderPaid,
  isValidPayTokenFormat,
  markOrderPaid,
  recordOrderAttemptStatus,
  recordOrderTracker,
} from "./payments/orderPayments.js";
import { verifyPaymentProof } from "./payments/receiptVerifier.js";
import {
  buildEffectivePaymentEnv,
  buildPublicPaymentStatusView,
  DEFAULT_DATA_ROOT_DIR,
  saveSellerPaymentConfig,
} from "./payments/sellerConfig.js";

const SECURITY_HEADERS = {
  "Content-Type": "application/json; charset=utf-8",
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff",
  "X-Frame-Options": "DENY",
  "Referrer-Policy": "no-referrer",
  "X-DNS-Prefetch-Control": "off",
  "Content-Security-Policy": "default-src 'none'; frame-ancestors 'none'",
  "Strict-Transport-Security": "max-age=31536000; includeSubDomains",
};

let FAVICON_PNG_BUFFER = null;
try {
  FAVICON_PNG_BUFFER = fs.readFileSync(new URL("./payments/favicon.png", import.meta.url));
} catch {
  FAVICON_PNG_BUFFER = null;
}

const HTML_SECURITY_HEADERS = {
  "Content-Type": "text/html; charset=utf-8",
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff",
  "X-Frame-Options": "DENY",
  "Referrer-Policy": "no-referrer",
  "X-DNS-Prefetch-Control": "off",
  "Content-Security-Policy":
    "default-src 'none'; style-src 'unsafe-inline' https://fonts.googleapis.com; font-src https://fonts.gstatic.com; img-src 'self' data:; frame-ancestors 'none'",
  "Strict-Transport-Security": "max-age=31536000; includeSubDomains",
};

function sendJson(res, statusCode, payload, extraHeaders = {}) {
  res.writeHead(statusCode, {
    ...SECURITY_HEADERS,
    ...extraHeaders,
  });
  res.end(JSON.stringify(payload));
}

function sendHtml(
  res,
  statusCode,
  title,
  heading,
  message,
  extraHeaders = {},
  actionLink = null,
  extraDetailHtml = "",
  outcomeMeta = {}
) {
  const html = renderOutcomePage({
    title,
    heading,
    message,
    tone: outcomeMeta.tone || (statusCode >= 400 ? "bad" : "info"),
    order: outcomeMeta.order || null,
    shopProfile: outcomeMeta.shopProfile || null,
    paymentRef: outcomeMeta.paymentRef || "",
    paymentMode: outcomeMeta.paymentMode || "",
    actionLink,
    extraDetailHtml,
  });
  res.writeHead(statusCode, {
    ...HTML_SECURITY_HEADERS,
    ...extraHeaders,
  });
  res.end(html);
}

function sendInteractiveHtml(res, statusCode, html, nonce, extraHeaders = {}) {
  res.writeHead(statusCode, {
    ...HTML_SECURITY_HEADERS,
    "Content-Security-Policy":
      `default-src 'none'; style-src 'unsafe-inline' https://fonts.googleapis.com; font-src https://fonts.gstatic.com; script-src 'nonce-${nonce}'; img-src 'self' data: blob:; connect-src 'self'; form-action 'self' https://getsafepay.com https://sandbox.api.getsafepay.com https://api.getsafepay.com; frame-ancestors 'none'`,
    ...extraHeaders,
  });
  res.end(html);
}

async function loadShopProfileDoc(db, uid) {
  if (!db || !uid) return {};
  try {
    const profileSnap = await db
      .collection("users")
      .doc(uid)
      .collection("shop_profile")
      .doc("config")
      .get();
    return profileSnap.exists ? profileSnap.data() || {} : {};
  } catch {
    return {};
  }
}

function sendAutoPostFormHtml(res, actionUrl, fields) {
  const hiddenInputs = Object.entries(fields || {})
    .map(([k, v]) => `<input type="hidden" name="${escapeHtml(k)}" value="${escapeHtml(String(v ?? ""))}" />`)
    .join("\n");
  const html = `<!doctype html>
<html lang="en">
<head><meta charset="utf-8" /><title>Redirecting to Checkout</title></head>
<body>
  <p>Redirecting to secure checkout...</p>
  <form id="payform" method="POST" action="${escapeHtml(actionUrl)}">
    ${hiddenInputs}
    <noscript><button type="submit">Continue to Payment</button></noscript>
  </form>
  <script>document.getElementById("payform").submit();</script>
</body>
</html>`;
  res.writeHead(200, {
    ...HTML_SECURITY_HEADERS,
    "Content-Security-Policy": "default-src 'none'; script-src 'unsafe-inline'; form-action *; frame-ancestors 'none'",
  });
  res.end(html);
}

function sendRedirect(res, location) {
  res.writeHead(302, {
    Location: location,
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "no-referrer",
  });
  res.end();
}

function escapeHtml(raw) {
  return String(raw ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function getClientIp(req) {
  const cfIp = String(req.headers["cf-connecting-ip"] || "").trim();
  if (cfIp) return cfIp;
  const xff = String(req.headers["x-forwarded-for"] || "").split(",")[0].trim();
  if (xff) return xff;
  return String(req.socket?.remoteAddress || "unknown").trim() || "unknown";
}

function resolveRequestPublicUrl(req, effectiveEnv) {
  const configured = readPublicUrl(effectiveEnv);
  if (configured) return configured;

  const rawHost = String(req?.headers?.["x-forwarded-host"] || req?.headers?.host || "")
    .split(",")[0]
    .trim()
    .toLowerCase();
  if (!rawHost || /[\s/\\@?#]/.test(rawHost)) return "";
  const hostname = rawHost.split(":")[0];
  const forwardedProto = String(req?.headers?.["x-forwarded-proto"] || "").split(",")[0].trim().toLowerCase();
  if (hostname.endsWith(".trycloudflare.com") || forwardedProto === "https") {
    return `https://${rawHost}`;
  }
  return "";
}

function readRawBody(req, maxBytes = 128 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    let settled = false;

    req.on("data", (chunk) => {
      if (settled) return;
      total += chunk.length;
      if (total > maxBytes) {
        settled = true;
        const err = new Error("Request payload too large");
        err.statusCode = 413;
        reject(err);
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });

    req.on("end", () => {
      if (settled) return;
      settled = true;
      resolve(Buffer.concat(chunks));
    });

    req.on("error", (err) => {
      if (settled) return;
      settled = true;
      reject(err);
    });
  });
}

async function readJsonBody(req, maxBytes = 64 * 1024) {
  const buf = await readRawBody(req, maxBytes);
  const raw = buf.toString("utf8").trim();
  if (!raw) return {};
  try {
    return JSON.parse(raw);
  } catch {
    const err = new Error("Request body must be valid JSON");
    err.statusCode = 400;
    throw err;
  }
}

function parseBodyByContentType(rawBuf, contentType = "") {
  const raw = Buffer.isBuffer(rawBuf) ? rawBuf.toString("utf8").trim() : String(rawBuf || "").trim();
  if (!raw) return {};
  const ct = String(contentType || "").toLowerCase();
  if (ct.includes("application/x-www-form-urlencoded")) {
    return Object.fromEntries(new URLSearchParams(raw).entries());
  }
  try {
    return JSON.parse(raw);
  } catch {
    // Fallback for form payloads sent without explicit form header
    if (raw.includes("=") && !raw.startsWith("{")) {
      return Object.fromEntries(new URLSearchParams(raw).entries());
    }
    return null;
  }
}

/**
 * Creates the bridge HTTP request handler (Firebase ID token auth for bridge endpoints +
 * signature-verified, rate-limited /pay buyer checkout, return, cancel, and webhook routes).
 */
export function createBridgeRequestHandler({
  sessionManager,
  verifyIdTokenFn,
  db = sessionManager?.db || null,
  env = process.env,
  paymentProvider = null,
  aiRunner = runOpenRouterChain,
  fetchImpl = globalThis.fetch,
  dataRootDir = DEFAULT_DATA_ROOT_DIR,
  rateLimitMaxPerMin = 120,
  payRateLimitMaxPerMin = 60,
  logger = console,
}) {
  const rateLimiter = createPerUidRateLimiter({
    maxRequests: rateLimitMaxPerMin,
    windowMs: 60_000,
  });
  const payRateLimiter = createPerUidRateLimiter({
    maxRequests: payRateLimitMaxPerMin,
    windowMs: 60_000,
  });

  const resolveEffectiveEnv = (uid = "") =>
    uid && !paymentProvider ? buildEffectivePaymentEnv(env, uid, dataRootDir) : env;
  const resolveProvider = (effectiveEnv = env) =>
    paymentProvider || getPaymentProvider(effectiveEnv, { logger, fetchImpl });

  async function renderPortalForOrder({ req = null, res, statusCode, found, payToken, effectiveEnv, safepayInitError = "" }) {
    const shopProfile = await loadShopProfileDoc(db, found.uid);
    const amountPkr = Math.max(0, Math.round(Number(found.orderData?.amount ?? found.orderData?.totalAmount ?? 0)));
    const orderRef = String(found.orderData?.orderRef || found.orderId || "").trim();
    const checkCode = orderRef
      ? await computeCheckCode(orderRef, amountPkr, shopProfile.accountNumber || "").catch(() => "")
      : "";
    const publicUrl = resolveRequestPublicUrl(req, effectiveEnv);
    const qrTarget = publicUrl ? `${publicUrl}/pay/${payToken}` : "";
    const qrDataUrl = qrTarget
      ? await QRCode.toDataURL(qrTarget, { width: 280, margin: 1, errorCorrectionLevel: "M" }).catch(() => "")
      : "";
    const effectiveMode = paymentProvider
      ? paymentProvider.name === "mock"
        ? "mock"
        : "safepay_sandbox"
      : getEffectivePaymentMode(effectiveEnv);
    const demoEnabled = effectiveMode !== "safepay_production" && isDemoCheckoutEnabled(effectiveEnv);
    const nonce = crypto.randomBytes(16).toString("base64");
    const html = renderCheckoutPortalPage({
      order: { id: found.orderId, ...found.orderData },
      shopProfile,
      paymentMode: effectiveMode,
      demoEnabled,
      qrDataUrl,
      payToken,
      checkCode,
      safepayInitError,
      nonce,
    });
    return sendInteractiveHtml(res, statusCode, html, nonce);
  }

  return async (req, res) => {
    const method = String(req.method || "GET").toUpperCase();
    const url = new URL(req.url || "/", "http://127.0.0.1");
    const pathname = url.pathname;

    // No CORS: reject preflight requests instead of emitting Access-Control-Allow-Origin
    if (method === "OPTIONS") {
      return sendJson(res, 405, { ok: false, error: "Method not allowed" });
    }

    if (method === "GET" && (pathname === "/health" || pathname === "/")) {
      if (!req.headers.authorization) {
        return sendJson(res, 200, { ok: true });
      }
      let authUser;
      try {
        authUser = await authenticateBridgeRequest(req, verifyIdTokenFn);
      } catch (err) {
        return sendJson(res, err.statusCode || 401, {
          ok: false,
          error: err.message || "Unauthorized",
        });
      }
      const installId = String(req.headers["x-install-id"] || "").trim().slice(0, 128);
      const healthPayload =
        typeof sessionManager.getHealthSnapshot === "function"
          ? sessionManager.getHealthSnapshot(authUser.uid, { installId })
          : {
              ok: true,
              service: "sakhisafe-whatsapp-bridge",
              activeSessions: sessionManager.getActiveSessionCount(),
            };
      return sendJson(res, 200, healthPayload);
    }

    if (method === "POST" && pathname === "/internal/reap-stale") {
      const expectedSecret = String(env.BRIDGE_CRON_SECRET || "").trim();
      if (!expectedSecret) {
        return sendJson(res, 503, { ok: false, error: "BRIDGE_CRON_SECRET not configured" });
      }
      const provided = String(req.headers["x-cron-secret"] || "").trim();
      const expectedBuf = Buffer.from(expectedSecret, "utf8");
      const providedBuf = Buffer.from(provided, "utf8");
      const valid =
        expectedBuf.length === providedBuf.length &&
        crypto.timingSafeEqual(expectedBuf, providedBuf);
      if (!valid) {
        return sendJson(res, 401, { ok: false, error: "Unauthorized" });
      }
      const summary = await sessionManager.reapStaleSessions();
      return sendJson(res, 200, { ok: true, ...summary });
    }

    if (method === "GET" && (pathname === "/favicon.ico" || pathname === "/pay/favicon.png")) {
      if (!FAVICON_PNG_BUFFER) {
        res.writeHead(404, { "Content-Type": "text/plain; charset=utf-8" });
        return res.end("Not found");
      }
      res.writeHead(200, {
        "Content-Type": "image/png",
        "Content-Length": String(FAVICON_PNG_BUFFER.length),
        "Cache-Control": "public, max-age=86400",
        "X-Content-Type-Options": "nosniff",
      });
      return res.end(FAVICON_PNG_BUFFER);
    }

    // Public buyer payment routes (/pay/*), rate-limited per IP and verified by gateway HMAC signatures.
    if (pathname === "/pay" || pathname.startsWith("/pay/")) {
      const ipRate = payRateLimiter.check(getClientIp(req));
      if (!ipRate.allowed) {
        return sendJson(
          res,
          429,
          { ok: false, error: "Too many requests. Please try again shortly." },
          { "Retry-After": String(ipRate.retryAfterSec) }
        );
      }

      if (!db) {
        return sendHtml(
          res,
          503,
          "Service Unavailable",
          "Payment Unavailable",
          "Payment service is temporarily unavailable. Please try again shortly."
        );
      }

      let provider;
      try {
        provider = resolveProvider();
      } catch (err) {
        logger.error?.(`Payment provider error: ${err?.message || err}`);
        return sendHtml(
          res,
          503,
          "Service Unavailable",
          "Payment Unavailable",
          "Payment service is temporarily unavailable. Please contact the shop."
        );
      }

      try {
        // 1. Webhook endpoint (source of truth for marking Safepay orders paid)
        if (method === "POST" && pathname === "/pay/webhook") {
          const rawBody = await readRawBody(req, 128 * 1024);
          const body = parseBodyByContentType(rawBody, req.headers["content-type"]);
          if (!body) {
            return sendJson(res, 400, { ok: false, error: "Invalid request payload" });
          }

          const hintData = body?.data && typeof body.data === "object" ? body.data : {};
          const hintTracker = String(
            (typeof hintData.tracker === "string"
              ? hintData.tracker
              : hintData.tracker?.token || hintData.token) ||
              body.pp_TxnRefNo ||
              ""
          ).trim();
          const hintOrderId = String(
            hintData.metadata?.order_id ||
              hintData.order_id ||
              hintData.reference ||
              body.ppmpf_1 ||
              body.pp_BillReference ||
              ""
          ).trim();
          const hintedFound =
            hintTracker || hintOrderId
              ? await findOrderByReference(db, { orderId: hintOrderId, reference: hintTracker }).catch(() => null)
              : null;
          const activeEnv = hintedFound ? resolveEffectiveEnv(hintedFound.uid) : env;
          let activeProvider = provider;
          try {
            if (hintedFound && !paymentProvider) {
              activeProvider = resolveProvider(activeEnv);
            }
          } catch {
            // Keep default provider
          }

          const verification = activeProvider.verifyWebhook({
            headers: req.headers,
            rawBody,
            body,
          });
          if (!verification.valid) {
            logger.warn?.(`Rejected /pay/webhook with invalid signature (${verification.reason || "invalid"})`);
            return sendJson(res, 401, { ok: false, error: "Unauthorized" });
          }

          const found =
            hintedFound ||
            (await findOrderByReference(db, {
              orderId: verification.orderId,
              reference: verification.reference,
            }));
          if (!found) {
            return sendJson(res, 404, { ok: false, error: "Order not found" });
          }

          if (verification.paid) {
            const txRes = await markOrderPaid({
              db,
              uid: found.uid,
              orderId: found.orderId,
              reference: verification.reference,
              providerName: activeProvider.name,
              paymentMode: "SAFEPAY_WEBHOOK",
              sessionManager,
              logger,
            });
            return sendJson(res, 200, {
              ok: true,
              paid: true,
              alreadyPaid: Boolean(txRes.alreadyPaid),
            });
          }

          if (verification.failed || verification.cancelled) {
            await recordOrderAttemptStatus(db, {
              uid: found.uid,
              orderId: found.orderId,
              paymentStatus: verification.cancelled ? "cancelled" : "failed",
            });
          }

          return sendJson(res, 200, { ok: true, paid: false });
        }

        // 2. Buyer return URL (GET or POST)
        if ((method === "GET" || method === "POST") && pathname === "/pay/return") {
          const rawBody = method === "POST" ? await readRawBody(req, 64 * 1024) : Buffer.alloc(0);
          const body = method === "POST" ? parseBodyByContentType(rawBody, req.headers["content-type"]) || {} : {};
          const query = Object.fromEntries(url.searchParams.entries());
          const fields = { ...query, ...body };
          const hintTracker = String(fields.tracker || fields.beacon || fields.pp_TxnRefNo || "").trim();
          const hintOrderId = String(
            fields.order_id || fields.orderId || fields.ppmpf_1 || fields.pp_BillReference || ""
          ).trim();
          const hintedFound =
            hintTracker || hintOrderId
              ? await findOrderByReference(db, { orderId: hintOrderId, reference: hintTracker }).catch(() => null)
              : null;
          const activeEnv = hintedFound ? resolveEffectiveEnv(hintedFound.uid) : env;
          let activeProvider = provider;
          if (hintedFound && !paymentProvider) {
            try {
              activeProvider = resolveProvider(activeEnv);
            } catch {
              // Keep default provider
            }
          }

          let verification = activeProvider.verifyReturn({ query, body, headers: req.headers });
          let preCheckedReporterPaid = false;
          if (
            !verification.valid &&
            verification.reason === "missing_params" &&
            hintTracker &&
            typeof activeProvider.verifyTrackerStatus === "function"
          ) {
            const reporter = await activeProvider.verifyTrackerStatus(hintTracker).catch(() => null);
            if (reporter?.paid === true) {
              preCheckedReporterPaid = true;
              verification = {
                valid: true,
                paid: true,
                orderId: hintOrderId,
                reference: hintTracker,
                provider: activeProvider.name,
                reason: "reporter_verified",
              };
            }
          }
          if (!verification.valid) {
            return sendHtml(
              res,
              400,
              "Payment Verification Failed",
              "Payment Verification Failed",
              "We could not verify this payment response. Please check WhatsApp or contact the shop."
            );
          }

          const found =
            hintedFound ||
            (await findOrderByReference(db, {
              orderId: verification.orderId,
              reference: verification.reference,
            }));
          if (!found) {
            return sendHtml(
              res,
              404,
              "Order Not Found",
              "Order Not Found",
              "We could not find this order. Please contact the shop on WhatsApp."
            );
          }

          const shopProfile = await loadShopProfileDoc(db, found.uid);

          // Treat webhook as source of truth; fall back to verified return if webhook secret is empty (or mock),
          // OR if Safepay's own Reporter API confirms the tracker is PAID while the webhook is delayed.
          const canUseReturnFallback = activeProvider.name === "mock" || !activeProvider.hasWebhookSecret();
          let reporterPaid = preCheckedReporterPaid;
          if (!reporterPaid && !canUseReturnFallback && verification.paid && !isOrderPaid(found.orderData) && typeof activeProvider.verifyTrackerStatus === "function") {
            const reporter = await activeProvider.verifyTrackerStatus(verification.reference).catch(() => null);
            reporterPaid = reporter?.paid === true;
          }

          if ((canUseReturnFallback || reporterPaid) && verification.paid) {
            if (activeProvider.name === "safepay" && canUseReturnFallback) {
              logger.warn?.(
                "SAFEPAY_WEBHOOK_SECRET is empty; accepting verified browser return as fallback."
              );
            }
            const txRes = await markOrderPaid({
              db,
              uid: found.uid,
              orderId: found.orderId,
              reference: verification.reference,
              providerName: activeProvider.name,
              paymentMode: "SAFEPAY_VERIFIED",
              sessionManager,
              logger,
            });
            const paidOrder = txRes.orderData || found.orderData;
            return sendHtml(
              res,
              200,
              "Payment Confirmed",
              "Payment Confirmed",
              `Thank you! Order ${paidOrder.orderRef || found.orderId} is marked paid. You will receive confirmation on WhatsApp.`,
              {},
              null,
              "",
              {
                tone: "ok",
                order: { id: found.orderId, ...paidOrder },
                shopProfile,
                paymentRef: verification.reference,
                paymentMode: activeProvider.name === "mock" ? "Hosted Checkout" : "Safepay Verified",
              }
            );
          }

          if (!verification.paid) {
            return sendHtml(
              res,
              200,
              "Payment Not Completed",
              "Payment Not Completed",
              "Your payment was not completed. You can retry using your WhatsApp payment link.",
              {},
              isValidPayTokenFormat(found.orderData?.payToken)
                ? { href: `/pay/${found.orderData.payToken}`, label: "Return to Checkout" }
                : null,
              "",
              { tone: "warn", order: { id: found.orderId, ...found.orderData }, shopProfile }
            );
          }

          if (isOrderPaid(found.orderData)) {
            return sendHtml(
              res,
              200,
              "Payment Confirmed",
              "Payment Confirmed",
              `Thank you! Order ${found.orderData.orderRef || found.orderId} is confirmed paid.`,
              {},
              null,
              "",
              {
                tone: "ok",
                order: { id: found.orderId, ...found.orderData },
                shopProfile,
                paymentRef: found.orderData.paymentRef || verification.reference,
              }
            );
          }

          return sendHtml(
            res,
            200,
            "Payment Received",
            "Payment Submitted",
            `Your payment for order ${found.orderData.orderRef || found.orderId} was submitted and is awaiting confirmation. You will receive a WhatsApp message shortly.`,
            {},
            null,
            "",
            { tone: "info", order: { id: found.orderId, ...found.orderData }, shopProfile }
          );
        }

        // 3. Buyer cancel URL (GET or POST)
        if ((method === "GET" || method === "POST") && pathname === "/pay/cancel") {
          const rawBody = method === "POST" ? await readRawBody(req, 32 * 1024) : Buffer.alloc(0);
          const body = method === "POST" ? parseBodyByContentType(rawBody, req.headers["content-type"]) || {} : {};
          const query = Object.fromEntries(url.searchParams.entries());
          const tracker = String(query.tracker || body.tracker || query.beacon || body.beacon || query.pp_TxnRefNo || body.pp_TxnRefNo || "").trim();
          const orderId = String(query.order_id || body.order_id || query.orderId || body.orderId || "").trim();
          let found = null;
          if (tracker || orderId) {
            found = await findOrderByReference(db, { orderId, reference: tracker }).catch(() => null);
            if (found && !isOrderPaid(found.orderData)) {
              await recordOrderAttemptStatus(db, {
                uid: found.uid,
                orderId: found.orderId,
                paymentStatus: "cancelled",
              }).catch(() => {});
            }
          }
          const activeEnv = found ? resolveEffectiveEnv(found.uid) : env;
          const publicUrl = resolveRequestPublicUrl(req, activeEnv);
          const retryHref =
            found && !isOrderPaid(found.orderData) && isValidPayTokenFormat(found.orderData?.payToken)
              ? publicUrl
                ? `${publicUrl}/pay/${found.orderData.payToken}`
                : `/pay/${found.orderData.payToken}`
              : "";
          return sendHtml(
            res,
            200,
            "Payment Cancelled",
            "Payment Cancelled",
            "Your payment was cancelled and no charge was completed. You can try again below or use your WhatsApp payment link.",
            {},
            retryHref ? { href: retryHref, label: "Try Payment Again" } : null,
            "",
            { tone: "warn", order: found ? { id: found.orderId, ...found.orderData } : null }
          );
        }

        // 4. Built-in Safepay Demo Sandbox checkout routes (for test/demo accounts before live merchant keys)
        const demoGetMatch = pathname.match(/^\/pay\/demo-checkout\/([a-f0-9]{64,128})$/i);
        if (method === "GET" && demoGetMatch) {
          const payToken = demoGetMatch[1];
          const found = await findOrderByPayToken(db, payToken);
          if (!found) {
            return sendHtml(res, 404, "Order Not Found", "Order Not Found", "This demo checkout link is invalid.");
          }
          const effectiveEnv = resolveEffectiveEnv(found.uid);
          if (!isDemoCheckoutEnabled(effectiveEnv)) {
            return sendHtml(
              res,
              403,
              "Demo Checkout Disabled",
              "Demo Checkout Disabled",
              "Demo checkout is disabled when production mode or demo-off setting is active."
            );
          }
          if (isOrderPaid(found.orderData)) {
            const shopProfile = await loadShopProfileDoc(db, found.uid);
            return sendHtml(
              res,
              409,
              "Order Already Paid",
              "Order Already Paid",
              "This order has already been paid. Thank you!",
              {},
              null,
              "",
              { tone: "ok", order: { id: found.orderId, ...found.orderData }, shopProfile }
            );
          }
          if (isOrderExpired(found.orderData)) {
            return sendHtml(
              res,
              410,
              "Payment Link Expired",
              "Payment Link Expired",
              "This payment link has expired. Please message the shop on WhatsApp for a new link."
            );
          }

          const tracker = String(url.searchParams.get("tracker") || "").trim();
          const sig = String(url.searchParams.get("sig") || "").trim();
          const amountPkr = Math.max(0, Math.round(Number(found.orderData?.amount ?? found.orderData?.totalAmount ?? 0)));
          const sigOk = verifyDemoSessionToken({
            payToken,
            tracker,
            amountPkr,
            orderId: found.orderId,
            sig,
            env: effectiveEnv,
          });
          if (!sigOk) {
            return sendHtml(
              res,
              400,
              "Invalid Demo Session",
              "Invalid Checkout Session",
              "This demo checkout session signature is invalid or expired. Please restart checkout.",
              {},
              { href: `/pay/${payToken}`, label: "Return to Order Checkout" }
            );
          }

          const shopProfile = await loadShopProfileDoc(db, found.uid);
          const nonce = crypto.randomBytes(16).toString("base64");
          const demoHtml = renderDemoSafepayGatewayPage({
            order: { id: found.orderId, ...found.orderData },
            shopProfile,
            payToken,
            tracker,
            sig,
            nonce,
          });
          return sendInteractiveHtml(res, 200, demoHtml, nonce);
        }

        const demoPostMatch = pathname.match(/^\/pay\/demo-checkout\/([a-f0-9]{64,128})\/complete$/i);
        if (method === "POST" && demoPostMatch) {
          const payToken = demoPostMatch[1];
          const found = await findOrderByPayToken(db, payToken);
          if (!found) {
            return sendHtml(res, 404, "Order Not Found", "Order Not Found", "This order was not found.");
          }
          const effectiveEnv = resolveEffectiveEnv(found.uid);
          if (!isDemoCheckoutEnabled(effectiveEnv)) {
            return sendHtml(
              res,
              403,
              "Demo Checkout Disabled",
              "Demo Checkout Disabled",
              "Demo checkout is disabled on this server."
            );
          }
          if (isOrderPaid(found.orderData)) {
            const shopProfile = await loadShopProfileDoc(db, found.uid);
            return sendHtml(
              res,
              409,
              "Order Already Paid",
              "Order Already Paid",
              "This order has already been paid. Thank you!",
              {},
              null,
              "",
              { tone: "ok", order: { id: found.orderId, ...found.orderData }, shopProfile }
            );
          }

          const rawBody = await readRawBody(req, 32 * 1024);
          const body = parseBodyByContentType(rawBody, req.headers["content-type"]) || {};
          const tracker = String(body.tracker || "").trim();
          const sig = String(body.sig || "").trim();
          const action = String(body.action || "approve").trim().toLowerCase();
          const demoMethod = String(body.method || "card").trim().toLowerCase();
          const cardDigits = String(body.cardNumber || "4111111111111111").replace(/\D+/g, "");
          const walletPhoneDigits = String(body.walletPhone || "03001234567").replace(/\D+/g, "");
          const otp = String(body.otp || "").trim();
          const amountPkr = Math.max(0, Math.round(Number(found.orderData?.amount ?? found.orderData?.totalAmount ?? 0)));

          if (
            !verifyDemoSessionToken({
              payToken,
              tracker,
              amountPkr,
              orderId: found.orderId,
              sig,
              env: effectiveEnv,
            })
          ) {
            return sendHtml(
              res,
              400,
              "Invalid Demo Session",
              "Invalid Checkout Session",
              "This demo payment token failed signature verification.",
              {},
              { href: `/pay/${payToken}`, label: "Back to Checkout" }
            );
          }

          const shopProfile = await loadShopProfileDoc(db, found.uid);
          const isDeclinedTestCard = demoMethod === "card" && cardDigits === "4000000000000002";
          if (action === "fail" || isDeclinedTestCard) {
            await recordOrderAttemptStatus(db, {
              uid: found.uid,
              orderId: found.orderId,
              paymentStatus: "failed",
            }).catch(() => {});
            return sendHtml(
              res,
              200,
              "Demo Payment Declined",
              "Demo Payment Declined",
              isDeclinedTestCard
                ? "Simulated payment failure: declined test card (4000...0002). Switch to Visa Success (4111...) and retry."
                : "Simulated payment failure: card declined or insufficient balance. You can retry checkout anytime.",
              {},
              {
                href: `/pay/demo-checkout/${payToken}?tracker=${encodeURIComponent(tracker)}&sig=${encodeURIComponent(sig)}`,
                label: "Retry Demo Checkout",
              },
              "",
              { tone: "bad", order: { id: found.orderId, ...found.orderData }, shopProfile }
            );
          }

          if (demoMethod === "card" && (cardDigits.length < 13 || cardDigits.length > 19)) {
            return sendHtml(
              res,
              400,
              "Invalid Demo Card",
              "Invalid Test Card Number",
              "Enter a valid 16-digit test card (e.g. 4111 1111 1111 1111).",
              {},
              {
                href: `/pay/demo-checkout/${payToken}?tracker=${encodeURIComponent(tracker)}&sig=${encodeURIComponent(sig)}`,
                label: "Return to Demo Checkout",
              },
              "",
              { tone: "warn", order: { id: found.orderId, ...found.orderData }, shopProfile }
            );
          }

          if (demoMethod === "wallet" && !/^(03|923)\d{9}$/.test(walletPhoneDigits)) {
            return sendHtml(
              res,
              400,
              "Invalid Demo Wallet",
              "Invalid Wallet Number",
              "Enter a valid Pakistani mobile wallet number (e.g. 03001234567).",
              {},
              {
                href: `/pay/demo-checkout/${payToken}?tracker=${encodeURIComponent(tracker)}&sig=${encodeURIComponent(sig)}`,
                label: "Return to Demo Checkout",
              },
              "",
              { tone: "warn", order: { id: found.orderId, ...found.orderData }, shopProfile }
            );
          }

          if (otp !== "123456") {
            return sendHtml(
              res,
              400,
              "Incorrect OTP",
              "Incorrect OTP",
              "Enter the demo test OTP 123456 to complete the simulated payment.",
              {},
              {
                href: `/pay/demo-checkout/${payToken}?tracker=${encodeURIComponent(tracker)}&sig=${encodeURIComponent(sig)}`,
                label: "Re-enter OTP",
              },
              "",
              { tone: "warn", order: { id: found.orderId, ...found.orderData }, shopProfile }
            );
          }

          const providerLabel = demoMethod === "wallet" ? "safepay-demo-wallet" : "safepay-demo";
          const txRes = await markOrderPaid({
            db,
            uid: found.uid,
            orderId: found.orderId,
            reference: tracker,
            providerName: providerLabel,
            paymentMode: "DEMO_SANDBOX",
            sessionManager,
            logger,
          });
          const paidOrder = txRes.orderData || found.orderData;
          return sendHtml(
            res,
            200,
            "Payment Confirmed",
            "Payment Confirmed (Demo)",
            `Thank you! Order ${paidOrder.orderRef || found.orderId} is marked paid in Demo mode. Confirmation has been sent on WhatsApp.`,
            {},
            null,
            "",
            {
              tone: "ok",
              order: { id: found.orderId, ...paidOrder },
              shopProfile,
              paymentRef: tracker,
              paymentMode: "Safepay Demo",
            }
          );
        }

        // 5. Live checkout status polling JSON: GET /pay/<payToken>/status
        const statusMatch = pathname.match(/^\/pay\/([a-f0-9]{64,128})\/status$/i);
        if (method === "GET" && statusMatch) {
          const payToken = statusMatch[1];
          const found = await findOrderByPayToken(db, payToken);
          if (!found) {
            return sendJson(res, 404, { ok: false, error: "Order not found" });
          }

          const effectiveEnv = resolveEffectiveEnv(found.uid);
          let activeProvider = provider;
          if (!paymentProvider) {
            try {
              activeProvider = resolveProvider(effectiveEnv);
            } catch {
              // Keep default provider
            }
          }

          if (
            !isOrderPaid(found.orderData) &&
            found.orderData?.paymentTracker &&
            typeof activeProvider.verifyTrackerStatus === "function"
          ) {
            const check = await activeProvider
              .verifyTrackerStatus(found.orderData.paymentTracker)
              .catch(() => null);
            if (check?.paid === true) {
              const txRes = await markOrderPaid({
                db,
                uid: found.uid,
                orderId: found.orderId,
                reference: found.orderData.paymentTracker,
                providerName: activeProvider.name,
                paymentMode: "SAFEPAY_VERIFIED",
                sessionManager,
                logger,
              });
              found.orderData = txRes.orderData || found.orderData;
            }
          }

          const totalAmount = Math.max(0, Math.round(Number(found.orderData?.amount ?? found.orderData?.totalAmount ?? 0)));
          const paidAmount = Math.max(0, Math.round(Number(found.orderData?.paidAmount ?? 0)));
          const paid = isOrderPaid(found.orderData);
          return sendJson(res, 200, {
            ok: true,
            orderRef: String(found.orderData?.orderRef || found.orderId),
            status: String(found.orderData?.status || "PENDING"),
            paid,
            paymentStatus: String(found.orderData?.paymentStatus || (paid ? "paid" : "pending")),
            trustLevel: String(found.orderData?.trustLevel || "UNCONFIRMED"),
            totalAmount,
            paidAmount,
            remainingAmount: Math.max(0, totalAmount - paidAmount),
            paymentRef: String(found.orderData?.paymentRef || ""),
            paymentProvider: String(found.orderData?.paymentProvider || ""),
            paymentMode: String(found.orderData?.paymentMode || ""),
          });
        }

        // 6. On-site receipt image / SMS / TID proof verification: POST /pay/<payToken>/verify-proof
        const verifyMatch = pathname.match(/^\/pay\/([a-f0-9]{64,128})\/verify-proof$/i);
        if (method === "POST" && verifyMatch) {
          const payToken = verifyMatch[1];
          const found = await findOrderByPayToken(db, payToken);
          if (!found) {
            return sendJson(res, 404, { ok: false, error: "Payment link not found" });
          }
          if (isOrderPaid(found.orderData)) {
            return sendJson(res, 200, {
              ok: true,
              paid: true,
              alreadyPaid: true,
              verdict: "SAFE",
              transactionId: String(found.orderData?.paymentRef || ""),
              summaryEn: "This order is already confirmed PAID!",
            });
          }
          if (isOrderExpired(found.orderData)) {
            return sendJson(res, 410, {
              ok: false,
              error: "This payment link has expired. Please message the shop on WhatsApp for a new link.",
            });
          }

          const body = await readJsonBody(req, 6 * 1024 * 1024);
          const imageBase64 = String(body?.imageBase64 || "").trim();
          const mimeType = String(body?.mimeType || "image/jpeg").trim();
          const smsText = String(body?.smsText || "").trim();
          const transactionId = String(body?.transactionId || "").trim();
          if (imageBase64.length > 6_000_000) {
            return sendJson(res, 413, { ok: false, error: "Image payload is too large (max ~4.5 MB)" });
          }

          const shopProfile = await loadShopProfileDoc(db, found.uid);
          const effectiveEnv = resolveEffectiveEnv(found.uid);
          const verification = await verifyPaymentProof({
            db,
            uid: found.uid,
            shopProfile,
            order: { id: found.orderId, ...found.orderData },
            imageBase64,
            mimeType,
            smsText,
            transactionIdInput: transactionId,
            source: "WEB_CHECKOUT",
            env: effectiveEnv,
            fetchImpl,
            aiRunner,
            sessionManager,
            logger,
          });

          const statusCode =
            verification.outcome === "ai_unavailable"
              ? 503
              : verification.verdict === "SCAM_ALERT"
              ? 422
              : 200;
          return sendJson(res, statusCode, verification);
        }

        // 7. Initiate Online Safepay / Hosted / Demo Checkout: POST /pay/<payToken>/safepay
        const safepayInitMatch = pathname.match(/^\/pay\/([a-f0-9]{64,128})\/safepay$/i);
        if (method === "POST" && safepayInitMatch) {
          const payToken = safepayInitMatch[1];
          const found = await findOrderByPayToken(db, payToken);
          if (!found) {
            return sendHtml(
              res,
              404,
              "Payment Link Not Found",
              "Payment Link Not Found",
              "This payment link is invalid or unavailable."
            );
          }
          if (isOrderPaid(found.orderData)) {
            const shopProfile = await loadShopProfileDoc(db, found.uid);
            return sendHtml(
              res,
              409,
              "Order Already Paid",
              "Order Already Paid",
              "This order has already been paid. Thank you!",
              {},
              null,
              "",
              { tone: "ok", order: { id: found.orderId, ...found.orderData }, shopProfile }
            );
          }
          if (isOrderExpired(found.orderData)) {
            return sendHtml(
              res,
              410,
              "Payment Link Expired",
              "Payment Link Expired",
              "This payment link has expired. Please message the shop on WhatsApp for a new link."
            );
          }

          const rawReqBody = await readRawBody(req, 16 * 1024).catch(() => Buffer.alloc(0));
          const parsedReqBody = parseBodyByContentType(rawReqBody, req.headers["content-type"]) || {};
          const requestedMode = String(parsedReqBody.mode || url.searchParams.get("mode") || "")
            .trim()
            .toLowerCase();

          const effectiveEnv = resolveEffectiveEnv(found.uid);
          const activeProvider = paymentProvider || resolveProvider(effectiveEnv);
          const publicUrl = resolveRequestPublicUrl(req, effectiveEnv);
          const hasOnlineGateway = Boolean(paymentProvider) || hasConfiguredOnlinePayment(effectiveEnv);
          const demoAllowed = isDemoCheckoutEnabled(effectiveEnv);

          if (!publicUrl) {
            logger.error?.("Cannot create checkout session because PUBLIC_URL is not configured.");
            return renderPortalForOrder({
              req,
              res,
              statusCode: 503,
              found,
              payToken,
              effectiveEnv,
              safepayInitError:
                "Online checkout is temporarily unavailable because tunnel URL is starting up. You can pay via direct transfer and verify on-site below.",
            });
          }

          if ((requestedMode === "demo" && demoAllowed) || !hasOnlineGateway) {
            if (demoAllowed) {
              const demoSession = createDemoCheckoutSession(
                { id: found.orderId, ...found.orderData, payToken },
                { publicUrl, env: effectiveEnv }
              );
              await recordOrderTracker(db, {
                uid: found.uid,
                orderId: found.orderId,
                trackerToken: demoSession.trackerToken,
                providerName: demoSession.provider,
              });
              return sendRedirect(res, demoSession.redirectUrl);
            }
            return renderPortalForOrder({
              req,
              res,
              statusCode: 200,
              found,
              payToken,
              effectiveEnv,
              safepayInitError: "Online Safepay keys are not configured. Please use direct wallet/bank transfer below.",
            });
          }

          let payment;
          try {
            payment = await activeProvider.createPayment(
              { id: found.orderId, ...found.orderData },
              { publicUrl }
            );
          } catch (payErr) {
            logger.error?.(`createPayment failed for order ${found.orderId}: ${payErr?.message || payErr}`);
            // Return 503 rather than 502 so Cloudflare Quick Tunnels pass the fallback HTML page through intact.
            return renderPortalForOrder({
              req,
              res,
              statusCode: 503,
              found,
              payToken,
              effectiveEnv,
              safepayInitError: demoAllowed
                ? "Safepay hosted gateway could not start right now. Use 'Launch Safepay Demo Card / Wallet UI' right below or verify a direct wallet transfer."
                : "Safepay online checkout could not start right now. You can retry Safepay or verify a direct wallet transfer right below.",
            });
          }

          await recordOrderTracker(db, {
            uid: found.uid,
            orderId: found.orderId,
            trackerToken: payment.trackerToken,
            providerName: payment.provider,
          });

          if (payment.formAction && payment.formFields) {
            return sendAutoPostFormHtml(res, payment.formAction, payment.formFields);
          }
          return sendRedirect(res, payment.redirectUrl);
        }

        // 8. Interactive Buyer Checkout Portal: HEAD/GET /pay/<payToken>
        const tokenMatch = pathname.match(/^\/pay\/([a-f0-9]{64,128})$/i);
        if ((method === "GET" || method === "HEAD") && tokenMatch) {
          const payToken = tokenMatch[1];
          if (!isValidPayTokenFormat(payToken)) {
            if (method === "HEAD") {
              res.writeHead(404, { ...HTML_SECURITY_HEADERS });
              res.end();
              return;
            }
            return sendHtml(
              res,
              404,
              "Invalid Payment Link",
              "Invalid Payment Link",
              "This payment link is invalid or unavailable."
            );
          }

          const found = await findOrderByPayToken(db, payToken);
          if (!found) {
            if (method === "HEAD") {
              res.writeHead(404, { ...HTML_SECURITY_HEADERS });
              res.end();
              return;
            }
            return sendHtml(
              res,
              404,
              "Payment Link Not Found",
              "Payment Link Not Found",
              "This payment link is invalid or unavailable."
            );
          }

          if (method === "HEAD") {
            res.writeHead(200, { ...HTML_SECURITY_HEADERS });
            res.end();
            return;
          }

          // WhatsApp / social link-preview crawlers fetch the URL automatically when a message arrives.
          // Return lightweight Open Graph metadata without creating a Safepay checkout tracker.
          const ua = String(req.headers["user-agent"] || "");
          if (/WhatsApp|facebookexternalhit|Facebot|TelegramBot|Twitterbot|Slackbot/i.test(ua)) {
            const orderRef = String(found.orderData?.orderRef || found.orderId || "").trim();
            const amt = Math.max(0, Math.round(Number(found.orderData?.amount ?? found.orderData?.totalAmount ?? 0)));
            const title = orderRef ? `Pay Order ${orderRef} | Seller Shield` : "Seller Shield Secure Payment";
            const desc = amt > 0
              ? `Complete your payment of Rs. ${amt.toLocaleString("en-US")} PKR securely.`
              : "Tap to complete your payment securely.";
            const previewHtml = `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <title>${escapeHtml(title)}</title>
  <meta property="og:title" content="${escapeHtml(title)}" />
  <meta property="og:description" content="${escapeHtml(desc)}" />
  <meta property="og:type" content="website" />
</head>
<body><p>${escapeHtml(desc)}</p></body>
</html>`;
            res.writeHead(200, { ...HTML_SECURITY_HEADERS });
            res.end(previewHtml);
            return;
          }

          const effectiveEnv = resolveEffectiveEnv(found.uid);
          let activeProvider = provider;
          if (!paymentProvider) {
            try {
              activeProvider = resolveProvider(effectiveEnv);
            } catch {
              // Keep default provider
            }
          }

          if (isOrderPaid(found.orderData)) {
            const shopProfile = await loadShopProfileDoc(db, found.uid);
            return sendHtml(
              res,
              409,
              "Order Already Paid",
              "Order Already Paid",
              "This order has already been paid. Thank you!",
              {},
              null,
              "",
              {
                tone: "ok",
                order: { id: found.orderId, ...found.orderData },
                shopProfile,
                paymentRef: found.orderData?.paymentRef || "",
              }
            );
          }

          // Revisit protection: if a prior checkout tracker already settled in Safepay before webhook arrived, confirm now.
          if (
            found.orderData?.paymentTracker &&
            typeof activeProvider.verifyTrackerStatus === "function"
          ) {
            const existingCheck = await activeProvider
              .verifyTrackerStatus(found.orderData.paymentTracker)
              .catch(() => null);
            if (existingCheck?.paid === true) {
              const txRes = await markOrderPaid({
                db,
                uid: found.uid,
                orderId: found.orderId,
                reference: found.orderData.paymentTracker,
                providerName: activeProvider.name,
                paymentMode: "SAFEPAY_VERIFIED",
                sessionManager,
                logger,
              });
              const paidOrder = txRes.orderData || found.orderData;
              const shopProfile = await loadShopProfileDoc(db, found.uid);
              return sendHtml(
                res,
                200,
                "Payment Confirmed",
                "Payment Confirmed",
                `Thank you! Order ${paidOrder.orderRef || found.orderId} is marked paid. You will receive confirmation on WhatsApp.`,
                {},
                null,
                "",
                {
                  tone: "ok",
                  order: { id: found.orderId, ...paidOrder },
                  shopProfile,
                  paymentRef: found.orderData.paymentTracker,
                  paymentMode: "Safepay Verified",
                }
              );
            }
          }

          if (isOrderExpired(found.orderData)) {
            return sendHtml(
              res,
              410,
              "Payment Link Expired",
              "Payment Link Expired",
              "This payment link has expired. Please message the shop on WhatsApp for a new link."
            );
          }

          // Optional direct jump to Safepay when explicitly requested via ?direct=safepay
          if (url.searchParams.get("direct") === "safepay") {
            const publicUrl = resolveRequestPublicUrl(req, effectiveEnv);
            if (!publicUrl) {
              return renderPortalForOrder({
                req,
                res,
                statusCode: 503,
                found,
                payToken,
                effectiveEnv,
                safepayInitError: "Online checkout is temporarily unavailable. Pay directly below.",
              });
            }
            const hasOnlineGateway = Boolean(paymentProvider) || hasConfiguredOnlinePayment(effectiveEnv);
            if (hasOnlineGateway) {
              try {
                const payment = await activeProvider.createPayment(
                  { id: found.orderId, ...found.orderData },
                  { publicUrl }
                );
                await recordOrderTracker(db, {
                  uid: found.uid,
                  orderId: found.orderId,
                  trackerToken: payment.trackerToken,
                  providerName: payment.provider,
                });
                if (payment.formAction && payment.formFields) {
                  return sendAutoPostFormHtml(res, payment.formAction, payment.formFields);
                }
                return sendRedirect(res, payment.redirectUrl);
              } catch (payErr) {
                logger.error?.(`Direct Safepay init failed for ${found.orderId}: ${payErr?.message || payErr}`);
                return renderPortalForOrder({
                  req,
                  res,
                  statusCode: 503,
                  found,
                  payToken,
                  effectiveEnv,
                  safepayInitError: "Unable to start Safepay checkout right now. Use direct verification below or retry.",
                });
              }
            }
          }

          return renderPortalForOrder({
            req,
            res,
            statusCode: 200,
            found,
            payToken,
            effectiveEnv,
          });
        }

        return sendHtml(
          res,
          404,
          "Not Found",
          "Payment Link Not Found",
          "This payment link is invalid or unavailable."
        );
      } catch (err) {
        logger.error?.(`/pay route error: ${err?.message || err}`);
        if (pathname === "/pay/webhook") {
          return sendJson(res, 500, { ok: false, error: "Internal server error" });
        }
        return sendHtml(
          res,
          500,
          "Payment Error",
          "Unable to Process Payment",
          "Something went wrong starting your payment. Please try again or contact the shop on WhatsApp."
        );
      }
    }

    let authUser;
    try {
      authUser = await authenticateBridgeRequest(req, verifyIdTokenFn);
    } catch (err) {
      return sendJson(res, err.statusCode || 401, {
        ok: false,
        error: err.message || "Unauthorized",
      });
    }

    const uid = authUser.uid;
    const rate = rateLimiter.check(uid);
    if (!rate.allowed) {
      return sendJson(
        res,
        429,
        {
          ok: false,
          error: `Rate limit reached. Try again in ${rate.retryAfterSec}s.`,
          retryAfterSec: rate.retryAfterSec,
        },
        { "Retry-After": String(rate.retryAfterSec) }
      );
    }

    const installId = String(req.headers["x-install-id"] || "").trim().slice(0, 128);

    try {
      if (method === "GET" && pathname === "/status") {
        const status = sessionManager.getStatus(uid, { installId });
        return sendJson(res, 200, {
          ok: true,
          ...status,
        });
      }

      if (method === "POST" && pathname === "/heartbeat") {
        const body = await readJsonBody(req);
        const fcmToken = String(body?.fcmToken || "").trim().slice(0, 512);
        const result = await sessionManager.recordHeartbeat(uid, { installId, fcmToken });
        return sendJson(res, 200, result);
      }

      if (method === "POST" && (pathname === "/link/code" || pathname === "/pair-code")) {
        const body = await readJsonBody(req);
        const phone = body?.phone ?? body?.phoneNumber ?? "";
        const result = await sessionManager.requestPairingCode(uid, phone, { installId });
        return sendJson(res, 200, {
          ok: true,
          code: result.code,
          pairingCode: result.code,
          expiresAtMs: result.expiresAtMs,
          sessionId: result.sessionId || "",
        });
      }

      if (method === "GET" && (pathname === "/link/qr" || pathname === "/qr")) {
        const forceRefresh = url.searchParams.get("refresh") === "1";
        const result = await sessionManager.requestPairingQr(uid, { forceRefresh, installId });
        return sendJson(res, 200, {
          ok: true,
          qr: result.qr,
          expiresAtMs: result.expiresAtMs,
          state: result.state,
          pending: Boolean(result.pending),
          sessionId: result.sessionId || "",
        });
      }

      if (method === "POST" && pathname === "/connect") {
        const status = await sessionManager.connectSeller(uid, { installId });
        return sendJson(res, 200, {
          ok: true,
          ...status,
        });
      }

      if (method === "POST" && pathname === "/disconnect") {
        await sessionManager.disconnectSeller(uid, { installId });
        return sendJson(res, 200, {
          ok: true,
          state: "disconnected",
        });
      }

      if (method === "POST" && pathname === "/reset") {
        await sessionManager.resetSellerSession(uid, { installId });
        return sendJson(res, 200, {
          ok: true,
          state: "disconnected",
        });
      }

      if (method === "POST" && pathname === "/test-reply") {
        const body = await readJsonBody(req);
        const phone = body?.phone ?? body?.phoneNumber ?? "";
        const text = body?.text ?? body?.message ?? "";
        const result = await sessionManager.sendTestReply(uid, phone, text);
        return sendJson(res, 200, {
          ok: true,
          ...result,
        });
      }

      if (method === "POST" && pathname === "/logs/clear") {
        const deleted = await sessionManager.clearSellerLogs(uid);
        return sendJson(res, 200, {
          ok: true,
          deleted,
        });
      }

      if (method === "GET" && pathname === "/whitelist") {
        const status = sessionManager.getStatus(uid, { installId });
        return sendJson(res, 200, {
          ok: true,
          whitelistedNumbers: status.whitelistedNumbers || [],
        });
      }

      if (method === "POST" && pathname === "/whitelist") {
        const body = await readJsonBody(req);
        const rawNumbers = body?.numbers ?? body?.whitelistedNumbers ?? [];
        const whitelistedNumbers = await sessionManager.updateWhitelistedNumbers(uid, rawNumbers);
        return sendJson(res, 200, {
          ok: true,
          whitelistedNumbers,
        });
      }

      if (method === "GET" && pathname === "/behavior") {
        const status = sessionManager.getStatus(uid, { installId });
        return sendJson(res, 200, {
          ok: true,
          botInstructions: status.botInstructions || "",
          dailyCap: status.dailyCap,
          repliesPerMinCap: status.repliesPerMinCap,
          customerHourlyCap: status.customerHourlyCap,
          delayMinMs: status.delayMinMs,
          delayMaxMs: status.delayMaxMs,
        });
      }

      if (method === "POST" && pathname === "/behavior") {
        const body = await readJsonBody(req);
        const updated = await sessionManager.updateBotBehavior(uid, body || {});
        return sendJson(res, 200, {
          ok: true,
          ...updated,
        });
      }

      if (method === "GET" && pathname === "/payment-config") {
        const effectiveEnv = resolveEffectiveEnv(uid);
        const aiProviders = getConfiguredAiProviders(env);
        return sendJson(res, 200, {
          ok: true,
          ...buildPublicPaymentStatusView(effectiveEnv, aiProviders),
        });
      }

      if (method === "POST" && pathname === "/ai") {
        const body = await readJsonBody(req, 7 * 1024 * 1024);
        const out = await executeAiTask({
          body,
          authMode: "firebase_id_token",
          env,
          fetchImpl,
          aiRunner,
        });
        return sendJson(res, out.statusCode, out.payload);
      }

      if (method === "POST" && pathname === "/payment-config") {
        const body = await readJsonBody(req);
        saveSellerPaymentConfig(uid, body || {}, dataRootDir);
        const effectiveEnv = resolveEffectiveEnv(uid);
        const aiProviders = getConfiguredAiProviders(env);
        return sendJson(res, 200, {
          ok: true,
          ...buildPublicPaymentStatusView(effectiveEnv, aiProviders),
        });
      }

      return sendJson(res, 404, { ok: false, error: "Not found" });
    } catch (err) {
      const code = Number(err?.statusCode) || 500;
      return sendJson(res, code, {
        ok: false,
        error: err instanceof Error ? err.message : "Internal bridge error",
      });
    }
  };
}

export function createBridgeHttpServer(deps) {
  const handler = createBridgeRequestHandler(deps);
  return http.createServer((req, res) => {
    handler(req, res).catch((err) => {
      if (!res.headersSent) {
        sendJson(res, 500, { ok: false, error: err?.message || "Unexpected error" });
      }
    });
  });
}
