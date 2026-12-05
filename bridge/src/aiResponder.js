import { runOpenRouterChain } from "../../backend/src/openrouter.js";
import { sanitizeOutput, segmentGraphemes, isEmojiCluster } from "../../backend/src/sanitizer.js";
import {
  buildConfirmedOrderInvoiceText,
  buildPaymentLink,
  computeCheckCode,
  detectCustomerLanguage,
  detectDirectCustomerLanguage,
  fuzzyMatchCatalogProduct,
  generateOrderRef,
  parseCustomerOrderMessage,
  reconcileOrderAgainstCatalogue,
  sortCatalogueDeterministically,
} from "../../backend/src/orderReconciler.js";
import { normalizeCustomerKey, normalizeWhitelistedNumbers, resolveOrderCustomerPhone } from "./phoneUtils.js";
import { readPublicUrl } from "./config.js";
import { generatePayToken, isOrderExpired, isOrderPaid, PAY_LINK_TTL_MS } from "./payments/orderPayments.js";

const GREETING_IDLE_GAP_MS = 12 * 60 * 60 * 1000;
const SESSION_HISTORY_LIMIT = 10;
const MAX_CACHED_SESSIONS = 1000;

function formatPkrNumber(amount) {
  return Math.round(Number(amount) || 0).toLocaleString("en-US");
}

function limitEmojis(text, maxEmojis = 1) {
  const clusters = segmentGraphemes(String(text || ""));
  let seen = 0;
  const out = [];
  for (const ch of clusters) {
    if (isEmojiCluster(ch)) {
      if (seen >= maxEmojis) continue;
      seen += 1;
    }
    out.push(ch);
  }
  return out.join("").replace(/[ \t]{2,}/g, " ").trim();
}

function stripRepeatedGreeting(text = "") {
  return String(text || "")
    .replace(
      /^(?:assalam[\s-]*o?[\s-]*alaikum|walaikum\s*assalam|aoa|salam|hello|hi|hey|welcome\s+to\s+[^.!?\n]+)[!,.\s]*(?:welcome\s+to\s+[^.!?\n]+[!,.\s]*)?/i,
      ""
    )
    .trim();
}

function toSafeSessionDocId(customerKey) {
  const cleaned = String(customerKey || "unknown").replace(/[^a-zA-Z0-9_-]/g, "_");
  return cleaned.slice(0, 120) || "unknown";
}

function parseLanguageChoice(rawText = "") {
  const raw = String(rawText || "").trim();
  if (!raw) return "";
  const lower = raw.toLowerCase();

  if (
    /^(?:switch\s+to\s+|in\s+|reply\s+in\s+|speak\s+in\s+)?urdu(?:\s+mein|\s+please)?[.!]*$/i.test(lower) ||
    /^(?:اردو|اردو\s*میں)[.!۔]*$/.test(raw)
  ) {
    return "ur";
  }
  if (
    /^(?:switch\s+to\s+|in\s+|reply\s+in\s+|speak\s+in\s+)?(?:english|eng)(?:\s+please)?[.!]*$/i.test(lower)
  ) {
    return "en";
  }
  if (
    /^(?:switch\s+to\s+|in\s+|reply\s+in\s+|speak\s+in\s+)?roman(?:\s*urdu)?(?:\s+mein|\s+please)?[.!]*$/i.test(lower)
  ) {
    return "roman_ur";
  }
  return "";
}

function formatCartItemsSummary(cart = []) {
  return (Array.isArray(cart) ? cart : [])
    .map((c) => `${c.qty}x ${c.name}`)
    .join(", ");
}

function computeCartTotal(cart = []) {
  return (Array.isArray(cart) ? cart : []).reduce(
    (sum, c) => sum + Math.round(Number(c.unit_price) || 0) * Math.max(1, Number(c.qty) || 1),
    0
  );
}

function formatCartBreakdown(cart = []) {
  const total = computeCartTotal(cart);
  if (cart.length === 1) {
    const item = cart[0];
    return `${item.qty}x ${item.name} = Rs. ${formatPkrNumber(total)}`;
  }
  const parts = cart.map(
    (c) => `${c.qty}x ${c.name} (Rs. ${formatPkrNumber(c.unit_price * c.qty)})`
  );
  return `${parts.join(", ")} = Rs. ${formatPkrNumber(total)}`;
}

/**
 * Handles 1-on-1 buyer messages for a single seller using Firestore shop_profile & catalogue,
 * per-customer persistent session state, deterministic cart & order state machine,
 * shared /backend OpenRouter model chain + sanitizer + orderReconciler.
 */
export class SellerAiResponder {
  constructor({
    db,
    uid,
    env = process.env,
    profileRefreshMs = 5 * 60 * 1000,
    fetchImpl = fetch,
    openRouterRunner = runOpenRouterChain,
    onProfileUpdated = null,
    onOwnerEscalation = null,
  }) {
    this.db = db;
    this.uid = uid;
    this.env = env;
    this.profileRefreshMs = profileRefreshMs;
    this.fetchImpl = fetchImpl;
    this.openRouterRunner = openRouterRunner;
    this.onProfileUpdated = typeof onProfileUpdated === "function" ? onProfileUpdated : null;
    this.onOwnerEscalation = typeof onOwnerEscalation === "function" ? onOwnerEscalation : null;

    this.cachedAtMs = 0;
    this.shopProfile = null;
    this.catalogue = [];
    this._loadPromise = null;
    this._unsubProfile = null;
    this._unsubCatalogue = null;
    this.customerSessions = new Map();
  }

  _normalizeShopProfile(profileData = {}) {
    return {
      shopName: String(profileData.shopName || "").trim(),
      whatsappNumber: String(profileData.whatsappNumber || "").trim(),
      paymentMethod: String(profileData.paymentMethod || "EASYPAISA").trim(),
      accountTitle: String(profileData.accountTitle || "").trim(),
      accountNumber: String(profileData.accountNumber || "").trim(),
      greetingMessage: String(profileData.greetingMessage || "").trim(),
      allowedEmojis: String(profileData.allowedEmojis || "").slice(0, 40),
      botActive: Boolean(profileData.botActive),
      whitelistedNumbers: normalizeWhitelistedNumbers(profileData.whitelistedNumbers || []),
      botInstructions: String(profileData.botInstructions || "").trim().slice(0, 600),
      botDailyCap:
        profileData.botDailyCap != null && Number.isFinite(Number(profileData.botDailyCap))
          ? Math.min(5000, Math.max(1, Math.round(Number(profileData.botDailyCap))))
          : null,
      botRepliesPerMin:
        profileData.botRepliesPerMin != null && Number.isFinite(Number(profileData.botRepliesPerMin))
          ? Math.min(120, Math.max(1, Math.round(Number(profileData.botRepliesPerMin))))
          : null,
      botCustomerHourlyCap:
        profileData.botCustomerHourlyCap != null &&
        Number.isFinite(Number(profileData.botCustomerHourlyCap))
          ? Math.min(500, Math.max(1, Math.round(Number(profileData.botCustomerHourlyCap))))
          : null,
      botDelayMinMs:
        profileData.botDelayMinMs != null && Number.isFinite(Number(profileData.botDelayMinMs))
          ? Math.min(30_000, Math.max(0, Math.round(Number(profileData.botDelayMinMs))))
          : null,
      botDelayMaxMs:
        profileData.botDelayMaxMs != null && Number.isFinite(Number(profileData.botDelayMaxMs))
          ? Math.min(60_000, Math.max(0, Math.round(Number(profileData.botDelayMaxMs))))
          : null,
    };
  }

  startListeners() {
    if (!this.db || typeof this.db.collection !== "function") return;
    const userDoc = this.db.collection("users").doc(this.uid);
    const profileRef = userDoc.collection("shop_profile").doc("config");
    const catalogueCol = userDoc.collection("catalogue");

    if (!this._unsubProfile && typeof profileRef.onSnapshot === "function") {
      try {
        this._unsubProfile = profileRef.onSnapshot(
          (snap) => {
            const data = snap.exists ? snap.data() || {} : {};
            const prevActive = this.shopProfile?.botActive;
            this.shopProfile = this._normalizeShopProfile(data);
            this.cachedAtMs = Date.now();
            this.onProfileUpdated?.(this.shopProfile);
            if (prevActive !== this.shopProfile.botActive) {
              console.info?.(
                `[aiResponder:${this.uid}] shop_profile updated (botActive=${this.shopProfile.botActive}, shopName=${this.shopProfile.shopName ? "set" : "empty"})`
              );
            }
          },
          (err) => {
            console.warn?.(
              `[aiResponder:${this.uid}] shop_profile snapshot error: ${err?.message || err}`
            );
            this.cachedAtMs = 0;
            this._unsubProfile = null;
          }
        );
      } catch {
        this._unsubProfile = null;
      }
    }

    if (!this._unsubCatalogue && typeof catalogueCol.onSnapshot === "function") {
      try {
        this._unsubCatalogue = catalogueCol.onSnapshot(
          (snap) => {
            const items = [];
            snap.forEach((doc) => {
              const d = doc.data() || {};
              items.push({
                id: doc.id,
                name: String(d.name || "").trim(),
                pricePkr: Number(d.pricePkr || 0),
                category: String(d.category || "").trim(),
                description: String(d.description || "").trim(),
                available: d.available !== false,
              });
            });
            this.catalogue = sortCatalogueDeterministically(items);
            this.cachedAtMs = Date.now();
          },
          (err) => {
            console.warn?.(
              `[aiResponder:${this.uid}] catalogue snapshot error: ${err?.message || err}`
            );
            this.cachedAtMs = 0;
            this._unsubCatalogue = null;
          }
        );
      } catch {
        this._unsubCatalogue = null;
      }
    }
  }

  stopListeners() {
    if (typeof this._unsubProfile === "function") {
      try {
        this._unsubProfile();
      } catch {
        // Ignore listener unsubscribe error
      }
      this._unsubProfile = null;
    }
    if (typeof this._unsubCatalogue === "function") {
      try {
        this._unsubCatalogue();
      } catch {
        // Ignore listener unsubscribe error
      }
      this._unsubCatalogue = null;
    }
  }

  _resolveCanonicalSessionKey(remoteJid = "", senderPhoneJid = "") {
    return (
      normalizeCustomerKey(senderPhoneJid) ||
      normalizeCustomerKey(remoteJid) ||
      String(remoteJid || "").trim() ||
      "_unknown"
    );
  }

