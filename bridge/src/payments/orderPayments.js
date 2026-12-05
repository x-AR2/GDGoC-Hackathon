import crypto from "node:crypto";

export const PAY_LINK_TTL_MS = 24 * 60 * 60 * 1000;

export function generatePayToken() {
  return crypto.randomBytes(32).toString("hex");
}

export function isValidPayTokenFormat(token) {
  return typeof token === "string" && /^[a-f0-9]{64,128}$/i.test(token.trim());
}

export function toMillis(val) {
  if (!val) return 0;
  if (typeof val === "number") return Number.isFinite(val) ? val : 0;
  if (val instanceof Date) return val.getTime();
  if (typeof val.toDate === "function") return val.toDate().getTime();
  if (typeof val._seconds === "number") return val._seconds * 1000;
  if (typeof val.seconds === "number") return val.seconds * 1000;
  if (typeof val === "string") {
    const parsed = Date.parse(val);
    return Number.isFinite(parsed) ? parsed : 0;
  }
  return 0;
}

export function isOrderPaid(orderData = {}) {
  const status = String(orderData.status || "").trim().toUpperCase();
  const payStatus = String(orderData.paymentStatus || "").trim().toLowerCase();
  return status === "PAID" || payStatus === "paid";
}

export function isOrderExpired(orderData = {}, nowMs = Date.now()) {
  const explicitExpiryMs = toMillis(orderData.paymentExpiresAt) || toMillis(orderData.expiresAt);
  if (explicitExpiryMs > 0) {
    return nowMs > explicitExpiryMs;
  }
  const createdMs = toMillis(orderData.createdAt);
  if (createdMs > 0) {
    return nowMs > createdMs + PAY_LINK_TTL_MS;
  }
  return false;
}

export async function findOrderByPayToken(db, rawToken) {
  const token = String(rawToken || "").trim();
  if (!db || !isValidPayTokenFormat(token)) return null;

  const linkSnap = await db.collection("payment_links").doc(token).get();
  if (linkSnap.exists) {
    const linkData = linkSnap.data() || {};
    const uid = String(linkData.uid || "").trim();
    const orderId = String(linkData.orderId || "").trim();
    if (uid && orderId) {
      const orderRefDoc = db.collection("users").doc(uid).collection("orders").doc(orderId);
      const orderSnap = await orderRefDoc.get();
      if (orderSnap.exists) {
        return { uid, orderId, orderRefDoc, orderData: orderSnap.data() || {} };
      }
    }
  }

  if (typeof db.collectionGroup === "function") {
    const querySnap = await db.collectionGroup("orders").where("payToken", "==", token).limit(1).get();
    if (!querySnap.empty) {
      const doc = querySnap.docs[0];
      const data = doc.data() || {};
      const uid = String(data.userId || doc.ref?.parent?.parent?.id || "").trim();
      return { uid, orderId: doc.id, orderRefDoc: doc.ref, orderData: data };
    }
  }

  return null;
}

export async function findOrderByReference(db, { orderId = "", reference = "" } = {}) {
  if (!db) return null;
  const cleanRef = String(reference || "").trim();
  const cleanOrderId = String(orderId || "").trim();

  if (cleanRef) {
    const trackerSnap = await db.collection("payment_trackers").doc(cleanRef).get();
    if (trackerSnap.exists) {
      const tData = trackerSnap.data() || {};
      const uid = String(tData.uid || "").trim();
      const targetOrderId = String(tData.orderId || "").trim();
      if (uid && targetOrderId) {
        const orderRefDoc = db.collection("users").doc(uid).collection("orders").doc(targetOrderId);
        const orderSnap = await orderRefDoc.get();
        if (orderSnap.exists) {
          return { uid, orderId: targetOrderId, orderRefDoc, orderData: orderSnap.data() || {} };
        }
      }
    }
  }

  if (cleanRef && typeof db.collectionGroup === "function") {
    const byTracker = await db.collectionGroup("orders").where("paymentTracker", "==", cleanRef).limit(1).get();
    if (!byTracker.empty) {
      const doc = byTracker.docs[0];
      const data = doc.data() || {};
      const uid = String(data.userId || doc.ref?.parent?.parent?.id || "").trim();
      return { uid, orderId: doc.id, orderRefDoc: doc.ref, orderData: data };
    }
  }

  if (cleanOrderId && typeof db.collectionGroup === "function") {
    const byRef = await db.collectionGroup("orders").where("orderRef", "==", cleanOrderId).limit(1).get();
    if (!byRef.empty) {
      const doc = byRef.docs[0];
      const data = doc.data() || {};
      const uid = String(data.userId || doc.ref?.parent?.parent?.id || "").trim();
      return { uid, orderId: doc.id, orderRefDoc: doc.ref, orderData: data };
    }
  }

  return null;
}

