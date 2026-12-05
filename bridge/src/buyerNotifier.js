import { sanitizeOutput } from "../../backend/src/sanitizer.js";
import { resolveOrderBuyerTargetJid } from "./phoneUtils.js";

/**
 * Formats the buyer notification text for PAID or PARTIAL orders.
 */
export function buildOrderStatusBuyerMessage(order = {}, allowedEmojis = "") {
  const status = String(order.status || "").trim().toUpperCase();
  const orderRef = String(order.orderRef || "").trim();
  const total = Math.max(0, Math.round(Number(order.totalAmount || 0)));
  const paid = Math.max(0, Math.round(Number(order.paidAmount || 0)));
  const remaining = Math.max(0, total - paid);
  const customerName = String(order.customerName || "Customer").trim().slice(0, 60);

  if (status === "PAID") {
    const raw = `Assalam-o-Alaikum ${customerName}! Payment of Rs. ${total.toLocaleString("en-US")} for ${orderRef} is confirmed PAID. Thank you, we're getting your order ready!`;
    return sanitizeOutput(raw, allowedEmojis);
  }

  if (status === "PARTIAL") {
    const raw = `Assalam-o-Alaikum ${customerName}! Received Rs. ${paid.toLocaleString("en-US")} for ${orderRef}. Remaining balance is Rs. ${remaining.toLocaleString("en-US")}.`;
    return sanitizeOutput(raw, allowedEmojis);
  }

  return "";
}

/**
 * Processes a single Firestore order snapshot for buyer notification.
 * Strictly skips isSynthetic=true orders, non-PAID/PARTIAL statuses, and already-sent notices.
 */
export async function processNotifyBuyerOrder({
  orderId,
  orderData,
  orderRefDoc,
  allowedEmojis = "",
  sendMessageFn,
  rateGuard,
  sentKeys = new Set(),
  nowMs = Date.now(),
}) {
  if (!orderData || typeof orderData !== "object") {
    return { sent: false, reason: "empty_order" };
  }

  // CRITICAL: Synthetic/Sandbox orders must NEVER trigger a real WhatsApp message
  if (orderData.isSynthetic === true) {
    return { sent: false, reason: "synthetic_order_ignored" };
  }

  if (orderData.notifyBuyer !== true) {
    return { sent: false, reason: "notify_flag_false" };
  }

  const status = String(orderData.status || "").trim().toUpperCase();
  if (status !== "PAID" && status !== "PARTIAL") {
    return { sent: false, reason: "unsupported_status" };
  }

  const dedupeKey = `${orderId}_${status}`;
  if (sentKeys.has(dedupeKey)) {
    return { sent: false, reason: "already_sent_once" };
  }

  const buyerTargetJid = resolveOrderBuyerTargetJid(orderData);
  if (!buyerTargetJid) {
    return { sent: false, reason: "invalid_customer_phone" };
  }

  if (rateGuard) {
    if (orderData.customerJid && buyerTargetJid && orderData.customerJid !== buyerTargetJid) {
      rateGuard.linkCustomerAlias?.(orderData.customerJid, buyerTargetJid);
    }
    const cap = rateGuard.canSendReply(buyerTargetJid, nowMs);
    if (!cap.allowed) {
      return { sent: false, reason: cap.reason || "rate_capped" };
    }
  }

  const messageText = buildOrderStatusBuyerMessage(orderData, allowedEmojis);
  if (!messageText) {
    return { sent: false, reason: "empty_message_text" };
  }

  // Mark sent before dispatching to guarantee at-most-once even across overlapping snapshot events
  sentKeys.add(dedupeKey);

  try {
    if (rateGuard) {
      await rateGuard.waitHumanDelay();
    }
    await sendMessageFn(buyerTargetJid, messageText);
    if (rateGuard) {
      rateGuard.recordReplySent(buyerTargetJid, Date.now());
    }
    await orderRefDoc.update({
      notifyBuyer: false,
      updatedAt: new Date(),
    });
    return { sent: true, jid: buyerTargetJid, status };
  } catch (err) {
    sentKeys.delete(dedupeKey);
    throw err;
  }
}

/**
 * Starts a low-read Firestore listener on users/{uid}/orders where notifyBuyer == true.
 * Should only be attached while the seller's WhatsApp session is CONNECTED.
 */
export function startBuyerNotificationListener({
  db,
  uid,
  getAllowedEmojis,
  sendMessageFn,
  rateGuard,
  logger = console,
  resubscribeDelayMs = 5_000,
}) {
  const sentKeys = new Set();
  const inFlight = new Set();
  let stopped = false;
  let unsubscribe = null;
  let retryTimer = null;

  const query = db
    .collection("users")
    .doc(uid)
    .collection("orders")
    .where("notifyBuyer", "==", true);

  const attach = () => {
    if (stopped) return;
    try {
      unsubscribe = query.onSnapshot(
        (snapshot) => {
          if (stopped) return;
          const changes = typeof snapshot?.docChanges === "function" ? snapshot.docChanges() : [];
          changes.forEach((change) => {
            if (change.type === "removed") return;
            const doc = change.doc;
            if (!doc?.id || inFlight.has(doc.id)) return;
            inFlight.add(doc.id);

            Promise.resolve()
              .then(() =>
                processNotifyBuyerOrder({
                  orderId: doc.id,
                  orderData: doc.data(),
                  orderRefDoc: doc.ref,
                  allowedEmojis: typeof getAllowedEmojis === "function" ? getAllowedEmojis() : "",
                  sendMessageFn,
                  rateGuard,
                  sentKeys,
                })
              )
              .catch((err) => {
                logger.error?.(
                  `[buyerNotifier:${uid}] Failed order ${doc.id}: ${err?.message || err}`
                );
              })
              .finally(() => {
                inFlight.delete(doc.id);
              });
          });
        },
        (err) => {
          logger.error?.(`[buyerNotifier:${uid}] Listener error: ${err?.message || err}`);
          try {
            unsubscribe?.();
          } catch {
            // Ignore cleanup errors
          }
          unsubscribe = null;
          if (!stopped && !retryTimer) {
            retryTimer = setTimeout(() => {
              retryTimer = null;
              attach();
            }, resubscribeDelayMs);
            retryTimer.unref?.();
          }
        }
      );
    } catch (err) {
      logger.error?.(`[buyerNotifier:${uid}] Attach failed: ${err?.message || err}`);
      if (!stopped && !retryTimer) {
        retryTimer = setTimeout(() => {
          retryTimer = null;
          attach();
        }, resubscribeDelayMs);
        retryTimer.unref?.();
      }
    }
  };

  attach();

  return () => {
    stopped = true;
    if (retryTimer) {
      clearTimeout(retryTimer);
      retryTimer = null;
    }
    try {
      unsubscribe?.();
    } catch {
      // Ignore cleanup errors
    }
    unsubscribe = null;
  };
}