  async _loadCustomerSession(customerKey, aliasKey = "", nowMs = Date.now()) {
    let session = this.customerSessions.get(customerKey);
    if (!session && aliasKey && aliasKey !== customerKey && this.customerSessions.has(aliasKey)) {
      session = { ...this.customerSessions.get(aliasKey), customerKey };
      this.customerSessions.delete(aliasKey);
      this.customerSessions.set(customerKey, session);
    }

    if (!session && this.db && typeof this.db.collection === "function") {
      try {
        const docId = toSafeSessionDocId(customerKey);
        const snap = await this.db
          .collection("users")
          .doc(this.uid)
          .collection("bot_sessions")
          .doc(docId)
          .get();
        if (snap?.exists) {
          const data = snap.data() || {};
          session = {
            customerKey,
            greeted: Boolean(data.greeted),
            lastMessageAtMs: Number(data.lastMessageAtMs || 0),
            pendingCart: Array.isArray(data.pendingCart) ? data.pendingCart : [],
            state: String(data.state || "idle"),
            lastOrderRef: String(data.lastOrderRef || ""),
            lastOrderId: String(data.lastOrderId || ""),
            lastOrderItems: Array.isArray(data.lastOrderItems) ? data.lastOrderItems : [],
            lastOrderTotal: Number(data.lastOrderTotal || 0),
            awaitingQtyForItem: data.awaitingQtyForItem || null,
            replacingOrderId: String(data.replacingOrderId || ""),
            replacingOrderRef: String(data.replacingOrderRef || ""),
            language: String(data.language || "en"),
            languageSelected: Boolean(data.languageSelected),
            awaitingLanguageChoice: Boolean(data.awaitingLanguageChoice),
            history: Array.isArray(data.history) ? data.history.slice(-SESSION_HISTORY_LIMIT) : [],
          };
        }
      } catch {
        // Non-fatal: continue with in-memory session when mock/unavailable DB
      }
    }

    if (!session) {
      session = {
        customerKey,
        greeted: false,
        lastMessageAtMs: 0,
        pendingCart: [],
        state: "idle",
        lastOrderRef: "",
        lastOrderId: "",
        lastOrderItems: [],
        lastOrderTotal: 0,
        awaitingQtyForItem: null,
        replacingOrderId: "",
        replacingOrderRef: "",
        language: "en",
        languageSelected: false,
        awaitingLanguageChoice: false,
        history: [],
      };
    }

    const idleExpired =
      session.lastMessageAtMs > 0 &&
      nowMs - session.lastMessageAtMs >= GREETING_IDLE_GAP_MS;
    if (idleExpired) {
      session.greeted = false;
      session.languageSelected = false;
      session.awaitingLanguageChoice = false;
      if (session.state === "building_cart" || session.state === "awaiting_confirmation") {
        session.pendingCart = [];
        session.awaitingQtyForItem = null;
        session.replacingOrderId = "";
        session.replacingOrderRef = "";
        session.state = "idle";
      }
    }

    this.customerSessions.set(customerKey, session);
    return session;
  }

  async _saveCustomerSession(session, nowMs = Date.now()) {
    if (!session || !session.customerKey) return;
    session.lastMessageAtMs = nowMs;
    session.history = (Array.isArray(session.history) ? session.history : []).slice(
      -SESSION_HISTORY_LIMIT
    );

    if (this.customerSessions.size >= MAX_CACHED_SESSIONS && !this.customerSessions.has(session.customerKey)) {
      const oldestKey = this.customerSessions.keys().next().value;
      if (oldestKey !== undefined) this.customerSessions.delete(oldestKey);
    }
    this.customerSessions.set(session.customerKey, session);

    if (this.db && typeof this.db.collection === "function") {
      try {
        const docId = toSafeSessionDocId(session.customerKey);
        const colRef = this.db.collection("users").doc(this.uid).collection("bot_sessions");
        const docRef = colRef?.doc?.(docId);
        if (docRef && typeof docRef.set === "function") {
          await docRef.set(
            {
              customerKey: session.customerKey,
              greeted: Boolean(session.greeted),
              lastMessageAtMs: session.lastMessageAtMs,
              pendingCart: session.pendingCart,
              state: session.state,
              lastOrderRef: session.lastOrderRef || "",
              lastOrderId: session.lastOrderId || "",
              lastOrderItems: session.lastOrderItems || [],
              lastOrderTotal: Number(session.lastOrderTotal || 0),
              awaitingQtyForItem: session.awaitingQtyForItem || null,
              replacingOrderId: session.replacingOrderId || "",
              replacingOrderRef: session.replacingOrderRef || "",
              language: session.language || "en",
              languageSelected: Boolean(session.languageSelected),
              awaitingLanguageChoice: Boolean(session.awaitingLanguageChoice),
              history: session.history,
              updatedAt: new Date(nowMs),
            },
            { merge: true }
          );
        }
      } catch {
        // Non-fatal: in-memory cache remains authoritative
      }
    }
  }

  async _lookupCustomerOrder({ session, remoteJid = "", senderPhoneJid = "", orderRefHint = "" }) {
    if (!this.db || typeof this.db.collection !== "function") return null;
    const ordersCol = this.db.collection("users").doc(this.uid).collection("orders");

    if (session?.lastOrderId && !orderRefHint && typeof ordersCol.doc === "function") {
      try {
        const snap = await ordersCol.doc(session.lastOrderId).get();
        if (snap?.exists) {
          const data = snap.data() || {};
          const isCancelled =
            String(data.status || "").toUpperCase() === "EXPIRED" &&
            String(data.paymentStatus || "").toLowerCase() === "cancelled";
          if (!isCancelled) {
            return { id: snap.id || session.lastOrderId, data, ref: ordersCol.doc(session.lastOrderId) };
          }
        }
      } catch {
        // Fall through to collection scan
      }
    }

    try {
      const snap = await ordersCol.get();
      if (!snap?.docs?.length) return null;
      const phoneDigits = resolveOrderCustomerPhone({ senderPn: senderPhoneJid, remoteJid }).replace(/\D+/g, "");
      const tail10 = phoneDigits.length >= 10 ? phoneDigits.slice(-10) : phoneDigits;
      const jidNorm = String(remoteJid || "").trim().toLowerCase();
      const refHintUpper = String(orderRefHint || "").trim().toUpperCase();

      const candidates = [];
      for (const doc of snap.docs) {
        const d = doc.data() || {};
        const docRef = String(d.orderRef || "").trim().toUpperCase();
        if (refHintUpper && docRef === refHintUpper) {
          return { id: doc.id, data: d, ref: doc.ref || ordersCol.doc(doc.id) };
        }
        const docJid = String(d.customerJid || "").trim().toLowerCase();
        const docPhone = String(d.customerPhone || "").replace(/\D+/g, "");
        const matchesCustomer =
          (jidNorm && docJid && docJid === jidNorm) ||
          (tail10 && docPhone.length >= 10 && docPhone.slice(-10) === tail10);
        if (!matchesCustomer) continue;
        const isCancelled =
          String(d.status || "").toUpperCase() === "EXPIRED" &&
          String(d.paymentStatus || "").toLowerCase() === "cancelled";
        if (isCancelled) continue;
        const createdMs =
          d.createdAt instanceof Date
            ? d.createdAt.getTime()
            : typeof d.createdAt?.toMillis === "function"
            ? d.createdAt.toMillis()
            : 0;
        candidates.push({ id: doc.id, data: d, ref: doc.ref || ordersCol.doc(doc.id), createdMs });
      }
      if (candidates.length === 0) return null;
      candidates.sort((a, b) => b.createdMs - a.createdMs);
      return candidates[0];
    } catch {
      return null;
    }
  }

  async _cancelUnpaidOrder(orderId, nowMs = Date.now()) {
    if (!this.db || !orderId) return { cancelled: false, reason: "missing_order" };
    try {
      const docRef = this.db.collection("users").doc(this.uid).collection("orders").doc(orderId);
      const snap = await docRef.get();
      if (!snap?.exists) return { cancelled: false, reason: "not_found" };
      const data = snap.data() || {};
      if (isOrderPaid(data)) {
        return { cancelled: false, reason: "already_paid", orderData: data };
      }
      await docRef.update({
        status: "EXPIRED",
        paymentStatus: "cancelled",
        paymentExpiresAt: new Date(nowMs - 1000),
        expiresAt: new Date(nowMs - 1000),
        updatedAt: new Date(nowMs),
      });
      return { cancelled: true, orderData: data };
    } catch (err) {
      return { cancelled: false, reason: err?.message || "update_failed" };
    }
  }

  _buildCatalogueListText(availableItems = []) {
    return sortCatalogueDeterministically(availableItems)
      .map((item) => `• *${item.name}* - Rs. ${formatPkrNumber(item.pricePkr)}`)
      .join("\n");
  }

  _isLlmReplySafe({
    replyText = "",
    availableItems = [],
    pendingCart = [],
    lastOrderTotal = 0,
    expectedOrderRef = "",
    orderConfirmed = false,
    botInstructions = "",
    allowedItemNames = null,
  }) {
    const text = String(replyText || "").trim();
    if (!text) return false;

    const refsInReply = text.match(/\bSK-[A-Z0-9]{4,10}\b/gi) || [];
    for (const ref of refsInReply) {
      if (!expectedOrderRef || ref.toUpperCase() !== expectedOrderRef.toUpperCase()) {
        return false;
      }
    }

    if (!orderConfirmed) {
      if (/\b(?:your\s+order\s+(?:is|has\s+been)\s+(?:confirmed|booked)|order\s+ref:|total\s+to\s+pay:)\b/i.test(text)) {
        return false;
      }
    }

    const allowedNumbers = new Set();
    for (const item of availableItems) {
      allowedNumbers.add(Math.round(Number(item.pricePkr) || 0));
    }
    for (const c of pendingCart) {
      const unit = Math.round(Number(c.unit_price) || 0);
      const qty = Math.max(1, Number(c.qty) || 1);
      allowedNumbers.add(unit);
      allowedNumbers.add(unit * qty);
    }
    if (pendingCart.length > 0) {
      allowedNumbers.add(computeCartTotal(pendingCart));
    }
    if (lastOrderTotal > 0) {
      allowedNumbers.add(Math.round(lastOrderTotal));
    }
    for (const m of String(botInstructions || "").matchAll(/\b\d[\d,]*\b/g)) {
      const n = Number.parseInt(m[0].replace(/,/g, ""), 10);
      if (Number.isFinite(n)) allowedNumbers.add(n);
    }

    const moneyMatches = [
      ...text.matchAll(/(?:rs\.?|pkr)\s*([\d,]+)/gi),
      ...text.matchAll(/([\d,]+)\s*(?:rs\.?|pkr)\b/gi),
    ];
    for (const m of moneyMatches) {
      const num = Number.parseInt(String(m[1] || "").replace(/,/g, ""), 10);
      if (Number.isFinite(num) && !allowedNumbers.has(num)) {
        return false;
      }
    }

    const allowedSet = Array.isArray(allowedItemNames)
      ? new Set(allowedItemNames.map((n) => String(n || "").trim().toLowerCase()).filter(Boolean))
      : orderConfirmed && pendingCart.length > 0
      ? new Set(pendingCart.map((c) => String(c.name || "").trim().toLowerCase()).filter(Boolean))
      : null;

    if (allowedSet) {
      const lowerText = text.toLowerCase();
      for (const item of availableItems) {
        const itemNameLower = String(item.name || "").trim().toLowerCase();
        if (itemNameLower && !allowedSet.has(itemNameLower) && lowerText.includes(itemNameLower)) {
          return false;
        }
      }
    }

    return true;
  }