export async function recordOrderTracker(db, { uid, orderId, trackerToken, providerName }) {
  if (!db || !uid || !orderId || !trackerToken) return;
  const now = new Date();
  await Promise.all([
    db.collection("users").doc(uid).collection("orders").doc(orderId).update({
      paymentTracker: String(trackerToken),
      paymentProvider: String(providerName || ""),
      updatedAt: now,
    }),
    db.collection("payment_trackers").doc(String(trackerToken)).set({
      uid,
      orderId,
      provider: String(providerName || ""),
      createdAt: now,
    }),
  ]);
}

export async function recordOrderAttemptStatus(db, { uid, orderId, paymentStatus }) {
  if (!db || !uid || !orderId) return;
  const orderRefDoc = db.collection("users").doc(uid).collection("orders").doc(orderId);
  const snap = await orderRefDoc.get();
  if (!snap.exists) return;
  const data = snap.data() || {};
  if (isOrderPaid(data)) return;
  await orderRefDoc.update({
    paymentStatus: String(paymentStatus || "cancelled"),
    updatedAt: new Date(),
  });
}

/**
 * Atomically and idempotently marks an order PAID in Firestore using a transaction,
 * then sends the WhatsApp confirmation to the buyer and notification to the seller.
 */
export async function markOrderPaid({
  db,
  uid,
  orderId,
  reference = "",
  providerName = "",
  paymentMode = "",
  evidenceId = "",
  sessionManager = null,
  logger = console,
}) {
  if (!db || !uid || !orderId) {
    return { ok: false, reason: "invalid_order_target" };
  }

  const orderRefDoc = db.collection("users").doc(uid).collection("orders").doc(orderId);
  const runTx =
    typeof db.runTransaction === "function"
      ? (fn) => db.runTransaction(fn)
      : async (fn) => {
          const fakeTx = {
            get: (ref) => ref.get(),
            update: (ref, fields) => ref.update(fields),
          };
          return fn(fakeTx);
        };

  const txResult = await runTx(async (tx) => {
    const snap = await tx.get(orderRefDoc);
    if (!snap.exists) {
      return { ok: false, reason: "order_not_found" };
    }
    const existing = snap.data() || {};
    if (isOrderPaid(existing)) {
      return { ok: true, alreadyPaid: true, orderData: existing };
    }

    const nowDate = new Date();
    const finalAmount = Math.max(0, Math.round(Number(existing.amount ?? existing.totalAmount ?? 0)));
    const prevEvidenceIds = Array.isArray(existing.evidenceIds) ? existing.evidenceIds : [];
    const mergedEvidenceIds = evidenceId
      ? Array.from(new Set([...prevEvidenceIds, String(evidenceId)])).slice(0, 20)
      : prevEvidenceIds;

    const updates = {
      status: "PAID",
      paymentStatus: "paid",
      verified: true,
      paidAmount: finalAmount,
      trustLevel: "VERIFIED",
      evidenceIds: mergedEvidenceIds,
      paymentRef: String(reference || existing.paymentRef || ""),
      paymentProvider: String(providerName || existing.paymentProvider || ""),
      ...(paymentMode ? { paymentMode: String(paymentMode) } : {}),
      paidAt: nowDate,
      notifyBuyer: false,
      updatedAt: nowDate,
    };

    tx.update(orderRefDoc, updates);
    return {
      ok: true,
      alreadyPaid: false,
      orderData: { ...existing, ...updates },
    };
  });

  if (!txResult.ok || txResult.alreadyPaid) {
    return txResult;
  }

  let delivery = { buyerSent: false, sellerSent: false };
  // Send immediate WhatsApp confirmation to buyer and notification to seller on first transition to PAID.
  if (sessionManager && typeof sessionManager.notifyOrderPaid === "function") {
    try {
      delivery = await sessionManager.notifyOrderPaid(uid, orderId, txResult.orderData);
      if (!delivery?.buyerSent) {
        // Fallback: flag notifyBuyer=true so buyerNotifier delivers once seller WhatsApp reconnects.
        await orderRefDoc.update({ notifyBuyer: true, updatedAt: new Date() }).catch(() => {});
      }
    } catch (err) {
      logger.error?.(`[payment:${orderId}] WhatsApp post-payment notify error: ${err?.message || err}`);
      await orderRefDoc.update({ notifyBuyer: true, updatedAt: new Date() }).catch(() => {});
    }
  }

  return { ...txResult, delivery };
}