  _formatFriendlyReply({
    rawText,
    shouldGreetNow,
    customerName = "",
    allowedEmojis = "",
    preserveLlmGreeting = false,
    language = "en",
  }) {
    let body = String(rawText || "").trim();
    const hasUrduGreeting = /^(?:آداب|السلام\s*علیکم|وعلیکم\s*السلام|خوش\s+آمدید|سلام)/.test(body);
    const hasLatinGreeting = /^(?:assalam|walaikum|salam|aoa)\b/i.test(body);
    const hasAnyGreeting = hasUrduGreeting || hasLatinGreeting || /^(?:hi+|hello+|hey+|welcome)\b/i.test(body);

    if (!shouldGreetNow) {
      body = stripRepeatedGreeting(body) || body;
    } else if (preserveLlmGreeting && hasAnyGreeting) {
      // Keep the LLM's natural opening greeting without prepending a second greeting.
    } else if (!hasUrduGreeting && !hasLatinGreeting) {
      body = body.replace(/^(?:hi+|hello+|hey+)[!,.\s]*/i, "").trim() || body;
      const cleanName = sanitizeOutput(customerName || "", "").trim();
      const validName =
        cleanName && !/^(?:buyer|customer|whatsapp\s+buyer|unknown)$/i.test(cleanName)
          ? cleanName.split(/\s+/)[0]
          : "";
      const greet =
        language === "ur"
          ? validName
            ? `السلام علیکم ${validName}!`
            : "السلام علیکم!"
          : validName
          ? `Assalam-o-Alaikum ${validName}!`
          : "Assalam-o-Alaikum!";
      body = `${greet} ${body}`;
    }
    const sanitized = sanitizeOutput(body, allowedEmojis);
    return limitEmojis(sanitized, 1).slice(0, 1500);
  }

  _buildCatalogueFallbackReply({ shopName, text, availableItems, allowedEmojis, shouldGreetNow = false }) {
    const sorted = sortCatalogueDeterministically(availableItems);
    const listText = sorted
      .map((item) => `- ${item.name}: Rs. ${Math.round(item.pricePkr)} PKR`)
      .join("\n");
    const intro = shouldGreetNow
      ? `Assalam-o-Alaikum! Welcome to ${shopName}. Here's what we have:`
      : "Here's what we have:";
    const raw = `${intro}\n${listText}\nLet me know what catches your eye!`;
    return limitEmojis(sanitizeOutput(raw, allowedEmojis), 1);
  }

  async loadSellerData(forceRefresh = false, nowMs = Date.now()) {
    // When botActive is cached as false, re-check after 3s so enabling the switch in the app
    // takes effect on the next incoming message even if the Firestore listener was delayed.
    const effectiveTtlMs = this.shopProfile?.botActive ? this.profileRefreshMs : Math.min(this.profileRefreshMs, 3_000);
    if (!forceRefresh && this.shopProfile && nowMs - this.cachedAtMs < effectiveTtlMs) {
      return { shopProfile: this.shopProfile, catalogue: this.catalogue, source: "cache" };
    }
    if (!forceRefresh && this._loadPromise) {
      return this._loadPromise;
    }

    const fetchSellerSnapshots = async () => {
      const userDoc = this.db.collection("users").doc(this.uid);
      return Promise.all([
        userDoc.collection("shop_profile").doc("config").get(),
        userDoc.collection("catalogue").get(),
      ]);
    };

    const run = async () => {
      try {
        let profileSnap;
        let catalogueSnap;
        try {
          [profileSnap, catalogueSnap] = await fetchSellerSnapshots();
        } catch (firstErr) {
          if (this.shopProfile) {
            throw firstErr;
          }
          await new Promise((r) => setTimeout(r, 300));
          [profileSnap, catalogueSnap] = await fetchSellerSnapshots();
        }

        const profileData = profileSnap.exists ? profileSnap.data() || {} : {};
        const catalogueItems = [];
        catalogueSnap.forEach((doc) => {
          const d = doc.data() || {};
          catalogueItems.push({
            id: doc.id,
            name: String(d.name || "").trim(),
            pricePkr: Number(d.pricePkr || 0),
            category: String(d.category || "").trim(),
            description: String(d.description || "").trim(),
            available: d.available !== false,
          });
        });

        this.shopProfile = this._normalizeShopProfile(profileData);
        this.catalogue = sortCatalogueDeterministically(catalogueItems);
        this.cachedAtMs = nowMs;
        this.onProfileUpdated?.(this.shopProfile);
        this.startListeners();

        return { shopProfile: this.shopProfile, catalogue: this.catalogue, source: "firestore" };
      } catch (err) {
        if (this.shopProfile) {
          console.warn?.(
            `[aiResponder:${this.uid}] Firestore refresh failed (${err?.message || err}); using cached profile & catalogue.`
          );
          return { shopProfile: this.shopProfile, catalogue: this.catalogue, source: "cache" };
        }
        throw err;
      }
    };

    const promise = run().finally(() => {
      if (this._loadPromise === promise) {
        this._loadPromise = null;
      }
    });
    this._loadPromise = promise;
    return promise;
  }

  async _persistConfirmedOrderAndBuildReply({
    shopProfile,
    reconciled,
    introReply,
    remoteJid,
    senderPhoneJid,
    customerName,
    customerNameDetected = "",
    language = "en",
    nowMs = Date.now(),
    modelUsed = "",
  }) {
    const orderRef = generateOrderRef();
    const checkCode = await computeCheckCode(
      orderRef,
      reconciled.totalAmountPkr,
      shopProfile.accountNumber
    );
    const payToken = generatePayToken();
    // Read PUBLIC_URL dynamically at send time because cloudflared tunnel URL changes on restart.
    const publicUrl = readPublicUrl(this.env);
    const paymentLink = publicUrl
      ? `${publicUrl}/pay/${payToken}`
      : buildPaymentLink({
          shopProfile,
          orderRef,
          amountPkr: reconciled.totalAmountPkr,
          itemSummary: reconciled.itemsSummary,
          checkCode,
        });
    if (!publicUrl) {
      console.warn?.(
        `[aiResponder:${this.uid}] PUBLIC_URL is not set; falling back to manual wa.me link for order ${orderRef}.`
      );
    }

    const buyerPhone = resolveOrderCustomerPhone({
      senderPn: senderPhoneJid,
      remoteJid,
    });
    const buyerDisplayName =
      sanitizeOutput(customerNameDetected || customerName || "WhatsApp Buyer", "")
        .slice(0, 100) || "WhatsApp Buyer";

    const nowDate = new Date(nowMs);
    const expiresDate = new Date(nowMs + PAY_LINK_TTL_MS);
    const orderDoc = {
      userId: this.uid,
      customerName: buyerDisplayName,
      customerPhone: buyerPhone,
      customerJid: String(remoteJid || "").trim().slice(0, 120),
      itemNote: reconciled.itemsSummary.slice(0, 200),
      orderRef,
      source: "WHATSAPP_BOT",
      paymentLink: paymentLink.slice(0, 300),
      verified: false,
      totalAmount: reconciled.totalAmountPkr,
      amount: reconciled.totalAmountPkr,
      currency: "PKR",
      paidAmount: 0,
      status: "PENDING",
      paymentStatus: "pending",
      payToken,
      paymentRef: "",
      paidAt: null,
      paymentExpiresAt: expiresDate,
      expiresAt: expiresDate,
      evidenceIds: [],
      trustLevel: "UNCONFIRMED",
      notifyBuyer: false,
      isSynthetic: false,
      createdAt: nowDate,
      updatedAt: nowDate,
    };

    let createdRef = null;
    try {
      createdRef = await this.db
        .collection("users")
        .doc(this.uid)
        .collection("orders")
        .add(orderDoc);
    } catch {
      await new Promise((r) => setTimeout(r, 250));
      try {
        createdRef = await this.db
          .collection("users")
          .doc(this.uid)
          .collection("orders")
          .add(orderDoc);
      } catch (err) {
        console.error?.(
          `[aiResponder:${this.uid}] Failed to persist order ${orderRef}: ${err?.message || err}`
        );
        const shopLabel = sanitizeOutput(shopProfile.shopName || "our shop", "") || "our shop";
        const trimmedIntro = String(introReply || "").trim();
        const fallbackNotice =
          `Thanks! I've noted your order for ${reconciled.itemsSummary} ` +
          `(Total: Rs. ${Math.round(reconciled.totalAmountPkr)}). ` +
          `${shopLabel} hit a brief system hiccup making the link, so the owner will confirm with you shortly.`;
        return {
          shouldReply: true,
          replyText: (trimmedIntro ? `${trimmedIntro}\n\n${fallbackNotice}` : fallbackNotice).slice(0, 1500),
          orderCreated: null,
          modelUsed,
        };
      }
    }

    const linkDocPayload = {
      uid: this.uid,
      orderId: createdRef.id,
      createdAt: nowDate,
      expiresAt: expiresDate,
    };
    try {
      await this.db.collection("payment_links").doc(payToken).set(linkDocPayload);
    } catch {
      await new Promise((r) => setTimeout(r, 200));
      await this.db.collection("payment_links").doc(payToken).set(linkDocPayload).catch((err) => {
        console.warn?.(
          `[aiResponder:${this.uid}] payment_links index write failed for ${orderRef}: ${err?.message || err}`
        );
      });
    }

    const invoiceText = buildConfirmedOrderInvoiceText({
      introReply,
      shopProfile,
      orderRef,
      checkCode,
      itemsSummary: reconciled.itemsSummary,
      totalAmountPkr: reconciled.totalAmountPkr,
      paymentLink,
      language,
    });

    return {
      shouldReply: true,
      replyText: limitEmojis(invoiceText, 1),
      orderCreated: {
        id: createdRef.id,
        ...orderDoc,
        checkCode,
        hasPublicPayLink: Boolean(publicUrl),
      },
      modelUsed,
    };
  }

  _mergeItemsIntoCart(existingCart = [], newItems = [], { additive = false } = {}) {
    const cart = additive ? existingCart.map((c) => ({ ...c })) : [];
    for (const entry of newItems) {
      const item = entry.item;
      if (!item) continue;
      const itemId = String(item.id || item.name);
      const qty = Math.max(1, Math.min(50, Math.round(Number(entry.quantity) || 1)));
      const unitPrice = Math.round(Number(item.pricePkr) || 0);
      const idx = cart.findIndex((c) => c.item_id === itemId);
      if (idx >= 0) {
        cart[idx].qty = additive ? Math.min(50, cart[idx].qty + qty) : qty;
      } else {
        cart.push({
          item_id: itemId,
          name: String(item.name).trim(),
          qty,
          unit_price: unitPrice,
        });
      }
    }
    return cart;
  }

  async _resolveTurnPlan({
    effectiveIntent,
    resolvedItems,
    resolvedAmbiguous,
    det,
    session,
    availableItems,
    text,
    remoteJid,
    senderPhoneJid,
    displayCustomerName,
    shopName,
    nowMs,
    onLog,
  }) {
    const lang = session.language || "en";
    const pickText = ({ ur, roman, en }) =>
      lang === "ur" ? ur : lang === "roman_ur" ? roman : en;

    // 1. Complaints / Order Issues / Post-order Changes & Cancellations
    const isPostOrderChangeOrCancel =
      (effectiveIntent === "cancel" || effectiveIntent === "change") &&
      session.pendingCart.length === 0 &&
      (Boolean(session.lastOrderRef) ||
        Boolean(session.lastOrderId) ||
        session.state === "awaiting_payment" ||
        session.state === "order_issue");

    if (effectiveIntent === "complaint" || isPostOrderChangeOrCancel) {
      const refHintMatch = String(text || "").match(/\b(SK-[A-Z0-9]{4,10})\b/i);
      const foundOrder = await this._lookupCustomerOrder({
        session,
        remoteJid,
        senderPhoneJid,
        orderRefHint: refHintMatch ? refHintMatch[1] : session.lastOrderRef,
      });

      if (foundOrder && isOrderPaid(foundOrder.data)) {
        session.state = "order_issue";
        const refLabel = String(foundOrder.data.orderRef || session.lastOrderRef || foundOrder.id);
        const escalationPayload = {
          orderId: foundOrder.id,
          orderRef: refLabel,
          itemNote: String(foundOrder.data.itemNote || ""),
          totalAmount: Number(foundOrder.data.totalAmount || foundOrder.data.amount || 0),
          customerName: displayCustomerName || String(foundOrder.data.customerName || "Customer"),
          customerPhone: String(foundOrder.data.customerPhone || remoteJid || ""),
          issueText: String(text || "").trim().slice(0, 300),
        };
        onLog?.({
          level: "warn",
          step: "owner_escalation",
          message: `Paid order ${refLabel} flagged by customer for owner review`,
        });
        try {
          await this.onOwnerEscalation?.(escalationPayload);
        } catch {
          // Non-fatal
        }

        return {
          type: "ESCALATE_PAID_ORDER",
          refLabel,
          escalationPayload,
          allowedItemNames: [],
          turnGuidance: `Apologize warmly and let the customer know order ${refLabel} has already been paid, so you've notified the shop owner right away to sort it out for them (1-2 short sentences).`,
          fallbackText: pickText({
            ur: `دلی معذرت! آرڈر ${refLabel} کی ادائیگی پہلے ہی مکمل ہو چکی ہے، اس لیے میں نے دکان کے مالک کو فوراً اطلاع دے دی ہے۔ وہ ابھی آپ سے رابطہ کر کے یہ معاملہ حل کر دیں گے۔`,
            roman: `Dili maazrat! Order ${refLabel} ki adaiygi pehle hi mukammal ho chuki hai, is liye main ne dukaan ke malik ko foran ittila de di hai. Woh abhi aap se rabta kar ke isay durust kar dein ge.`,
            en: `I'm really sorry about that! Order ${refLabel} has already been paid, so I've let the shop owner know right away and they'll reach out shortly to sort it out.`,
          }),
        };
      }

      if (foundOrder && !isOrderPaid(foundOrder.data)) {
        const oldRef = String(foundOrder.data.orderRef || session.lastOrderRef || foundOrder.id);
        if (det.isCancel && resolvedItems.length === 0) {
          await this._cancelUnpaidOrder(foundOrder.id, nowMs);
          session.pendingCart = [];
          session.awaitingQtyForItem = null;
          session.replacingOrderId = "";
          session.replacingOrderRef = "";
          session.lastOrderRef = "";
          session.lastOrderId = "";
          session.state = "idle";

          return {
            type: "CANCELLED_UNPAID_ORDER",
            oldRef,
            orderCancelled: { id: foundOrder.id, orderRef: oldRef },
            allowedItemNames: [],
            turnGuidance: `Confirm warmly in 1-2 short sentences that unpaid order ${oldRef} is cancelled and they can order again anytime.`,
            fallbackText: pickText({
              ur: `کوئی حرج نہیں! آپ کا غیر ادا شدہ آرڈر ${oldRef} منسوخ کر دیا گیا ہے۔ جب بھی نیا آرڈر دینا ہو، ضرور فرمائیے۔`,
              roman: `Koi harj nahi! Aap ka ghair-ada shuda order ${oldRef} mansookh kar diya gaya hai. Jab bhi naya order dena ho, zaroor farmaiye.`,
              en: `No worries at all! I've cancelled your unpaid order ${oldRef}. Let me know anytime if you'd like to place a new one.`,
            }),
          };
        }

        session.replacingOrderId = foundOrder.id;
        session.replacingOrderRef = oldRef;

        if (resolvedItems.length > 0) {
          const missingQtyItem = resolvedItems.find((r) => !r.qtySpecified);
          if (missingQtyItem) {
            session.awaitingQtyForItem = {
              id: missingQtyItem.item.id,
              name: missingQtyItem.item.name,
              pricePkr: missingQtyItem.item.pricePkr,
            };
            session.state = "order_issue";
            return {
              type: "ASK_QTY",
              item: missingQtyItem.item,
              allowedItemNames: [missingQtyItem.item.name],
              turnGuidance: `Apologize briefly for the mix-up and ask warmly how many ${missingQtyItem.item.name} (Rs. ${formatPkrNumber(missingQtyItem.item.pricePkr)} each) they would like.`,
              fallbackText: pickText({
                ur: `معذرت خواہ ہیں! میں ابھی درست کر دیتا ہوں۔ آپ کو ${missingQtyItem.item.name} کی کتنی تعداد درکار ہے؟`,
                roman: `Maazrat chahte hain! Main abhi durust kar deta hoon. Aap ko ${missingQtyItem.item.name} ki kitni tadad darkar hai?`,
                en: `Sorry about that mix-up! Let's fix it right away. How many ${missingQtyItem.item.name} would you like?`,
              }),
            };
          }

          session.pendingCart = this._mergeItemsIntoCart([], resolvedItems, { additive: false });
          session.awaitingQtyForItem = null;
          session.state = "awaiting_confirmation";
          const breakdown = formatCartBreakdown(session.pendingCart);
          const cartTotal = computeCartTotal(session.pendingCart);
          const cartItemNames = session.pendingCart.map((c) => c.name);
          return {
            type: "REPLACE_ORDER_CART",
            oldRef,
            breakdown,
            cartTotal,
            cartItemNames,
            allowedItemNames: cartItemNames,
            turnGuidance: `Apologize briefly for the mix-up and confirm the updated cart: ${breakdown}. Ask them to reply *Confirm* to replace unpaid order ${oldRef}. Mention "${breakdown}", "${oldRef}", and "Confirm".`,
            fallbackText: pickText({
              ur: `معذرت خواہ ہیں! آپ کا آرڈر درست کر دیا گیا ہے: ${breakdown}۔ پچھلا آرڈر (${oldRef}) تبدیل کرنے کے لیے *تصدیق* یا *Confirm* لکھ دیں۔`,
              roman: `Maazrat chahte hain! Aap ka order tabdeel kar diya gaya hai: ${breakdown}. Purana order (${oldRef}) badalne ke liye *Confirm* likh dein.`,
              en: `Sorry about that! I've updated your order to ${breakdown}. Reply *Confirm* to replace order ${oldRef} with this one.`,
            }),
          };
        }

        if (resolvedAmbiguous.length > 0) {
          const candidates = resolvedAmbiguous[0].candidates;
          const opts = candidates
            .map((c) => `${c.name} (Rs. ${formatPkrNumber(c.pricePkr)})`)
            .join(", ");
          session.state = "order_issue";
          return {
            type: "CLARIFY_AMBIGUOUS",
            candidates,
            allowedItemNames: candidates.map((c) => c.name),
            turnGuidance: `Apologize briefly and ask which item they meant from these options: ${opts}.`,
            fallbackText: pickText({
              ur: `معذرت خواہ ہیں! ان میں سے آپ کو کون سی شے درکار تھی: ${opts}؟`,
              roman: `Maazrat chahte hain! In mein se kaunsi shay darkar thi: ${opts}?`,
              en: `Sorry about that mix-up! Which item did you want instead: ${opts}?`,
            }),
          };
        }

        session.state = "order_issue";
        return {
          type: "ASK_WHAT_TO_CHANGE",
          oldRef,
          allowedItemNames: [],
          turnGuidance: `Apologize warmly and mention unpaid order ${oldRef} currently has "${foundOrder.data.itemNote}". Ask what items and quantity they'd like instead (or they can reply Cancel).`,
          fallbackText: pickText({
            ur: `معذرت خواہ ہیں! آرڈر ${oldRef} میں اس وقت "${foundOrder.data.itemNote}" درج ہے۔ فرمائیے اس میں کیا تبدیلی کرنی ہے، یا منسوخ کرنے کے لیے *منسوخ* لکھ دیں۔`,
            roman: `Maazrat chahte hain! Order ${oldRef} mein is waqt "${foundOrder.data.itemNote}" darj hai. Farmaiye isay kis cheez se tabdeel karna hai, ya *Cancel* likh dein.`,
            en: `Sorry about the mix-up! Order ${oldRef} currently has "${foundOrder.data.itemNote}". Let me know what you'd like instead, or reply *Cancel*.`,
          }),
        };
      }

      if (session.pendingCart.length > 0) {
        const breakdown = formatCartBreakdown(session.pendingCart);
        const cartTotal = computeCartTotal(session.pendingCart);
        const cartItemNames = session.pendingCart.map((c) => c.name);
        return {
          type: "SHOW_CART_FOR_CHANGE",
          breakdown,
          cartTotal,
          allowedItemNames: cartItemNames,
          turnGuidance: `Reassure them warmly! Their current cart has ${breakdown}. Ask what they'd like to change or mention they can reply Cancel.`,
          fallbackText: pickText({
            ur: `کوئی بات نہیں! آپ کے انتخاب میں اس وقت ${breakdown} شامل ہے۔ فرمائیے کیا تبدیلی کرنی ہے، یا *منسوخ* لکھ دیں۔`,
            roman: `Koi harj nahi! Aap ke intikhab mein is waqt ${breakdown} shamil hai. Farmaiye kya tabdeeli karni hai, ya *Cancel* likh dein.`,
            en: `No problem at all! Your cart currently has ${breakdown}. Let me know what you'd like to change, or reply *Cancel*.`,
          }),
        };
      }

      return {
        type: "NO_ACTIVE_ORDER",
        allowedItemNames: [],
        turnGuidance: "Reassure them kindly that there is no active order right now, and ask what they'd like to order.",
        fallbackText: pickText({
          ur: "کوئی حرج نہیں! اس وقت کوئی فعال آرڈر موجود نہیں ہے۔ فرمائیے آپ کیا خریدنا پسند کریں گے؟",
          roman: "Koi harj nahi! Is waqt koi faal order mojood nahi hai. Farmaiye aap kya kharidna pasand karein ge?",
          en: "No worries! There's no active order right now. What would you like to order today?",
        }),
      };
    }

    // 2. Cancel while building cart
    if (effectiveIntent === "cancel") {
      session.pendingCart = [];
      session.awaitingQtyForItem = null;
      session.replacingOrderId = "";
      session.replacingOrderRef = "";
      session.state = "idle";
      return {
        type: "CART_CLEARED",
        allowedItemNames: [],
        turnGuidance: "Confirm warmly in 1 short sentence that their cart is cleared and you're here whenever they need anything.",
        fallbackText: pickText({
          ur: "بالکل درست، آپ کا انتخاب منسوخ کر دیا گیا ہے! جب بھی کسی چیز کی ضرورت ہو، بلا جھجھک فرمائیے۔",
          roman: "Bilkul durust, aap ka intikhab mansookh kar diya gaya hai! Jab bhi kuch darkar ho, zaroor farmaiye.",
          en: "All good, I've cleared your cart! Let me know anytime if you need anything.",
        }),
      };
    }

    // 3. Confirm Order
    if (effectiveIntent === "confirm") {
      if (resolvedAmbiguous.length > 0) {
        const candidates = resolvedAmbiguous[0].candidates;
        const opts = candidates
          .map((c) => `${c.name} (Rs. ${formatPkrNumber(c.pricePkr)})`)
          .join(", ");
        return {
          type: "CLARIFY_AMBIGUOUS",
          candidates,
          allowedItemNames: candidates.map((c) => c.name),
          turnGuidance: `Before booking, ask kindly which option they meant: ${opts}.`,
          fallbackText: pickText({
            ur: `تصدیق کرنے سے پہلے براہ کرم بتا دیں ان میں سے کون سی شے درکار ہے: ${opts}؟`,
            roman: `Tasdeeq karne se pehle farma dein in mein se kaunsi shay pasand hai: ${opts}?`,
            en: `Just before I book that, which one did you mean: ${opts}?`,
          }),
        };
      }

      if (resolvedItems.length > 0) {
        const missingQtyItem = resolvedItems.find((r) => !r.qtySpecified);
        if (missingQtyItem) {
          session.awaitingQtyForItem = {
            id: missingQtyItem.item.id,
            name: missingQtyItem.item.name,
            pricePkr: missingQtyItem.item.pricePkr,
          };
          session.state = "building_cart";
          return {
            type: "ASK_QTY",
            item: missingQtyItem.item,
            allowedItemNames: [missingQtyItem.item.name],
            turnGuidance: `Ask warmly how many ${missingQtyItem.item.name} (Rs. ${formatPkrNumber(missingQtyItem.item.pricePkr)} each) they'd like before booking.`,
            fallbackText: pickText({
              ur: `آپ کو ${missingQtyItem.item.name} کی کتنی تعداد درکار ہے؟ (فی عدد Rs. ${formatPkrNumber(missingQtyItem.item.pricePkr)})`,
              roman: `Aap ko ${missingQtyItem.item.name} ki kitni tadad darkar hai? (Fi adad Rs. ${formatPkrNumber(missingQtyItem.item.pricePkr)})`,
              en: `How many ${missingQtyItem.item.name} would you like? (Rs. ${formatPkrNumber(missingQtyItem.item.pricePkr)} each)`,
            }),
          };
        }
        session.pendingCart = this._mergeItemsIntoCart(session.pendingCart, resolvedItems, {
          additive: false,
        });
      }

      if (session.pendingCart.length === 0) {
        return {
          type: "EMPTY_CART",
          allowedItemNames: [],
          turnGuidance: "Kindly let them know their cart is empty right now, and ask what item and quantity they'd like to order.",
          fallbackText: pickText({
            ur: "آپ کی فہرست ابھی خالی ہے! براہ کرم بتا دیں کون سی شے اور کتنی تعداد میں درکار ہے۔",
            roman: "Aap ki fehrist abhi khali hai! Bara-e-meharbani farma dein kaunsi shay aur kitni tadad mein darkar hai.",
            en: "Your cart is empty right now! Just tell me which item and how many you'd like.",
          }),
        };
      }

      if (session.replacingOrderId) {
        const cancelRes = await this._cancelUnpaidOrder(session.replacingOrderId, nowMs);
        if (!cancelRes.cancelled && cancelRes.reason === "already_paid") {
          session.state = "order_issue";
          const refLabel = session.replacingOrderRef;
          const escalationPayload = {
            orderId: session.replacingOrderId,
            orderRef: refLabel,
            customerName: displayCustomerName,
            issueText: text,
          };
          return {
            type: "ESCALATE_PAID_ORDER",
            refLabel,
            escalationPayload,
            allowedItemNames: [],
            turnGuidance: `Let them know warmly that order ${refLabel} was just paid so you can't cancel it automatically, and you've flagged it for the shop owner to assist.`,
            fallbackText: pickText({
              ur: `معذرت خواہ ہیں! آرڈر ${refLabel} کی ادائیگی ابھی مکمل ہو چکی ہے، اس لیے میں نے دکان کے مالک کو مطلع کر دیا ہے تاکہ وہ آپ کی مدد کر سکیں۔`,
              roman: `Maazrat chahte hain! Order ${refLabel} ki adaiygi abhi mukammal ho chuki hai, is liye main ne dukaan ke malik ko ittila de di hai taake woh aap ki madad kar sakein.`,
              en: `I'm sorry! Order ${refLabel} was just paid, so I can't cancel it automatically. I've flagged it for the shop owner to help you right away.`,
            }),
          };
        }
        session.replacingOrderId = "";
        session.replacingOrderRef = "";
      }

      const reconciled = reconcileOrderAgainstCatalogue({
        orderedItems: session.pendingCart.map((c) => ({
          productName: c.name,
          quantity: c.qty,
        })),
        catalogue: availableItems,
      });

      if (!reconciled) {
        session.pendingCart = [];
        session.state = "idle";
        return {
          type: "ITEMS_UNAVAILABLE",
          allowedItemNames: [],
          turnGuidance: "Apologize politely that those items aren't available anymore, and ask what else they'd like.",
          fallbackText: pickText({
            ur: "معذرت خواہ ہیں، یہ اشیاء فی الحال دستیاب نہیں ہیں۔ فرمائیے کیا کوئی اور شے پسند کریں گے؟",
            roman: "Maazrat chahte hain, yeh ashiya is waqt dastiyab nahi hain. Farmaiye kuch aur pasand karein ge?",
            en: "Sorry, those items aren't available right now! Let me know what else you'd like.",
          }),
        };
      }

      const cartNames = session.pendingCart.map((c) => c.name);
      const firstName = displayCustomerName ? displayCustomerName.split(/\s+/)[0] : "";
      return {
        type: "ORDER_CONFIRMED",
        reconciled,
        orderConfirmed: true,
        allowedItemNames: cartNames,
        turnGuidance: `Customer confirmed ${reconciled.itemsSummary} (Rs. ${formatPkrNumber(reconciled.totalAmountPkr)}). Write ONLY a warm, short 1-sentence thank-you intro (under 15 words). Do NOT include order ref, price breakdown, or payment instructions because the system appends them right below.`,
        fallbackText: pickText({
          ur: `بہت شکریہ${firstName ? ` ${firstName}` : ""}! آپ کے آرڈر کی تصدیق ہو گئی ہے۔`,
          roman: `Bohat shukriya${firstName ? ` ${firstName}` : ""}! Aap ke order ki tasdeeq ho gayi hai.`,
          en: `Thank you${firstName ? ` ${firstName}` : ""}! Your order at ${shopName} is confirmed.`,
        }),
      };
    }

    // 4. Order / Cart Building / Cart Update
    if (effectiveIntent === "order" || effectiveIntent === "change") {
      if (det.invalidQty) {
        return {
          type: "INVALID_QTY",
          allowedItemNames: [],
          turnGuidance: "Kindly ask them how many they'd like (at least 1).",
          fallbackText: pickText({
            ur: "براہ کرم بتا دیں آپ کو کتنی تعداد درکار ہے (کم از کم ۱)؟",
            roman: "Bara-e-meharbani farma dein aap ko kitni tadad darkar hai (kam az kam 1)?",
            en: "Could you share how many you'd like (1 or more)?",
          }),
        };
      }

      if (det.rawQtyOnly !== null && session.awaitingQtyForItem) {
        const targetItem = availableItems.find(
          (it) => it.id === session.awaitingQtyForItem.id || it.name === session.awaitingQtyForItem.name
        );
        if (targetItem) {
          session.pendingCart = this._mergeItemsIntoCart(
            session.pendingCart,
            [{ item: targetItem, quantity: det.rawQtyOnly }],
            { additive: det.isAdditive }
          );
          session.awaitingQtyForItem = null;
          session.state = "awaiting_confirmation";
          const breakdown = formatCartBreakdown(session.pendingCart);
          const cartTotal = computeCartTotal(session.pendingCart);
          const cartItemNames = session.pendingCart.map((c) => c.name);
          return {
            type: "CART_UPDATED",
            breakdown,
            cartTotal,
            cartItemNames,
            allowedItemNames: cartItemNames,
            turnGuidance: `Cart now has: ${breakdown}. Confirm warmly in 1-2 short sentences, include "${breakdown}", and invite them to confirm when ready (or mention they can change anything).`,
            fallbackText: pickText({
              ur: `جی بالکل! ${breakdown}۔ آرڈر پکا کرنے کے لیے *تصدیق* یا *Confirm* لکھ دیں، یا کوئی تبدیلی کرنی ہو تو فرمائیے۔`,
              roman: `Ji bilkul! ${breakdown}. Order ki tasdeeq ke liye *Confirm* likh dein, ya agar kuch tabdeel karna ho to farmaiye.`,
              en: `Got it! ${breakdown}. Reply *Confirm* when you're ready, or let me know if you'd like any changes.`,
            }),
          };
        }
      }

      if (det.rawQtyOnly !== null && session.pendingCart.length === 1 && resolvedItems.length === 0) {
        session.pendingCart[0].qty = det.rawQtyOnly;
        session.state = "awaiting_confirmation";
        const breakdown = formatCartBreakdown(session.pendingCart);
        const cartTotal = computeCartTotal(session.pendingCart);
        const cartItemNames = session.pendingCart.map((c) => c.name);
        return {
          type: "CART_UPDATED",
          breakdown,
          cartTotal,
          cartItemNames,
          allowedItemNames: cartItemNames,
          turnGuidance: `Cart updated to: ${breakdown}. Confirm warmly in 1-2 short sentences, include "${breakdown}", and invite them to confirm when ready.`,
          fallbackText: pickText({
            ur: `تبدیلی کر دی گئی ہے! ${breakdown}۔ آرڈر پکا کرنے کے لیے *تصدیق* یا *Confirm* لکھ دیں، یا مزید کچھ بدلنا ہو تو بتائیں۔`,
            roman: `Tabdeeli kar di gayi hai! ${breakdown}. Order ki tasdeeq ke liye *Confirm* likh dein, ya kuch aur badalna ho to farmaiye.`,
            en: `Updated! ${breakdown}. Reply *Confirm* when you're ready, or let me know if you'd like any changes.`,
          }),
        };
      }

      if (resolvedAmbiguous.length > 0 && resolvedItems.length === 0) {
        const candidates = resolvedAmbiguous[0].candidates;
        const opts = candidates
          .map((c) => `${c.name} (Rs. ${formatPkrNumber(c.pricePkr)})`)
          .join(", ");
        session.state = "building_cart";
        return {
          type: "CLARIFY_AMBIGUOUS",
          candidates,
          allowedItemNames: candidates.map((c) => c.name),
          turnGuidance: `Ask warmly which one they'd like from these matching items: ${opts}.`,
          fallbackText: pickText({
            ur: `ان میں سے آپ کو کون سی شے درکار ہے: ${opts}؟`,
            roman: `In mein se aap ko kaunsi shay pasand hai: ${opts}?`,
            en: `Which one would you like: ${opts}?`,
          }),
        };
      }

      if (resolvedItems.length === 0 && det.unmatchedQueries.length > 0) {
        const query = det.unmatchedQueries[0];
        return {
          type: "ITEM_NOT_FOUND",
          query,
          allowedItemNames: [],
          turnGuidance: `Politely let them know we don't seem to have "${query}" right now, and warmly offer to send our menu if they'd like. Do NOT dump the whole menu unless they ask.`,
          fallbackText: pickText({
            ur: `معذرت خواہ ہیں، "${query}" فی الحال دستیاب نہیں ہے۔ کیا آپ ہماری مکمل فہرست دیکھنا پسند کریں گے؟`,
            roman: `Maazrat chahte hain, "${query}" is waqt dastiyab nahi hai. Kya aap hamari fehrist dekhna pasand karein ge?`,
            en: `Sorry, we don't seem to carry "${query}" right now! Would you like to see our menu?`,
          }),
        };
      }

      const missingQtyItem = resolvedItems.find((r) => !r.qtySpecified);
      if (missingQtyItem) {
        session.awaitingQtyForItem = {
          id: missingQtyItem.item.id,
          name: missingQtyItem.item.name,
          pricePkr: missingQtyItem.item.pricePkr,
        };
        session.state = "building_cart";
        return {
          type: "ASK_QTY",
          item: missingQtyItem.item,
          allowedItemNames: [missingQtyItem.item.name],
          turnGuidance: `Customer wants ${missingQtyItem.item.name} (Rs. ${formatPkrNumber(missingQtyItem.item.pricePkr)} each). Ask warmly in 1 short sentence how many they'd like.`,
          fallbackText: pickText({
            ur: `ضرور! آپ کو ${missingQtyItem.item.name} کی کتنی تعداد درکار ہے؟ (فی عدد Rs. ${formatPkrNumber(missingQtyItem.item.pricePkr)})`,
            roman: `Zaroor! Aap ko ${missingQtyItem.item.name} ki kitni tadad darkar hai? (Fi adad Rs. ${formatPkrNumber(missingQtyItem.item.pricePkr)})`,
            en: `Sure! How many ${missingQtyItem.item.name} would you like? (Rs. ${formatPkrNumber(missingQtyItem.item.pricePkr)} each)`,
          }),
        };
      }

      if (resolvedItems.length > 0) {
        session.pendingCart = this._mergeItemsIntoCart(session.pendingCart, resolvedItems, {
          additive: det.isAdditive && !session.replacingOrderId,
        });
        session.awaitingQtyForItem = null;
        session.state = "awaiting_confirmation";
        const breakdown = formatCartBreakdown(session.pendingCart);
        const cartTotal = computeCartTotal(session.pendingCart);
        const cartItemNames = session.pendingCart.map((c) => c.name);
        return {
          type: "CART_UPDATED",
          breakdown,
          cartTotal,
          cartItemNames,
          allowedItemNames: cartItemNames,
          turnGuidance: `Cart now has: ${breakdown}. Confirm warmly in 1-2 short sentences, include "${breakdown}", and invite them to confirm when ready (or let them know they can tweak it).`,
          fallbackText: pickText({
            ur: `جی بالکل! ${breakdown}۔ آرڈر پکا کرنے کے لیے *تصدیق* یا *Confirm* لکھ دیں، یا کوئی تبدیلی کرنی ہو تو فرمائیے۔`,
            roman: `Ji bilkul! ${breakdown}. Order ki tasdeeq ke liye *Confirm* likh dein, ya agar kuch tabdeel karna ho to farmaiye.`,
            en: `Lovely! ${breakdown}. Reply *Confirm* when you're ready, or let me know if you'd like any changes.`,
          }),
        };
      }
    }

    // 5. Menu / Catalogue Request
    if (effectiveIntent === "menu") {
      const listText = this._buildCatalogueListText(availableItems);
      return {
        type: "SHOW_MENU",
        listText,
        availableItems,
        turnGuidance: `Customer asked for the menu. Write a warm 1-line intro and list ALL available items in this exact order:\n${listText}`,
        fallbackText: pickText({
          ur: `ہماری دستیاب اشیاء کی فہرست یہ ہے:\n${listText}\nجو شے پسند آئے اس کا نام اور تعداد فرما دیجیے!`,
          roman: `Hamari dastiyab ashiya ki fehrist yeh hai:\n${listText}\nJo shay pasand aaye us ka naam aur tadad farma dein!`,
          en: `Here's what we have:\n${listText}\nLet me know what catches your eye!`,
        }),
      };
    }

    // 6. Specific Product Questions vs General Questions
    if (effectiveIntent === "question") {
      if (resolvedItems.length > 0) {
        const item = resolvedItems[0].item;
        const itemNames = resolvedItems.map((r) => r.item.name);
        const priceStr = formatPkrNumber(item.pricePkr);
        return {
          type: "ITEM_INFO",
          item,
          allowedItemNames: itemNames,
          turnGuidance: `Customer asked about ${item.name} (Rs. ${priceStr}${item.description ? `, details: ${item.description}` : ""}). Answer warmly in 1-2 short sentences and ask if they'd like to order some.`,
          fallbackText: pickText({
            ur: `جی ہاں! ${item.name} Rs. ${Math.round(item.pricePkr)} میں دستیاب ہے۔ کیا آپ اس کا آرڈر دینا چاہیں گے؟`,
            roman: `Ji haan! ${item.name} Rs. ${Math.round(item.pricePkr)} mein dastiyab hai. Kya aap yeh mangwana pasand karein ge?`,
            en: `Yes! ${item.name} is available for Rs. ${Math.round(item.pricePkr)}. Would you like to order some?`,
          }),
        };
      }

      if (resolvedAmbiguous.length > 0) {
        const candidates = resolvedAmbiguous[0].candidates;
        const opts = candidates
          .map((c) => `${c.name}: Rs. ${formatPkrNumber(c.pricePkr)}`)
          .join(", ");
        return {
          type: "CLARIFY_AMBIGUOUS",
          candidates,
          allowedItemNames: candidates.map((c) => c.name),
          turnGuidance: `Share the matching options warmly in 1 short sentence: ${opts}, and ask which one they're interested in.`,
          fallbackText: pickText({
            ur: `ہمارے پاس یہ اقسام دستیاب ہیں: ${opts}۔ آپ کو کون سی پسند آئی؟`,
            roman: `Hamare paas yeh aqsam dastiyab hain: ${opts}. Aap ko kaunsi pasand aayi?`,
            en: `We have these options available: ${opts}. Which one catches your eye?`,
          }),
        };
      }

      if (det.unmatchedQueries.length > 0) {
        const query = det.unmatchedQueries[0];
        return {
          type: "ITEM_NOT_FOUND",
          query,
          allowedItemNames: [],
          turnGuidance: `Politely let them know we don't have "${query}" right now and offer to share our menu if they'd like. Do NOT dump the whole menu.`,
          fallbackText: pickText({
            ur: `معذرت خواہ ہیں، "${query}" فی الحال دستیاب نہیں ہے۔ کیا آپ ہماری فہرست دیکھنا چاہیں گے؟`,
            roman: `Maazrat chahte hain, "${query}" is waqt dastiyab nahi hai. Kya aap hamari fehrist dekhna pasand karein ge?`,
            en: `Sorry, we don't have "${query}" right now! Would you like to see our menu?`,
          }),
        };
      }

      if (/\b(price|cost|rate|qeemat|available|dastiyab|kitne|kitna|kitni)\b/i.test(text) || /(?:قیمت|دستیاب|کتنے)/.test(text)) {
        if (availableItems.length === 1) {
          const only = availableItems[0];
          return {
            type: "ITEM_INFO",
            item: only,
            allowedItemNames: [only.name],
            turnGuidance: `Customer asked about pricing/availability. Share ${only.name} (Rs. ${formatPkrNumber(only.pricePkr)}) warmly in 1-2 short sentences and ask if they'd like to order.`,
            fallbackText: pickText({
              ur: `جی ہاں! ${only.name} کی قیمت Rs. ${Math.round(only.pricePkr)} ہے۔ کیا آپ آرڈر دینا چاہیں گے؟`,
              roman: `Ji haan! ${only.name} ki qeemat Rs. ${Math.round(only.pricePkr)} hai. Kya aap yeh mangwana chahein ge?`,
              en: `Yes! ${only.name} is Rs. ${Math.round(only.pricePkr)}. Would you like to order some?`,
            }),
          };
        }
        const listText = this._buildCatalogueListText(availableItems);
        return {
          type: "SHOW_MENU",
          listText,
          availableItems,
          turnGuidance: `Customer asked about pricing/availability. Write a warm 1-line intro and share our items in this exact order:\n${listText}`,
          fallbackText: pickText({
            ur: `ہمارے پاس یہ اشیاء دستیاب ہیں:\n${listText}\nجو پسند آئے فرما دیجیے!`,
            roman: `Hamare paas yeh ashiya dastiyab hain:\n${listText}\nJo pasand aaye farma dein!`,
            en: `Here's what we have:\n${listText}\nLet me know what catches your eye!`,
          }),
        };
      }

      return {
        type: "GENERAL_QUESTION",
        allowedItemNames: null,
        turnGuidance: "Answer their question warmly and briefly (1-2 short sentences) using only the catalogue and shop policy. Don't dump the full menu unless asked.",
        fallbackText: pickText({
          ur: "جی فرمائیے، میں آپ کی کیا خدمت کر سکتا ہوں؟ کسی بھی شے کی قیمت پوچھ سکتے ہیں یا 'فہرست' لکھ سکتے ہیں۔",
          roman: "Ji farmaiye, main aap ki kya khidmat kar sakta hoon? Kisi bhi shay ki qeemat pooch lein ya 'fehrist' likh dein.",
          en: "I'd be happy to help! Feel free to ask about any item or say 'menu' to see what we have.",
        }),
      };
    }

    // 7. Pure Greeting
    if (effectiveIntent === "greeting") {
      return {
        type: "GREETING",
        allowedItemNames: [],
        turnGuidance: "Give a warm, friendly 1-sentence welcome and ask how you can help today. Do NOT list the catalogue.",
        fallbackText: pickText({
          ur: `${shopName} میں خوش آمدید! فرمائیے آج میں آپ کی کیا خدمت کر سکتا ہوں؟`,
          roman: `${shopName} par khush aamdeed! Farmaiye aaj main aap ki kya khidmat kar sakta hoon?`,
          en: `Welcome to ${shopName}! How can I help you today?`,
        }),
        returningFallbackText: pickText({
          ur: "جی فرمائیے، آج میں آپ کی کیا خدمت کر سکتا ہوں؟",
          roman: "Ji farmaiye, aaj main aap ki kya khidmat kar sakta hoon?",
          en: "Hey! How can I help you today?",
        }),
      };
    }

    return {
      type: "GENERAL_QUESTION",
      allowedItemNames: null,
      turnGuidance: "Reply warmly and concisely in 1-2 short sentences using only the catalogue and shop policy. Don't dump the full menu unless asked.",
      fallbackText: pickText({
        ur: "جی فرمائیے، میں آپ کی کیا خدمت کر سکتا ہوں؟ کسی شے کے بارے میں دریافت کریں یا 'فہرست' لکھ دیں۔",
        roman: "Main aap ki kya khidmat kar sakta hoon? Kisi shay ke baare mein daryaft karein ya 'fehrist' likh dein.",
        en: "How can I help you today? Feel free to ask about any item or say 'menu' anytime.",
      }),
    };
  }

  _pickGroundedLlmReply({
    plan,
    candidateRaw,
    availableItems,
    pendingCart,
    lastOrderTotal,
    lastOrderRef,
    cleanInstructions,
    allowedEmojis,
  }) {
    const raw = String(candidateRaw || "").trim();
    if (!raw) return null;
    const candidate = sanitizeOutput(raw, allowedEmojis);
    if (!candidate) return null;

    const isOrderConfirmed = plan.type === "ORDER_CONFIRMED";
    const expectedRef =
      plan.refLabel || plan.oldRef || lastOrderRef || "";

    const safe = this._isLlmReplySafe({
      replyText: candidate,
      availableItems,
      pendingCart,
      lastOrderTotal,
      expectedOrderRef: expectedRef,
      orderConfirmed: isOrderConfirmed,
      botInstructions: cleanInstructions,
      allowedItemNames: plan.allowedItemNames ?? null,
    });
    if (!safe) return null;

    const lower = candidate.toLowerCase();
    const digitsOnly = candidate.replace(/,/g, "");

    switch (plan.type) {
      case "GREETING": {
        if (availableItems.length >= 2) {
          const mentionedCount = availableItems.filter((it) =>
            lower.includes(String(it.name || "").trim().toLowerCase())
          ).length;
          if (mentionedCount >= 2 || /\n\s*[-*•]/.test(candidate)) return null;
        }
        return candidate;
      }
      case "CART_UPDATED":
      case "REPLACE_ORDER_CART": {
        const hasAllItems = (plan.cartItemNames || []).every((n) =>
          lower.includes(String(n || "").trim().toLowerCase())
        );
        const hasTotal = digitsOnly.includes(String(plan.cartTotal));
        const hasConfirmCue = /\b(confirm|pakka|tasdeeq)\b/i.test(candidate) || /(?:تصدیق|پکا)/.test(candidate);
        const hasOldRef =
          plan.type !== "REPLACE_ORDER_CART" ||
          lower.includes(String(plan.oldRef || "").toLowerCase());
        if (hasAllItems && hasTotal && hasConfirmCue && hasOldRef) {
          return candidate;
        }
        return null;
      }
      case "ASK_QTY": {
        const itemLower = String(plan.item?.name || "").trim().toLowerCase();
        const asksQty =
          /[?؟]/.test(candidate) ||
          /\b(how many|kitne|kitni|quantity|tadad)\b/i.test(candidate) ||
          /(?:کتنے|کتنی|تعداد)/.test(candidate);
        return itemLower && lower.includes(itemLower) && asksQty ? candidate : null;
      }
      case "CLARIFY_AMBIGUOUS": {
        const hasAll = (plan.candidates || []).every((c) =>
          lower.includes(String(c.name || "").trim().toLowerCase())
        );
        return hasAll ? candidate : null;
      }
      case "SHOW_MENU": {
        const sorted = sortCatalogueDeterministically(availableItems);
        let prevIdx = -1;
        let allInOrder = sorted.length > 0;
        for (const item of sorted) {
          const idx = lower.indexOf(String(item.name || "").trim().toLowerCase());
          const hasPrice = digitsOnly.includes(String(Math.round(item.pricePkr)));
          if (idx <= prevIdx || !hasPrice) {
            allInOrder = false;
            break;
          }
          prevIdx = idx;
        }
        if (allInOrder) return candidate;
        // Reuse the LLM's warm intro sentence above the deterministic menu when possible
        const firstLine = candidate.split(/\r?\n/)[0]?.trim() || "";
        if (
          firstLine &&
          firstLine.length <= 120 &&
          !/[-*•]\s/.test(firstLine) &&
          !/(?:rs\.?|pkr)\s*\d+/i.test(firstLine)
        ) {
          return `${firstLine}\n${plan.listText}`;
        }
        return null;
      }
      case "EMPTY_CART":
        return /\b(empty|khali)\b/i.test(candidate) || /خالی/.test(candidate) ? candidate : null;
      case "ESCALATE_PAID_ORDER":
        return lower.includes(String(plan.refLabel || "").toLowerCase()) &&
          (/\b(paid|owner|ho\s*chuki|mukammal|malik|complete)\b/i.test(candidate) || /(?:ادائیگی|مالک|مکمل)/.test(candidate))
          ? candidate
          : null;
      case "CANCELLED_UNPAID_ORDER":
        return lower.includes(String(plan.oldRef || "").toLowerCase()) &&
          (/\b(cancel|cancelled|canceled|mansookh)\b/i.test(candidate) || /منسوخ/.test(candidate))
          ? candidate
          : null;
      case "ASK_WHAT_TO_CHANGE":
        return lower.includes(String(plan.oldRef || "").toLowerCase()) ? candidate : null;
      case "SHOW_CART_FOR_CHANGE":
        return digitsOnly.includes(String(plan.cartTotal)) ? candidate : null;
      case "ITEM_INFO": {
        const itemLower = String(plan.item?.name || "").trim().toLowerCase();
        const priceStr = String(Math.round(plan.item?.pricePkr || 0));
        return itemLower && lower.includes(itemLower) && digitsOnly.includes(priceStr)
          ? candidate
          : null;
      }
      case "ITEM_NOT_FOUND": {
        if (availableItems.length >= 2) {
          const mentionedCount = availableItems.filter((it) =>
            lower.includes(String(it.name || "").trim().toLowerCase())
          ).length;
          if (mentionedCount >= 2 || /\n\s*[-*•]/.test(candidate)) return null;
        }
        if (/\b(?:yes,?\s*we\s+have|is\s+available|available\s+for)\b/i.test(candidate)) {
          return null;
        }
        return candidate;
      }
      case "ORDER_CONFIRMED":
        return candidate.slice(0, 240);
      case "INVALID_QTY":
      case "CART_CLEARED":
      case "NO_ACTIVE_ORDER":
      case "ITEMS_UNAVAILABLE":
      case "GENERAL_QUESTION":
      default:
        return candidate;
    }
  }

  async handleCustomerText({
    remoteJid,
    senderPhoneJid = "",
    customerName = "",
    text,
    history = [],
    nowMs = Date.now(),
    onLog = null,
    aiTimeoutMs = 14_000,
  }) {
    const { shopProfile, catalogue } = await this.loadSellerData(false, nowMs);

    if (!shopProfile.botActive) {
      return { shouldReply: false, reason: "bot_inactive" };
    }

    const canonicalKey = this._resolveCanonicalSessionKey(remoteJid, senderPhoneJid);
    const aliasKey = remoteJid ? normalizeCustomerKey(remoteJid) : "";
    const session = await this._loadCustomerSession(canonicalKey, aliasKey, nowMs);
    const shouldGreetNow = !session.greeted;

    const allowedEmojis = shopProfile.allowedEmojis || "";
    const shopName = sanitizeOutput(shopProfile.shopName || "SakhiSafe Boutique", "") || "SakhiSafe Boutique";
    const availableItems = sortCatalogueDeterministically(
      catalogue.filter((item) => item.available && item.pricePkr > 0 && item.name)
    );

    const finalizeAndSave = async (result, customerText) => {
      if (result.shouldReply && result.replyText) {
        session.greeted = true;
        session.history = [
          ...session.history,
          { fromCustomer: true, text: String(customerText || "").trim().slice(0, 500), ts: nowMs },
          { fromCustomer: false, text: String(result.replyText || "").trim().slice(0, 500), ts: nowMs },
        ].slice(-SESSION_HISTORY_LIMIT);
      }
      await this._saveCustomerSession(session, nowMs);
      return result;
    };

    if (availableItems.length === 0) {
      const replyText = this._formatFriendlyReply({
        rawText: `Thanks for messaging ${shopName}! We're updating our catalogue right now, so the shop owner will reply to you shortly.`,
        shouldGreetNow,
        customerName,
        allowedEmojis,
      });
      return finalizeAndSave(
        { shouldReply: true, replyText, orderCreated: null },
        text
      );
    }

    // Merge passed-in history only if session history is empty (preserves external test callers)
    const effectiveHistory =
      session.history.length > 0
        ? session.history
        : Array.isArray(history)
        ? history.slice(-SESSION_HISTORY_LIMIT)
        : [];
    if (session.history.length === 0 && effectiveHistory.length > 0) {
      session.history = effectiveHistory.slice(-SESSION_HISTORY_LIMIT);
    }

    const chosenLang = parseLanguageChoice(text);
    if (chosenLang) {
      session.language = chosenLang;
      session.languageSelected = true;
      session.awaitingLanguageChoice = false;
      const langConfirmRaw =
        chosenLang === "ur"
          ? "جی بالکل! اب ہم اردو میں بات کریں گے۔ فرمائیے آج میں آپ کی کیا خدمت کر سکتا ہوں؟"
          : chosenLang === "roman_ur"
          ? "Ji zaroor, ab hum Roman Urdu mein guftagu karein ge! Farmaiye aaj main aap ki kya khidmat kar sakta hoon?"
          : "Sure, we'll continue in English! How can I help you today?";
      return finalizeAndSave(
        {
          shouldReply: true,
          replyText: this._formatFriendlyReply({
            rawText: langConfirmRaw,
            shouldGreetNow: false,
            customerName,
            allowedEmojis,
            preserveLlmGreeting: true,
          }),
          orderCreated: null,
          modelUsed: "language-select",
        },
        text
      );
    }

    const det = parseCustomerOrderMessage(text, availableItems, {
      ...session,
      history: effectiveHistory,
    });
    const directLang = detectDirectCustomerLanguage(text);
    if (directLang) {
      session.language = directLang;
      session.languageSelected = false;
    } else if (!session.languageSelected || !session.language) {
      session.language = det.language || session.language || "en";
    }
    session.awaitingLanguageChoice = false;

    // When deterministic NLU already knows the intent, resolve state transition & grounded facts first
    // so the LLM writes a genuinely conversational reply aligned with exact cart/order state.
    let preResolvedPlan = null;
    if (det.intent !== "other") {
      preResolvedPlan = await this._resolveTurnPlan({
        effectiveIntent: det.intent,
        resolvedItems: det.items,
        resolvedAmbiguous: det.ambiguous,
        det,
        session,
        availableItems,
        text,
        remoteJid,
        senderPhoneJid,
        displayCustomerName: customerName,
        shopName,
        nowMs,
        onLog,
      });
    }

    const catalogueLines = availableItems
      .map(
        (item) =>
          `- ${item.name} | Rs. ${Math.round(item.pricePkr)} PKR` +
          (item.category ? ` | Category: ${item.category}` : "") +
          (item.description ? ` | Details: ${item.description}` : "")
      )
      .join("\n");

    const cleanGreeting = sanitizeOutput(shopProfile.greetingMessage, allowedEmojis);
    const cleanInstructions = sanitizeOutput(shopProfile.botInstructions || "", allowedEmojis)
      .slice(0, 600)
      .trim();
    const emojiRule = allowedEmojis
      ? `Never use em-dashes or en-dashes. Use at most 1 emoji from: ${allowedEmojis}. Never use any other emoji.`
      : "Never use em-dashes or en-dashes. Never use any emojis at all.";
    const langLabel =
      session.language === "ur"
        ? "Pure, natural, polite Pakistani Urdu script (اردو). Sound like a warm, cultured shopkeeper talking naturally, NEVER like a literal machine translation. Use authentic Urdu words (خوش آمدید، فرمائیے، قیمت، تعداد، تصدیق، معذرت، بالکل، شکریہ، ادائیگی، دستیاب، فہرست) instead of English words."
        : session.language === "roman_ur"
        ? "Graceful, natural Pakistani Roman Urdu using authentic Urdu terminologies (farmaiye, dastiyab, tadad, qeemat, maazrat, tasdeeq, mansookh, fehrist, tabdeel, adaiygi, shukriya, zaroor) rather than heavy English words. Sound warm and natural."
        : "Warm, natural conversational English";

    const cartSummaryText =
      session.pendingCart.length > 0 ? formatCartBreakdown(session.pendingCart) : "empty";

    const systemPrompt = [
      `You are the warm, friendly WhatsApp assistant for *${shopName}*.`,
      cleanInstructions
        ? `HIGHEST PRIORITY SELLER BOT BEHAVIOR (configured in the app -- ALWAYS follow these instructions FIRST above default tone, greeting, flow, or style preferences; only never change listed PKR prices or invent discounts):\n${cleanInstructions}`
        : "",
      cleanGreeting ? `OWNER GREETING STYLE (high priority on first contact): ${cleanGreeting}` : "",
      "DEFAULT STYLE (unless overridden above): Chat warmly and naturally like a helpful shopkeeper (1-3 short, well-spaced lines unless sharing the menu). Never sound robotic, defensive, or repetitive.",
      `CUSTOMER: ${customerName || "Customer"} | DETECTED REPLY LANGUAGE: ${langLabel}`,
      shouldGreetNow
        ? "GREETING RULE: First message in this chat: open with a warm greeting matching the customer's language (Assalam-o-Alaikum / Salam for Urdu or Roman Urdu, or Hi/Assalam-o-Alaikum for English) unless the Seller Bot Behavior above specifies another greeting."
        : "GREETING RULE: Already greeted earlier in this chat: jump straight into the reply without repeating Assalam-o-Alaikum, Salam, Hi, or Welcome.",
      `CURRENT_CART: ${cartSummaryText}`,
      session.lastOrderRef ? `LAST_ORDER_REF: ${session.lastOrderRef}` : "",
      "",
      "CATALOGUE (exact PKR prices; do not invent discounts or change prices unless Seller Bot Behavior above defines them):",
      catalogueLines,
      preResolvedPlan?.turnGuidance
        ? `\nTHIS TURN'S FACTUAL OUTCOME (write a friendly, cleanly formatted WhatsApp reply grounded in these facts${cleanInstructions ? ", and strictly honor HIGHEST PRIORITY SELLER BOT BEHAVIOR above" : ""}):\n${preResolvedPlan.turnGuidance}`
        : `\nTHIS TURN'S GUIDANCE: Answer warmly and cleanly using only the catalogue and Seller Bot Behavior above. Never repeat the whole catalogue unless asked.`,
      "",
      `WHATSAPP FORMATTING: Format replies cleanly for WhatsApp mobile screens. Use single asterisks *like this* for bold labels/totals/item names, use line breaks and bullet points (•) for multi-item lists, and keep short blank lines between sections. NEVER use **double asterisks** or # markdown headings. ${emojiRule}`,
      'Return ONE JSON object: {"intent":"order|confirm|cancel|change|complaint|question|greeting|menu|other","items":[{"name":"item name","qty":1}],"replyText":"warm cleanly formatted WhatsApp reply","orderConfirmed":false,"orderedItems":[{"productName":"exact name","quantity":1}],"customerNameDetected":""}',
    ]
      .filter(Boolean)
      .join("\n");

    const messages = [{ role: "system", content: systemPrompt }];
    for (const turn of effectiveHistory.slice(-SESSION_HISTORY_LIMIT)) {
      const role = turn.fromCustomer ? "user" : "assistant";
      const snippet = String(turn.text || "").trim().slice(0, 350);
      if (snippet) messages.push({ role, content: snippet });
    }
    const cleanCustomerInput = String(text || "").trim().slice(0, 1200);
    messages.push({
      role: "user",
      content: customerName ? `${customerName}: ${cleanCustomerInput}` : cleanCustomerInput,
    });

    const aiStartedAtMs = Date.now();
    const hardTimeoutMs = Math.max(500, Math.min(14_000, Number(aiTimeoutMs) || 14_000));
    onLog?.({
      level: "info",
      step: "ai_start",
      message: `Calling AI responder (catalogue=${availableItems.length}, state=${session.state}, timeout=${hardTimeoutMs}ms)`,
    });

    const runAiAttempt = async () => {
      let timeoutHandle = null;
      try {
        const timeoutPromise = new Promise((resolve) => {
          timeoutHandle = setTimeout(() => {
            resolve({
              ok: false,
              status: 504,
              timedOut: true,
              error: `AI call timed out after ${hardTimeoutMs}ms`,
            });
          }, hardTimeoutMs);
        });
        const aiPromise = this.openRouterRunner({
          env: this.env,
          messages,
          isVision: false,
          requireJson: true,
          allowPlainTextFallback: true,
          maxTokens: 450,
          temperature: 0.45,
          timeoutMs: Math.min(6500, hardTimeoutMs),
          totalTimeoutMs: hardTimeoutMs,
          fetchImpl: this.fetchImpl,
        });
        return await Promise.race([aiPromise, timeoutPromise]);
      } catch (err) {
        return {
          ok: false,
          status: 502,
          error: err?.message || String(err),
        };
      } finally {
        if (timeoutHandle) clearTimeout(timeoutHandle);
      }
    };

    let aiRes = await runAiAttempt();
    if (
      !aiRes.ok &&
      !aiRes.timedOut &&
      (aiRes.status === 429 || aiRes.status === 503) &&
      Date.now() - aiStartedAtMs < 8_000
    ) {
      await new Promise((r) => setTimeout(r, 350));
      aiRes = await runAiAttempt();
    }

    const aiElapsedMs = Date.now() - aiStartedAtMs;
    if (aiRes.ok) {
      onLog?.({
        level: "info",
        step: "ai_result",
        message: `AI succeeded via ${aiRes.modelUsed || "openrouter"} in ${aiElapsedMs}ms`,
      });
    } else {
      onLog?.({
        level: "warn",
        step: "ai_result",
        message: `AI ${aiRes.timedOut ? "timed out" : "failed"} (${aiRes.error || aiRes.status}) in ${aiElapsedMs}ms; using deterministic handler`,
      });
    }

    const parsed =
      aiRes.ok && aiRes.parsedJson && typeof aiRes.parsedJson === "object"
        ? aiRes.parsedJson
        : null;
    const candidateRaw =
      parsed?.replyText ||
      (!parsed && aiRes.ok && aiRes.rawText && !String(aiRes.rawText).trimStart().startsWith("{")
        ? aiRes.rawText
        : "");
    const detectedCustomerName = sanitizeOutput(parsed?.customerNameDetected || "", "").trim();
    const displayCustomerName = detectedCustomerName || customerName;
    const modelLabel = aiRes.ok ? aiRes.modelUsed || "openrouter" : "catalogue-fallback";

    let plan = preResolvedPlan;
    if (!plan) {
      let effectiveIntent = det.intent;
      const resolvedItems = [...det.items];
      if (parsed) {
        const llmIntent = String(parsed.intent || "").trim().toLowerCase();
        if (["order", "question", "greeting", "menu", "complaint", "cancel", "change"].includes(llmIntent)) {
          effectiveIntent = llmIntent;
        }
        const llmRawItems = Array.isArray(parsed.items)
          ? parsed.items
          : Array.isArray(parsed.orderedItems)
          ? parsed.orderedItems
          : [];
        if (resolvedItems.length === 0 && llmRawItems.length > 0 && !det.isGreetingOnly) {
          const msgLower = String(text || "").toLowerCase();
          for (const entry of llmRawItems.slice(0, 5)) {
            const candName = String(entry?.name || entry?.productName || "").trim();
            const m = fuzzyMatchCatalogProduct(candName, availableItems);
            if (m.status === "matched") {
              const itemTokens = String(m.item.name)
                .toLowerCase()
                .split(/\s+/)
                .filter((t) => t.length >= 3);
              const hasOverlap = itemTokens.some((tok) => msgLower.includes(tok.slice(0, 3)));
              if (hasOverlap) {
                const q = Number.parseInt(String(entry?.qty ?? entry?.quantity ?? 1), 10);
                resolvedItems.push({
                  item: m.item,
                  productName: m.item.name,
                  quantity: Number.isFinite(q) && q > 0 ? Math.min(q, 50) : 1,
                  qtySpecified: Number.isFinite(q) && q > 0,
                });
              }
            }
          }
          if (resolvedItems.length > 0 && effectiveIntent === "other") {
            effectiveIntent = "order";
          }
        }
      }

      plan = await this._resolveTurnPlan({
        effectiveIntent,
        resolvedItems,
        resolvedAmbiguous: det.ambiguous,
        det,
        session,
        availableItems,
        text,
        remoteJid,
        senderPhoneJid,
        displayCustomerName,
        shopName,
        nowMs,
        onLog,
      });
    }

    const llmReply = this._pickGroundedLlmReply({
      plan,
      candidateRaw,
      availableItems,
      pendingCart: session.pendingCart,
      lastOrderTotal: session.lastOrderTotal,
      lastOrderRef: session.lastOrderRef,
      cleanInstructions,
      allowedEmojis,
    });

    if (plan.type === "ORDER_CONFIRMED") {
      const safeIntro = llmReply
        ? this._formatFriendlyReply({
            rawText: llmReply,
            shouldGreetNow,
            customerName: displayCustomerName,
            allowedEmojis,
            preserveLlmGreeting: true,
            language: session.language || "en",
          })
        : this._formatFriendlyReply({
            rawText: plan.fallbackText,
            shouldGreetNow,
            customerName: displayCustomerName,
            allowedEmojis,
            language: session.language || "en",
          });

      const booked = await this._persistConfirmedOrderAndBuildReply({
        shopProfile,
        reconciled: plan.reconciled,
        introReply: safeIntro,
        remoteJid,
        senderPhoneJid,
        customerName,
        customerNameDetected: detectedCustomerName,
        language: session.language || "en",
        nowMs,
        modelUsed: !aiRes.ok ? "catalogue-fallback-order" : modelLabel,
      });

      if (booked.orderCreated) {
        session.lastOrderRef = booked.orderCreated.orderRef;
        session.lastOrderId = booked.orderCreated.id;
        session.lastOrderItems = session.pendingCart.map((c) => ({ ...c }));
        session.lastOrderTotal = booked.orderCreated.totalAmount;
        session.pendingCart = [];
        session.awaitingQtyForItem = null;
        session.state = "awaiting_payment";
      }

      return finalizeAndSave(booked, text);
    }

    const fallbackRaw =
      plan.type === "GREETING" && !shouldGreetNow && plan.returningFallbackText
        ? plan.returningFallbackText
        : plan.fallbackText;

    const formattedReply = this._formatFriendlyReply({
      rawText: llmReply || fallbackRaw,
      shouldGreetNow,
      customerName: displayCustomerName,
      allowedEmojis,
      preserveLlmGreeting: Boolean(llmReply),
      language: session.language || "en",
    });

    const out = {
      shouldReply: true,
      replyText: formattedReply,
      orderCreated: null,
      modelUsed: modelLabel,
    };
    if (plan.escalationPayload) out.escalateToOwner = plan.escalationPayload;
    if (plan.orderCancelled) out.orderCancelled = plan.orderCancelled;

    return finalizeAndSave(out, text);
  }
}
