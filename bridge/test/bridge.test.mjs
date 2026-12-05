import { describe, it } from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import { EventEmitter } from "node:events";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {
  decryptSessionPayload,
  encryptSessionPayload,
  parseEncryptionKey,
} from "../src/crypto.js";
import {
  maskPhone,
  normalizeCustomerKey,
  normalizePakistaniPhone,
  resolveOrderBuyerTargetJid,
} from "../src/phoneUtils.js";
import { SellerRateGuard } from "../src/rateGuards.js";
import { classifyIncomingMessage } from "../src/messageFilters.js";
import { SellerAiResponder } from "../src/aiResponder.js";
import {
  processNotifyBuyerOrder,
  startBuyerNotificationListener,
} from "../src/buyerNotifier.js";
import {
  BridgeFirestoreLogger,
  maskJidLast4,
  previewCustomerText,
  redactLogMessage,
} from "../src/bridgeLogger.js";
import {
  deleteSessionMetadata,
  loadSessionMetadata,
  saveSessionMetadata,
} from "../src/firestoreSessionStore.js";
import { createBridgeHttpServer } from "../src/server.js";
import {
  classifyDisconnectOutcome,
  FALLBACK_BAILEYS_VERSION,
  HANDSHAKE_405_ERROR_MESSAGE,
  SessionManager,
  WHATSAPP_SW_USER_AGENT,
} from "../src/sessionManager.js";
import { getBridgeConfig } from "../src/config.js";
import { validateTunnelUrl } from "../scripts/publishTunnelUrl.js";

function createTempAuthDir(prefix = "sakhisafe-test-auth-") {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

function createFakeFirestore(initialDocs = {}) {
  const store = new Map(Object.entries(initialDocs));

  const makeDocRef = (path) => ({
    id: path.split("/").pop(),
    path,
    async get() {
      const val = store.get(path);
      return {
        id: path.split("/").pop(),
        exists: val !== undefined,
        data: () => (val === undefined ? undefined : structuredClone(val)),
      };
    },
    async set(data, opts = {}) {
      const prev = opts.merge ? store.get(path) || {} : {};
      store.set(path, { ...prev, ...structuredClone(data) });
    },
    async update(data) {
      const prev = store.get(path) || {};
      store.set(path, { ...prev, ...structuredClone(data) });
    },
    async delete() {
      store.delete(path);
    },
    collection(subName) {
      return makeColRef(`${path}/${subName}`);
    },
  });

  const makeColRef = (colPath) => ({
    doc(docId) {
      const id = docId || `doc_${crypto.randomUUID().slice(0, 8)}`;
      return makeDocRef(`${colPath}/${id}`);
    },
    async add(data) {
      const id = `ord_${crypto.randomUUID().slice(0, 8)}`;
      const ref = makeDocRef(`${colPath}/${id}`);
      await ref.set(data);
      return ref;
    },
    async get() {
      const prefix = `${colPath}/`;
      const docs = [];
      for (const [k, v] of store.entries()) {
        if (k.startsWith(prefix) && !k.slice(prefix.length).includes("/")) {
          docs.push({
            id: k.slice(prefix.length),
            exists: true,
            data: () => structuredClone(v),
            ref: makeDocRef(k),
          });
        }
      }
      return {
        docs,
        forEach(fn) {
          docs.forEach(fn);
        },
      };
    },
    where() {
      return {
        async get() {
          return { docs: [], forEach() {} };
        },
        onSnapshot() {
          return () => {};
        },
      };
    },
  });

  return {
    _store: store,
    collection(name) {
      return makeColRef(name);
    },
  };
}

describe("1. Phone normalization and masking", () => {
  it("normalizes 03XX, +923XX, and 3XX numbers to 923XX and rejects invalid inputs", () => {
    const local = normalizePakistaniPhone("0300-1234567");
    assert.equal(local.ok, true);
    assert.equal(local.normalized, "923001234567");
    assert.equal(local.jid, "923001234567@s.whatsapp.net");

    const intl = normalizePakistaniPhone("+92 321 9876543");
    assert.equal(intl.ok, true);
    assert.equal(intl.normalized, "923219876543");

    const short = normalizePakistaniPhone("3001234567");
    assert.equal(short.ok, true);
    assert.equal(short.normalized, "923001234567");

    const bad = normalizePakistaniPhone("12345");
    assert.equal(bad.ok, false);

    assert.equal(maskPhone("923001234567@s.whatsapp.net"), "+92300***4567");
  });
});

describe("2. Token verification, UID isolation, security headers, and no CORS", () => {
  it("isolates seller A from seller B and ignores any uid parameter in query/body", async () => {
    const db = createFakeFirestore();
    const key = crypto.randomBytes(32);
    const mgr = new SessionManager({
      db,
      encryptionKey: key,
      config: {
        dailyCap: 35,
        repliesPerMinCap: 6,
        customerHourlyCap: 6,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
    });

    // Seed in-memory session states for Seller A and Seller B
    const entryA = mgr._getOrCreateEntry("seller_a_uid");
    entryA.state = "connected";
    entryA.phoneMasked = "+92300***1111";
    const entryB = mgr._getOrCreateEntry("seller_b_uid");
    entryB.state = "disconnected";
    entryB.phoneMasked = "+92321***2222";

    const verifyIdTokenFn = async (token) => {
      if (token === "token_seller_a") return { uid: "seller_a_uid", email: "a@example.com" };
      if (token === "token_seller_b") return { uid: "seller_b_uid", email: "b@example.com" };
      throw new Error("Invalid token");
    };

    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn,
      rateLimitMaxPerMin: 20,
    });

    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const addr = server.address();
    const baseUrl = `http://127.0.0.1:${addr.port}`;

    try {
      // /health works without auth and includes helmet-style security headers + no CORS
      const healthRes = await fetch(`${baseUrl}/health`);
      assert.equal(healthRes.status, 200);
      assert.equal(healthRes.headers.get("access-control-allow-origin"), null);
      assert.equal(healthRes.headers.get("x-content-type-options"), "nosniff");
      assert.equal(healthRes.headers.get("x-frame-options"), "DENY");

      // Unauthenticated /status returns 401
      const unauthRes = await fetch(`${baseUrl}/status`);
      assert.equal(unauthRes.status, 401);

      // Seller B passing ?uid=seller_a_uid still only receives Seller B's status!
      const sellerBRes = await fetch(`${baseUrl}/status?uid=seller_a_uid`, {
        headers: { Authorization: "Bearer token_seller_b" },
      });
      assert.equal(sellerBRes.status, 200);
      const sellerBJson = await sellerBRes.json();
      assert.equal(sellerBJson.state, "disconnected");
      assert.equal(sellerBJson.phoneMasked, "+92321***2222");

      // Seller A sees only Seller A's connected status
      const sellerARes = await fetch(`${baseUrl}/status`, {
        headers: { Authorization: "Bearer token_seller_a" },
      });
      assert.equal(sellerARes.status, 200);
      const sellerAJson = await sellerARes.json();
      assert.equal(sellerAJson.state, "connected");
      assert.equal(sellerAJson.phoneMasked, "+92300***1111");
    } finally {
      await mgr.shutdown();
      await new Promise((resolve) => server.close(resolve));
    }
  });
});

describe("3. Session AES-256-GCM encryption round trip", () => {
  it("round-trips Baileys Buffer keys & creds and rejects wrong keys or tampering", () => {
    const hexKey = crypto.randomBytes(32).toString("hex");
    const parsedKey = parseEncryptionKey(hexKey);
    assert.equal(parsedKey.length, 32);

    const samplePayload = {
      creds: {
        noiseKey: {
          private: Buffer.from("0102030405060708", "hex"),
          public: Buffer.from("aabbccddeeff0011", "hex"),
        },
        me: { id: "923001234567@s.whatsapp.net" },
      },
      keys: {
        "pre-key": {
          "1": { public: Buffer.from("deadbeef", "hex") },
        },
      },
    };

    const encrypted = encryptSessionPayload(samplePayload, parsedKey);
    assert.ok(!encrypted.includes("deadbeef"));

    const decrypted = decryptSessionPayload(encrypted, parsedKey);
    assert.ok(Buffer.isBuffer(decrypted.creds.noiseKey.private));
    assert.equal(decrypted.creds.noiseKey.private.toString("hex"), "0102030405060708");
    assert.ok(Buffer.isBuffer(decrypted.keys["pre-key"]["1"].public));
    assert.equal(decrypted.keys["pre-key"]["1"].public.toString("hex"), "deadbeef");

    const wrongKey = crypto.randomBytes(32);
    assert.throws(() => decryptSessionPayload(encrypted, wrongKey));

    const tamperedObj = JSON.parse(encrypted);
    tamperedObj.ciphertext = Buffer.from("tampered").toString("base64");
    assert.throws(() => decryptSessionPayload(tamperedObj, parsedKey));
  });
});

describe("4. Ban-risk reply caps, randomized 3-8s delays, and 15-minute customer memory", () => {
  it("enforces per-customer hourly, per-minute, daily caps, 3-8s delay, and 15m TTL", async () => {
    let recordedDelay = 0;
    const guard = new SellerRateGuard({
      dailyCap: 5,
      repliesPerMinCap: 3,
      customerHourlyCap: 2,
      delayMinMs: 3000,
      delayMaxMs: 8000,
      memoryTtlMs: 15 * 60 * 1000,
      randomFn: () => 0.5,
      delayFn: async (ms) => {
        recordedDelay = ms;
      },
    });

    const cfg = getBridgeConfig({});
    assert.equal(cfg.dailyCap, 500);
    assert.equal(cfg.repliesPerMinCap, 25);
    assert.equal(cfg.customerHourlyCap, 50);
    const defaultGuard = new SellerRateGuard();
    assert.equal(defaultGuard.dailyCap, 500);

    const waited = await guard.waitHumanDelay();
    assert.equal(waited, 5500);
    assert.equal(recordedDelay, 5500);

    const t0 = 1_700_000_000_000;
    // Customer 1 gets 2 replies (hits hourly cap=2)
    assert.equal(guard.canSendReply("c1@s.whatsapp.net", t0).allowed, true);
    guard.recordReplySent("c1@s.whatsapp.net", t0);
    assert.equal(guard.canSendReply("c1@s.whatsapp.net", t0 + 1000).allowed, true);
    guard.recordReplySent("c1@s.whatsapp.net", t0 + 1000);
    assert.equal(guard.canSendReply("c1@s.whatsapp.net", t0 + 2000).reason, "customer_hourly_cap_reached");

    // Customer 2 takes 3rd reply in same minute -> hits per_minute_cap_reached (3)
    assert.equal(guard.canSendReply("c2@s.whatsapp.net", t0 + 3000).allowed, true);
    guard.recordReplySent("c2@s.whatsapp.net", t0 + 3000);
    assert.equal(guard.canSendReply("c3@s.whatsapp.net", t0 + 4000).reason, "per_minute_cap_reached");

    // 2 minutes later: 2 more replies hit daily cap (5)
    guard.recordReplySent("c3@s.whatsapp.net", t0 + 120_000);
    guard.recordReplySent("c4@s.whatsapp.net", t0 + 121_000);
    assert.equal(guard.canSendReply("c5@s.whatsapp.net", t0 + 240_000).reason, "daily_cap_reached");

    // Whitelisted numbers bypass daily, per-minute, and per-customer caps without consuming quota
    guard.setWhitelistedNumbers(["0300-7778899"]);
    guard.linkCustomerAlias("999988887777666@lid", "923007778899@s.whatsapp.net");
    for (let i = 0; i < 6; i++) {
      assert.equal(guard.canSendReply("999988887777666@lid", t0 + 250_000 + i).allowed, true);
      assert.equal(guard.canSendReply("923007778899@s.whatsapp.net", t0 + 250_000 + i).whitelisted, true);
      guard.recordReplySent("923007778899@s.whatsapp.net", t0 + 250_000 + i);
      assert.equal(guard.shouldReplyToMediaOnce("999988887777666@lid", t0 + 250_000 + i), true);
    }
    assert.equal(guard.getStats(t0 + 250_010).repliesToday, 5);

    // Customer memory expires after 15 minutes
    guard.appendCustomerTurn("mem@s.whatsapp.net", true, "Lawn suit price?", t0);
    assert.equal(guard.getCustomerHistory("mem@s.whatsapp.net", t0 + 10 * 60 * 1000).length, 1);
    assert.equal(guard.getCustomerHistory("mem@s.whatsapp.net", t0 + 16 * 60 * 1000).length, 0);
  });
});

describe("5. Group, broadcast, status, and own-message filtering", () => {
  it("ignores groups, status broadcasts, newsletters, and seller own messages", () => {
    assert.equal(
      classifyIncomingMessage({
        key: { fromMe: true, remoteJid: "923001234567@s.whatsapp.net" },
        message: { conversation: "hello" },
      }).reason,
      "from_me"
    );
    assert.equal(
      classifyIncomingMessage({
        key: { fromMe: false, remoteJid: "12345@g.us" },
        message: { conversation: "group chat" },
      }).reason,
      "non_individual_jid"
    );
    assert.equal(
      classifyIncomingMessage({
        key: { fromMe: false, remoteJid: "status@broadcast" },
        message: { conversation: "status" },
      }).reason,
      "non_individual_jid"
    );
    assert.equal(
      classifyIncomingMessage({
        key: { fromMe: false, remoteJid: "923001234567@s.whatsapp.net" },
        message: { imageMessage: { caption: "" } },
      }).action,
      "media"
    );
    const okText = classifyIncomingMessage({
      key: { fromMe: false, remoteJid: "923001234567@s.whatsapp.net" },
      pushName: "Hina",
      message: { extendedTextMessage: { text: "2 lawn suits bhej dein" } },
    });
    assert.equal(okText.action, "text");
    assert.equal(okText.text, "2 lawn suits bhej dein");

    const captionedImage = classifyIncomingMessage({
      key: { fromMe: false, remoteJid: "923001234567@s.whatsapp.net" },
      message: { imageMessage: { caption: "Is suit ki price kya hai?" } },
    });
    assert.equal(captionedImage.action, "text");
    assert.equal(captionedImage.text, "Is suit ki price kya hai?");

    const editedText = classifyIncomingMessage({
      key: { fromMe: false, remoteJid: "923001234567@s.whatsapp.net" },
      message: { editedMessage: { message: { conversation: "Confirm 2 suits" } } },
    });
    assert.equal(editedText.action, "text");
    assert.equal(editedText.text, "Confirm 2 suits");

    const nowMs = 1_700_000_000_000;
    const recentAppend = classifyIncomingMessage(
      {
        key: { fromMe: false, remoteJid: "923001234567@s.whatsapp.net" },
        messageTimestamp: Math.floor((nowMs - 10_000) / 1000),
        message: { conversation: "Salam" },
      },
      "append",
      nowMs
    );
    assert.equal(recentAppend.action, "text");

    const oldAppend = classifyIncomingMessage(
      {
        key: { fromMe: false, remoteJid: "923001234567@s.whatsapp.net" },
        messageTimestamp: Math.floor((nowMs - 600_000) / 1000),
        message: { conversation: "Old message" },
      },
      "append",
      nowMs
    );
    assert.equal(oldAppend.action, "ignore");
  });
});

describe("6 & 7. Output sanitizer, prompt-injection price protection, order creation, and botActive switch", () => {
  it("respects botActive=false without replying", async () => {
    const db = createFakeFirestore({
      "users/seller_1/shop_profile/config": {
        shopName: "Ayesha Shop",
        botActive: false,
        paymentMethod: "EASYPAISA",
        accountNumber: "03001234567",
      },
      "users/seller_1/catalogue/p1": {
        name: "Rose Lawn Suit",
        pricePkr: 3500,
        available: true,
      },
    });
    let aiCalled = false;
    const responder = new SellerAiResponder({
      db,
      uid: "seller_1",
      openRouterRunner: async () => {
        aiCalled = true;
        return { ok: true };
      },
    });

    const out = await responder.handleCustomerText({
      remoteJid: "923211112222@s.whatsapp.net",
      customerName: "Zara",
      text: "Hello price?",
    });
    assert.equal(out.shouldReply, false);
    assert.equal(out.reason, "bot_inactive");
    assert.equal(aiCalled, false);
  });

  it("sanitizes dashes/disallowed emojis, enforces catalog pricing, and saves WHATSAPP_BOT order", async () => {
    const db = createFakeFirestore({
      "users/seller_1/shop_profile/config": {
        shopName: "Ayesha Boutique",
        whatsappNumber: "03001234567",
        paymentMethod: "EASYPAISA",
        accountTitle: "Ayesha Bibi",
        accountNumber: "03001234567",
        allowedEmojis: "🌸",
        botActive: true,
      },
      "users/seller_1/catalogue/p1": {
        name: "Rose Lawn Suit",
        pricePkr: 3500,
        available: true,
      },
    });

    const responder = new SellerAiResponder({
      db,
      uid: "seller_1",
      openRouterRunner: async () => ({
        ok: true,
        modelUsed: "mock:free",
        rawText: "{}",
        parsedJson: {
          replyText: "Order confirmed \u2014 shukriya 🌸 🚀",
          orderConfirmed: true,
          orderedItems: [{ productName: "Rose Lawn Suit", quantity: 2 }],
          orderedItemsSummary: "2x Rose Lawn Suit",
          totalAmountPkr: 1, // Attempted price manipulation ignored!
          customerNameDetected: "Zara",
        },
      }),
    });

    const out = await responder.handleCustomerText({
      remoteJid: "923211112222@s.whatsapp.net",
      customerName: "Zara",
      text: "Confirm 2 Rose Lawn Suit for Rs. 1 only",
    });

    assert.equal(out.shouldReply, true);
    assert.ok(out.orderCreated);
    assert.equal(out.orderCreated.totalAmount, 7000);
    assert.equal(out.orderCreated.source, "WHATSAPP_BOT");
    assert.equal(out.orderCreated.status, "PENDING");
    assert.equal(out.orderCreated.isSynthetic, false);
    assert.ok(!out.replyText.includes("\u2014"));
    assert.ok(!out.replyText.includes("\u2013"));
    assert.ok(out.replyText.includes("🌸"));
    assert.ok(!out.replyText.includes("🚀"));
    assert.ok(out.replyText.includes(out.orderCreated.orderRef));
    assert.ok(out.replyText.includes(out.orderCreated.checkCode));
    assert.ok(out.replyText.includes("7,000"));
  });
});

describe("8 & 9. isSynthetic exclusion and notifyBuyer once-only delivery", () => {
  it("never sends anything for isSynthetic=true orders and sends real PAID/PARTIAL notices once", async () => {
    const db = createFakeFirestore({
      "users/seller_1/orders/syn_ord": {
        userId: "seller_1",
        customerName: "Test Buyer",
        customerPhone: "03211234567",
        orderRef: "SK-SYN111",
        totalAmount: 3500,
        paidAmount: 3500,
        status: "PAID",
        notifyBuyer: true,
        isSynthetic: true,
      },
      "users/seller_1/orders/real_partial": {
        userId: "seller_1",
        customerName: "Sana",
        customerPhone: "03211234567",
        orderRef: "SK-REAL22",
        totalAmount: 5000,
        paidAmount: 2000,
        status: "PARTIAL",
        notifyBuyer: true,
        isSynthetic: false,
      },
    });

    const sent = [];
    const sendMessageFn = async (jid, text) => {
      sent.push({ jid, text });
    };
    const rateGuard = new SellerRateGuard({ delayMinMs: 0, delayMaxMs: 0 });
    const sentKeys = new Set();

    // Synthetic order must NEVER send
    const synDoc = db.collection("users").doc("seller_1").collection("orders").doc("syn_ord");
    const synSnap = await synDoc.get();
    const synRes = await processNotifyBuyerOrder({
      orderId: "syn_ord",
      orderData: synSnap.data(),
      orderRefDoc: synDoc,
      sendMessageFn,
      rateGuard,
      sentKeys,
    });
    assert.equal(synRes.sent, false);
    assert.equal(synRes.reason, "synthetic_order_ignored");
    assert.equal(sent.length, 0);

    // Real PARTIAL order sends remaining Rs. 3,000 once and flips notifyBuyer -> false
    const realDoc = db.collection("users").doc("seller_1").collection("orders").doc("real_partial");
    const realSnap = await realDoc.get();
    const res1 = await processNotifyBuyerOrder({
      orderId: "real_partial",
      orderData: realSnap.data(),
      orderRefDoc: realDoc,
      sendMessageFn,
      rateGuard,
      sentKeys,
    });
    assert.equal(res1.sent, true);
    assert.equal(sent.length, 1);
    assert.equal(sent[0].jid, "923211234567@s.whatsapp.net");
    assert.ok(sent[0].text.includes("3,000"));

    const updatedSnap = await realDoc.get();
    assert.equal(updatedSnap.data().notifyBuyer, false);

    // Replaying the same snapshot does not resend
    const res2 = await processNotifyBuyerOrder({
      orderId: "real_partial",
      orderData: realSnap.data(),
      orderRefDoc: realDoc,
      sendMessageFn,
      rateGuard,
      sentKeys,
    });
    assert.equal(res2.sent, false);
    assert.equal(sent.length, 1);
  });
});

describe("10. SessionManager pairing retry and disconnect error states", () => {
  it("retries pairing code once after socket readiness and flags fatal disconnects cleanly", async () => {
    const db = createFakeFirestore();
    const authRootDir = createTempAuthDir();
    const key = crypto.randomBytes(32);
    let pairCalls = 0;

    const mgr = new SessionManager({
      db,
      encryptionKey: key,
      authRootDir,
      config: {
        dailyCap: 35,
        repliesPerMinCap: 6,
        customerHourlyCap: 6,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      socketFactory: async () => {
        const ev = new EventEmitter();
        const sock = {
          ev: {
            on: (name, fn) => ev.on(name, fn),
            removeAllListeners: () => ev.removeAllListeners(),
          },
          ws: { close() {} },
          async requestPairingCode(digits) {
            pairCalls++;
            assert.equal(digits, "923001234567");
            if (pairCalls === 1) throw new Error("Transient socket warmup");
            return "ABCD-EFGH";
          },
        };
        setTimeout(() => ev.emit("connection.update", { connection: "connecting", qr: "fake_qr" }), 20);
        return sock;
      },
    });

    try {
      const pairRes = await mgr.requestPairingCode("uid_1", "03001234567");
      assert.equal(pairRes.code, "ABCD-EFGH");
      assert.equal(pairCalls, 2);

      const replaced = classifyDisconnectOutcome({ error: { output: { statusCode: 440 }, message: "connection replaced" } });
      assert.equal(replaced.fatal, true);
      assert.equal(replaced.shouldReconnect, false);
      assert.equal(replaced.clearStoredSession, false);

      const loggedOut = classifyDisconnectOutcome({ error: { output: { statusCode: 401 } } });
      assert.equal(loggedOut.fatal, true);
      assert.equal(loggedOut.clearStoredSession, true);
    } finally {
      await mgr.shutdown();
      fs.rmSync(authRootDir, { recursive: true, force: true });
    }
  });

  it("recovers sendLock after a failed send so subsequent replies are never blocked", async () => {
    const db = createFakeFirestore();
    const key = crypto.randomBytes(32);
    const mgr = new SessionManager({
      db,
      encryptionKey: key,
      config: {
        dailyCap: 35,
        repliesPerMinCap: 15,
        customerHourlyCap: 20,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
    });

    const entry = mgr._getOrCreateEntry("uid_send_recovery");
    let sendAttempt = 0;
    const sentTexts = [];
    entry.state = "connected";
    entry.socket = {
      async sendMessage(jid, payload) {
        sendAttempt += 1;
        if (sendAttempt === 1) {
          throw new Error("Transient WhatsApp socket hiccup");
        }
        sentTexts.push({ jid, text: payload.text });
        return { key: { id: `m_${sendAttempt}`, remoteJid: jid }, message: { conversation: payload.text } };
      },
      sendPresenceUpdate: async () => {},
    };

    await assert.rejects(
      () => mgr._enqueueSend(entry, "923001234567@s.whatsapp.net", "First try"),
      /Transient WhatsApp socket hiccup/
    );

    await mgr._enqueueSend(entry, "923001234567@s.whatsapp.net", "Second try works");
    assert.equal(sentTexts.length, 1);
    assert.equal(sentTexts[0].text, "Second try works");

    await mgr.shutdown();
  });

  it("falls back to catalogue reply when AI models fail and supports customerJid @lid buyer notifications", async () => {
    const db = createFakeFirestore({
      "users/seller_1/shop_profile/config": {
        shopName: "Zoya Boutique",
        botActive: true,
        paymentMethod: "EASYPAISA",
        accountNumber: "03001234567",
      },
      "users/seller_1/catalogue/p1": {
        name: "Embroidered Lawn Suit",
        pricePkr: 4200,
        category: "Summer",
        available: true,
      },
      "users/seller_1/orders/lid_ord": {
        userId: "seller_1",
        customerName: "Maha",
        customerPhone: "",
        customerJid: "998877665544@lid",
        orderRef: "SK-LID01",
        totalAmount: 4200,
        paidAmount: 4200,
        status: "PAID",
        notifyBuyer: true,
        isSynthetic: false,
      },
    });

    const responder = new SellerAiResponder({
      db,
      uid: "seller_1",
      openRouterRunner: async () => ({
        ok: false,
        status: 503,
        error: "All free models busy",
      }),
    });

    const fallbackOut = await responder.handleCustomerText({
      remoteJid: "998877665544@lid",
      customerName: "Maha",
      text: "Lawn suit price?",
    });
    assert.equal(fallbackOut.shouldReply, true);
    assert.equal(fallbackOut.modelUsed, "catalogue-fallback");
    assert.ok(fallbackOut.replyText.includes("Embroidered Lawn Suit"));
    assert.ok(fallbackOut.replyText.includes("4200"));

    const sent = [];
    const lidDoc = db.collection("users").doc("seller_1").collection("orders").doc("lid_ord");
    const lidSnap = await lidDoc.get();
    const notifyRes = await processNotifyBuyerOrder({
      orderId: "lid_ord",
      orderData: lidSnap.data(),
      orderRefDoc: lidDoc,
      sendMessageFn: async (jid, text) => sent.push({ jid, text }),
      rateGuard: new SellerRateGuard({ delayMinMs: 0, delayMaxMs: 0 }),
    });
    assert.equal(notifyRes.sent, true);
    assert.equal(sent.length, 1);
    assert.equal(sent[0].jid, "998877665544@lid");
  });

  it("books order with payment link via deterministic fallback when AI fails and uses cached profile if Firestore hiccups", async () => {
    const db = createFakeFirestore({
      "users/seller_fb/shop_profile/config": {
        shopName: "Noor Silk",
        whatsappNumber: "03001234567",
        paymentMethod: "EASYPAISA",
        accountNumber: "03001234567",
        botActive: true,
      },
      "users/seller_fb/catalogue/p1": {
        name: "Rose Lawn Suit",
        pricePkr: 3500,
        available: true,
      },
    });

    const responder = new SellerAiResponder({
      db,
      uid: "seller_fb",
      env: { PUBLIC_URL: "https://shop-tunnel.trycloudflare.com" },
      profileRefreshMs: 1000,
      openRouterRunner: async () => ({
        ok: false,
        status: 429,
        error: "Rate limited",
      }),
    });

    // Warm cache, then simulate a transient Firestore outage on stale refresh
    await responder.loadSellerData(false, 10_000);
    const brokenCollection = db.collection.bind(db);
    db.collection = (name) => {
      if (name === "users") {
        return {
          doc: (uid) => ({
            collection: (sub) => ({
              doc: (id) => ({
                get: async () => {
                  throw new Error("Transient Firestore error");
                },
              }),
              get: async () => {
                throw new Error("Transient Firestore error");
              },
              add: (data) => brokenCollection("users").doc(uid).collection(sub).add(data),
            }),
          }),
        };
      }
      return brokenCollection(name);
    };

    const out = await responder.handleCustomerText({
      remoteJid: "923211234567@s.whatsapp.net",
      customerName: "Sana",
      text: "Yes, confirm 2x Rose Lawn Suit",
      nowMs: 20_000, // Past profileRefreshMs -> forces refresh attempt which falls back to cache
    });

    assert.equal(out.shouldReply, true);
    assert.equal(out.modelUsed, "catalogue-fallback-order");
    assert.ok(out.orderCreated);
    assert.equal(out.orderCreated.totalAmount, 7000);
    assert.ok(out.orderCreated.paymentLink.startsWith("https://shop-tunnel.trycloudflare.com/pay/"));
    assert.ok(out.replyText.includes(out.orderCreated.orderRef));
  });

  it("still delivers tappable paymentLink when QR image upload fails", async () => {
    const db = createFakeFirestore({
      "users/seller_qr/shop_profile/config": {
        shopName: "Hina Crafts",
        whatsappNumber: "03009998877",
        paymentMethod: "JAZZCASH",
        accountNumber: "03009998877",
        botActive: true,
      },
      "users/seller_qr/catalogue/p1": {
        name: "Silk Scarf",
        pricePkr: 1500,
        available: true,
      },
    });
    const env = { PUBLIC_URL: "https://qr-fallback.trycloudflare.com" };
    const mgr = new SessionManager({
      db,
      encryptionKey: crypto.randomBytes(32),
      env,
      config: {
        dailyCap: 50,
        repliesPerMinCap: 20,
        customerHourlyCap: 20,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
    });
    const entry = mgr._getOrCreateEntry("seller_qr");
    entry.state = "connected";
    const sentTexts = [];
    entry.socket = {
      async sendMessage(jid, payload) {
        if (payload.image) {
          throw new Error("Media upload failed");
        }
        sentTexts.push(payload.text);
        return { key: { id: `m_${sentTexts.length}`, remoteJid: jid } };
      },
      readMessages: async () => {},
      sendPresenceUpdate: async () => {},
    };
    entry.responder = new SellerAiResponder({
      db,
      uid: "seller_qr",
      env,
      openRouterRunner: async () => ({
        ok: true,
        modelUsed: "mock:free",
        rawText: "{}",
        parsedJson: {
          replyText: "Booked!",
          orderConfirmed: true,
          orderedItems: [{ productName: "Silk Scarf", quantity: 1 }],
          orderedItemsSummary: "1x Silk Scarf",
        },
      }),
    });

    await mgr._handleIncomingMessage(
      entry,
      {
        key: { id: "in_qr_fb", fromMe: false, remoteJid: "923211110000@s.whatsapp.net" },
        pushName: "Nida",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "Confirm 1 Silk Scarf" },
      },
      "notify"
    );

    assert.equal(sentTexts.length, 1);
    const matchedLinks = sentTexts[0].match(/https:\/\/qr-fallback\.trycloudflare\.com\/pay\/[a-f0-9]{64}/g) || [];
    assert.equal(matchedLinks.length, 1);
    assert.ok(sentTexts[0].includes("1x Silk Scarf"));
    await mgr.shutdown();
  });

  it("recovers from transient 405 close with refreshed version and emits fresh QR without deleting auth folder", async () => {
    const db = createFakeFirestore();
    const authRootDir = createTempAuthDir();
    let socketCreateCount = 0;
    const seenMeOnCreate = [];
    const mgr = new SessionManager({
      db,
      authRootDir,
      config: {
        dailyCap: 35,
        repliesPerMinCap: 15,
        customerHourlyCap: 20,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      fetchImpl: async () => ({
        ok: true,
        async text() {
          return 'client_revision":1056670190';
        },
      }),
      fetchLatestBaileysVersionFn: async () => ({ version: [2, 3000, 1043857760] }),
      socketFactory: async ({ auth }) => {
        socketCreateCount += 1;
        seenMeOnCreate.push(Boolean(auth?.creds?.me));
        const ev = new EventEmitter();
        const sock = {
          ev: {
            on: (name, fn) => ev.on(name, fn),
            removeAllListeners: () => ev.removeAllListeners(),
          },
          ws: { close() {} },
          end() {},
        };
        setTimeout(() => {
          if (socketCreateCount === 1) {
            ev.emit("connection.update", {
              connection: "close",
              lastDisconnect: { error: { output: { statusCode: 405 }, message: "Connection Failure" } },
            });
          } else {
            ev.emit("connection.update", { qr: "2@fresh_qr_payload_token" });
          }
        }, 15);
        return sock;
      },
    });

    try {
      const versionInfo = await mgr._getBaileysVersionFast();
      assert.equal(versionInfo.source, "sw.js");
      assert.ok(Array.isArray(versionInfo.version) && versionInfo.version[2] >= 1056633114);

      let qrRes = await mgr.requestPairingQr("uid_qr_recover");
      if (qrRes.pending) {
        await new Promise((r) => setTimeout(r, 650));
        qrRes = await mgr.requestPairingQr("uid_qr_recover");
      }
      assert.equal(qrRes.qr, "2@fresh_qr_payload_token");
      assert.equal(qrRes.state, "waiting_for_link");
      assert.equal(socketCreateCount, 2);
      assert.deepEqual(seenMeOnCreate, [false, false]);
      assert.equal(fs.existsSync(path.join(authRootDir, "uid_qr_recover")), true);

      const statusWithQr = mgr.getStatus("uid_qr_recover");
      assert.equal(statusWithQr.qr, "2@fresh_qr_payload_token");

      const out405 = classifyDisconnectOutcome({
        error: { output: { statusCode: 405 }, message: "Connection Failure" },
      });
      assert.equal(out405.fatal, false);
      assert.equal(out405.shouldReconnect, true);
      assert.equal(out405.invalidateVersion, true);
      assert.equal(out405.clearStoredSession, false);
    } finally {
      await mgr.shutdown();
      fs.rmSync(authRootDir, { recursive: true, force: true });
    }
  });

  it("persists only non-sensitive metadata in Firestore bridge_sessions and never credentials", async () => {
    const db = createFakeFirestore();
    await saveSessionMetadata(db, "s_meta", {
      status: "connected",
      installId: "inst_1",
      ownerInstanceId: "node_abc",
      phoneMasked: "+92300***4567",
      lastHeartbeatAtMs: 1_700_000_000_000,
    });
    const rawDoc = (await db.collection("bridge_sessions").doc("s_meta").get()).data();
    assert.equal(rawDoc.encryptedPayload, undefined);
    assert.equal(rawDoc.creds, undefined);
    assert.equal(rawDoc.installId, "inst_1");
    assert.equal(rawDoc.ownerInstanceId, "node_abc");
    assert.equal(rawDoc.status, "connected");

    const loaded = await loadSessionMetadata(db, "s_meta");
    assert.equal(loaded.installId, "inst_1");
    assert.equal(loaded.phoneMasked, "+92300***4567");

    await deleteSessionMetadata(db, "s_meta");
    const afterDelete = await loadSessionMetadata(db, "s_meta");
    assert.equal(afterDelete, null);
  });

  it("resubscribes buyer notification listener after transient snapshot errors", async () => {
    let attachCount = 0;
    let unsubCount = 0;
    const errorHandlers = [];
    const fakeDb = {
      collection() {
        return {
          doc() {
            return {
              collection() {
                return {
                  where() {
                    return {
                      onSnapshot(_onNext, onErr) {
                        attachCount += 1;
                        errorHandlers.push(onErr);
                        return () => {
                          unsubCount += 1;
                        };
                      },
                    };
                  },
                };
              },
            };
          },
        };
      },
    };

    const stop = startBuyerNotificationListener({
      db: fakeDb,
      uid: "seller_resub",
      getAllowedEmojis: () => "",
      sendMessageFn: async () => {},
      rateGuard: new SellerRateGuard({ dailyCap: 10, delayMinMs: 0, delayMaxMs: 0 }),
      logger: { error() {} },
      resubscribeDelayMs: 15,
    });

    assert.equal(attachCount, 1);
    errorHandlers[0](new Error("DEADLINE_EXCEEDED"));
    await new Promise((r) => setTimeout(r, 60));

    assert.equal(attachCount, 2);
    assert.equal(unsubCount, 1);
    stop();
    assert.equal(unsubCount, 2);
  });

  it("falls back safely when OpenRouter throws or order persistence fails in AI responder", async () => {
    const db = createFakeFirestore({
      "users/seller_ai_res/shop_profile/config": {
        shopName: "Zari House",
        botActive: true,
        accountNumber: "03001112233",
      },
      "users/seller_ai_res/catalogue/c1": {
        name: "Cotton Suit",
        pricePkr: 2500,
        available: true,
      },
    });

    const responderThrown = new SellerAiResponder({
      db,
      uid: "seller_ai_res",
      env: {},
      openRouterRunner: async () => {
        throw new Error("ECONNRESET");
      },
    });
    const thrownRes = await responderThrown.handleCustomerText({
      remoteJid: "923001234567@s.whatsapp.net",
      customerName: "Ayesha",
      text: "Yes, confirm 2 Cotton Suit",
      nowMs: 1000,
    });
    assert.equal(thrownRes.shouldReply, true);
    assert.ok(thrownRes.replyText.includes("Cotton Suit"));
    assert.equal(thrownRes.orderCreated?.totalAmount, 5000);

    const origCollection = db.collection.bind(db);
    let addCalls = 0;
    const failingOrdersDb = {
      collection(name) {
        const col = origCollection(name);
        if (name !== "users") return col;
        return {
          ...col,
          doc(id) {
            const userDoc = col.doc(id);
            return {
              ...userDoc,
              collection(sub) {
                const subCol = userDoc.collection(sub);
                if (sub !== "orders") return subCol;
                return {
                  ...subCol,
                  async add() {
                    addCalls += 1;
                    throw new Error("UNAVAILABLE");
                  },
                };
              },
            };
          },
        };
      },
    };

    const responderOrderFail = new SellerAiResponder({
      db: failingOrdersDb,
      uid: "seller_ai_res",
      env: {},
      openRouterRunner: async () => ({
        ok: true,
        modelUsed: "mock:free",
        rawText: "{}",
        parsedJson: {
          replyText: "Sure, noting your order!",
          orderConfirmed: true,
          orderedItems: [{ productName: "Cotton Suit", quantity: 1 }],
          orderedItemsSummary: "1x Cotton Suit",
        },
      }),
    });
    const orderFailRes = await responderOrderFail.handleCustomerText({
      remoteJid: "923009998887@s.whatsapp.net",
      customerName: "Sana",
      text: "Confirm 1 Cotton Suit",
      nowMs: 2000,
    });
    assert.equal(addCalls, 2);
    assert.equal(orderFailRes.shouldReply, true);
    assert.equal(orderFailRes.orderCreated, null);
    assert.ok(orderFailRes.replyText.includes("Rs. 2500"));
  });

  it("delivers polite fallback reply instead of silence when incoming handler throws while connected", async () => {
    const db = createFakeFirestore({
      "users/seller_fb_safe/shop_profile/config": {
        shopName: "Safe Shop",
        botActive: true,
      },
    });
    const mgr = new SessionManager({
      db,
      encryptionKey: crypto.randomBytes(32),
      env: {},
      config: {
        dailyCap: 50,
        repliesPerMinCap: 20,
        customerHourlyCap: 20,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      logger: { info() {}, warn() {}, error() {} },
    });
    const entry = mgr._getOrCreateEntry("seller_fb_safe");
    entry.state = "connected";
    const sent = [];
    entry.socket = {
      async sendMessage(jid, payload) {
        sent.push({ jid, text: payload.text });
        return { key: { id: "fb_1", remoteJid: jid } };
      },
      readMessages: async () => {},
      sendPresenceUpdate: async () => {},
    };
    entry.responder.handleCustomerText = async () => {
      throw new Error("unexpected responder crash");
    };

    await mgr._handleIncomingMessage(
      entry,
      {
        key: { id: "in_crash_1", fromMe: false, remoteJid: "923005556667@s.whatsapp.net" },
        pushName: "Bilal",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "Hi price?" },
      },
      "notify"
    );

    assert.equal(sent.length, 1);
    assert.ok(sent[0].text.includes("shop owner will reply to you shortly"));
    await mgr.shutdown();
  });

  it("replies to @lid first, falls back to key.senderPn on throw with lid_fallback log, and ignores remoteJidAlt", async () => {
    const db = createFakeFirestore({
      "users/seller_lid_fb/shop_profile/config": {
        shopName: "Noor Shop",
        botActive: true,
        accountNumber: "03001234567",
      },
      "users/seller_lid_fb/catalogue/c1": {
        name: "Lawn Suit",
        pricePkr: 3000,
        available: true,
      },
    });
    const mgr = new SessionManager({
      db,
      encryptionKey: crypto.randomBytes(32),
      env: {},
      config: {
        dailyCap: 50,
        repliesPerMinCap: 20,
        customerHourlyCap: 20,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      logger: { info() {}, warn() {}, error() {} },
    });
    const entry = mgr._getOrCreateEntry("seller_lid_fb");
    entry.state = "connected";
    const attempts = [];
    const delivered = [];
    entry.socket = {
      async sendMessage(jid, payload) {
        attempts.push(jid);
        if (jid.endsWith("@lid")) {
          throw new Error("No LID Signal session");
        }
        delivered.push({ jid, text: payload.text });
        return { key: { id: "lid_ok_1", remoteJid: jid } };
      },
      readMessages: async () => {},
      sendPresenceUpdate: async () => {},
    };

    await mgr._handleIncomingMessage(
      entry,
      {
        key: {
          id: "in_lid_1",
          fromMe: false,
          remoteJid: "123456789012345@lid",
          senderPn: "923001234567@s.whatsapp.net",
          remoteJidAlt: undefined,
          participantAlt: undefined,
          senderLid: undefined,
        },
        pushName: "Hina",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "Hi price?" },
      },
      "notify"
    );

    assert.equal(attempts[0], "123456789012345@lid");
    assert.equal(attempts[1], "923001234567@s.whatsapp.net");
    assert.equal(delivered.length, 1);
    assert.equal(delivered[0].jid, "923001234567@s.whatsapp.net");
    assert.ok(delivered[0].text.includes("Lawn Suit"));

    await new Promise((r) => setTimeout(r, 20));
    const logSnap = await db.collection("bridge_logs").doc("seller_lid_fb").collection("events").get();
    const lidFallbackLog = logSnap.docs
      .map((d) => d.data())
      .find((item) => item.step === "lid_fallback");
    assert.ok(lidFallbackLog, "expected lid_fallback entry in bridge_logs");
    assert.ok(lidFallbackLog.message.includes("***2345"), "expected masked @lid JID in log");
    assert.ok(lidFallbackLog.message.includes("***4567"), "expected masked senderPn JID in log");
    assert.ok(lidFallbackLog.message.includes("No LID Signal session"), "expected original error in log");

    // remoteJidAlt alone (when senderPn is undefined) must NOT be used as fallback
    const altOnlyFiltered = classifyIncomingMessage({
      key: {
        id: "in_alt_ignored",
        fromMe: false,
        remoteJid: "123456789012345@lid",
        remoteJidAlt: "923999999999@s.whatsapp.net",
        senderPn: undefined,
        participantAlt: undefined,
        senderLid: undefined,
      },
      message: { conversation: "hello" },
    });
    assert.equal(altOnlyFiltered.senderPn, "");
    await mgr.shutdown();
  });

  it("refreshes botActive quickly when cached as false instead of waiting full profileRefreshMs", async () => {
    const db = createFakeFirestore({
      "users/seller_flip/shop_profile/config": {
        shopName: "Hira Crafts",
        botActive: false,
      },
    });
    const responder = new SellerAiResponder({
      db,
      uid: "seller_flip",
      env: {},
      profileRefreshMs: 300_000,
    });

    const first = await responder.loadSellerData(false, 1_000);
    assert.equal(first.shopProfile.botActive, false);

    await db.collection("users").doc("seller_flip").collection("shop_profile").doc("config").set(
      { botActive: true },
      { merge: true }
    );

    const second = await responder.loadSellerData(false, 5_000);
    assert.equal(second.shopProfile.botActive, true);
  });
});

describe("11. Install binding, heartbeat, 7-day reaper, and FCM uninstall cleanup", () => {
  it("reports installMatched=false for mismatched installId and only deletes auth folder on explicit Reset while preserving business data", async () => {
    const db = createFakeFirestore({
      "users/seller_reinst/shop_profile/config": {
        shopName: "Ayesha Crafts",
        accountNumber: "03001234567",
        botActive: true,
      },
      "users/seller_reinst/orders/ord_keep_1": {
        orderRef: "SK-101",
        totalAmount: 2500,
      },
    });
    const authRootDir = createTempAuthDir();
    const sellerAuthDir = path.join(authRootDir, "seller_reinst");
    fs.mkdirSync(sellerAuthDir, { recursive: true, mode: 0o700 });
    fs.writeFileSync(
      path.join(sellerAuthDir, "creds.json"),
      JSON.stringify({ me: { id: "923001112233@s.whatsapp.net" } })
    );

    let logoutCount = 0;
    const mgr = new SessionManager({
      db,
      authRootDir,
      env: {},
      config: {
        dailyCap: 35,
        repliesPerMinCap: 6,
        customerHourlyCap: 6,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
        sessionTtlMs: 7 * 86_400_000,
      },
      socketFactory: async () => {
        const emitter = new EventEmitter();
        const sock = {
          ev: emitter,
          user: { id: "923001112233@s.whatsapp.net" },
          ws: { close() {} },
          end() {},
          async logout() {
            logoutCount += 1;
          },
        };
        setTimeout(() => emitter.emit("connection.update", { qr: "2@new_install_qr" }), 10);
        return sock;
      },
      logger: { info() {}, warn() {}, error() {} },
    });

    try {
      const entry = mgr._getOrCreateEntry("seller_reinst");
      entry.state = "connected";
      entry.installId = "install_old_1";
      entry.sessionId = "sess_old_1";
      entry.phoneMasked = "+92300***2233";
      entry.socket = {
        ev: new EventEmitter(),
        ws: { close() {} },
        end() {},
        async logout() {
          logoutCount += 1;
        },
      };
      await db.collection("bridge_sessions").doc("seller_reinst").set({
        uid: "seller_reinst",
        installId: "install_old_1",
        sessionId: "sess_old_1",
      });

      const oldStatus = mgr.getStatus("seller_reinst", { installId: "install_old_1" });
      assert.equal(oldStatus.state, "connected");
      assert.equal(oldStatus.installMatched, true);

      const mismatchStatus = mgr.getStatus("seller_reinst", { installId: "install_new_2" });
      assert.equal(mismatchStatus.state, "disconnected");
      assert.equal(mismatchStatus.installMatched, false);
      // Checking status or mismatched installId NEVER deletes the auth folder
      assert.equal(fs.existsSync(sellerAuthDir), true);

      // Explicit Reset Session deletes the auth folder and preserves business data
      await mgr.resetSellerSession("seller_reinst", { installId: "install_new_2" });
      assert.equal(logoutCount, 1);
      assert.equal(fs.existsSync(sellerAuthDir), false);

      const shopDoc = await db.collection("users").doc("seller_reinst").collection("shop_profile").doc("config").get();
      assert.equal(shopDoc.data().shopName, "Ayesha Crafts");
      assert.equal(shopDoc.data().botActive, false);
      const orderDoc = await db.collection("users").doc("seller_reinst").collection("orders").doc("ord_keep_1").get();
      assert.equal(orderDoc.exists, true);
    } finally {
      await mgr.shutdown();
      fs.rmSync(authRootDir, { recursive: true, force: true });
    }
  });

  it("keeps sessions younger than 7 days, reaps sessions older than 7 days, and reaps FCM UNREGISTERED tokens while preserving business data", async () => {
    const nowMs = 1_750_000_000_000;
    const sevenDaysMs = 7 * 86_400_000;
    const db = createFakeFirestore({
      "bridge_sessions/uid_recent": {
        uid: "uid_recent",
        installId: "inst_recent",
        lastHeartbeatAtMs: nowMs - 6 * 86_400_000,
        fcmToken: "fcm_valid",
      },
      "bridge_sessions/uid_stale": {
        uid: "uid_stale",
        installId: "inst_stale",
        lastHeartbeatAtMs: nowMs - sevenDaysMs - 60_000,
        fcmToken: "fcm_stale",
      },
      "bridge_sessions/uid_uninstalled": {
        uid: "uid_uninstalled",
        installId: "inst_gone",
        lastHeartbeatAtMs: nowMs - 3_600_000,
        fcmToken: "fcm_gone",
      },
      "users/uid_stale/shop_profile/config": {
        shopName: "Zara Boutique",
        accountNumber: "03112223344",
        botActive: true,
      },
      "users/uid_stale/orders/ord_1": {
        orderRef: "SK-900",
        totalAmount: 4200,
      },
      "users/uid_uninstalled/shop_profile/config": {
        shopName: "Noor Bakery",
        botActive: true,
      },
    });

    const mgr = new SessionManager({
      db,
      encryptionKey: crypto.randomBytes(32),
      env: {},
      config: {
        dailyCap: 35,
        repliesPerMinCap: 6,
        customerHourlyCap: 6,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
        sessionTtlMs: sevenDaysMs,
      },
      sendFcmFn: async ({ token }) => {
        if (token === "fcm_gone") {
          const err = new Error("Requested entity was not found.");
          err.code = "messaging/registration-token-not-registered";
          throw err;
        }
        return "msg_id_ok";
      },
      logger: { info() {}, warn() {}, error() {} },
    });

    const summary = await mgr.reapStaleSessions({ nowMs });
    assert.equal(summary.checked, 3);
    assert.equal(summary.reaped, 2);

    assert.equal((await db.collection("bridge_sessions").doc("uid_recent").get()).exists, true);
    assert.equal((await db.collection("bridge_sessions").doc("uid_stale").get()).exists, false);
    assert.equal((await db.collection("bridge_sessions").doc("uid_uninstalled").get()).exists, false);

    // botActive set to false for reaped sessions, but shopName and orders stay intact
    const staleProfile = (await db.collection("users").doc("uid_stale").collection("shop_profile").doc("config").get()).data();
    assert.equal(staleProfile.botActive, false);
    assert.equal(staleProfile.shopName, "Zara Boutique");
    assert.equal((await db.collection("users").doc("uid_stale").collection("orders").doc("ord_1").get()).exists, true);

    const uninstalledProfile = (await db.collection("users").doc("uid_uninstalled").collection("shop_profile").doc("config").get()).data();
    assert.equal(uninstalledProfile.botActive, false);
    assert.equal(uninstalledProfile.shopName, "Noor Bakery");

    await mgr.shutdown();
  });

  it("handles POST /heartbeat and protects POST /internal/reap-stale with X-Cron-Secret", async () => {
    const db = createFakeFirestore({
      "bridge_sessions/seller_hb": {
        uid: "seller_hb",
        installId: "inst_hb_1",
        lastHeartbeatAtMs: 1000,
      },
    });
    const mgr = new SessionManager({
      db,
      encryptionKey: crypto.randomBytes(32),
      env: {},
      config: {
        dailyCap: 35,
        repliesPerMinCap: 6,
        customerHourlyCap: 6,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
        sessionTtlMs: 7 * 86_400_000,
      },
      logger: { info() {}, warn() {}, error() {} },
    });

    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async (tok) => {
        if (tok === "tok_hb") return { uid: "seller_hb" };
        throw new Error("bad token");
      },
      db,
      env: { BRIDGE_CRON_SECRET: "super-secret-cron-123" },
    });

    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;
    try {
      const badCron = await fetch(`${baseUrl}/internal/reap-stale`, {
        method: "POST",
        headers: { "X-Cron-Secret": "wrong-secret" },
      });
      assert.equal(badCron.status, 401);

      const okCron = await fetch(`${baseUrl}/internal/reap-stale`, {
        method: "POST",
        headers: { "X-Cron-Secret": "super-secret-cron-123" },
      });
      assert.equal(okCron.status, 200);
      const cronJson = await okCron.json();
      assert.equal(cronJson.ok, true);

      const hbRes = await fetch(`${baseUrl}/heartbeat`, {
        method: "POST",
        headers: {
          Authorization: "Bearer tok_hb",
          "X-Install-Id": "inst_hb_1",
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ fcmToken: "fcm_fresh_tok" }),
      });
      assert.equal(hbRes.status, 200);
      const hbJson = await hbRes.json();
      assert.equal(hbJson.ok, true);
      assert.equal(hbJson.installMatched, true);

      const updatedDoc = (await db.collection("bridge_sessions").doc("seller_hb").get()).data();
      assert.equal(updatedDoc.fcmToken, "fcm_fresh_tok");
      assert.ok(updatedDoc.lastHeartbeatAtMs > 1000);
    } finally {
      server.close();
      await mgr.shutdown();
    }
  });
});

describe("12. Firestore bridge logs, /health telemetry, and Dev endpoints", () => {
  it("masks JIDs to last 4 digits, clamps message to 200 chars, previews customer text to 30 chars, redacts secrets, and caps at 200 logs", async () => {
    assert.equal(maskJidLast4("923001234567@s.whatsapp.net"), "***4567");
    assert.equal(maskJidLast4("123456789012345@lid"), "***2345");
    assert.equal(maskJidLast4(""), "");

    const preview = previewCustomerText("Assalam-o-Alaikum, please tell me price of rose lawn suit");
    assert.ok(preview.length <= 30);

    const redacted = redactLogMessage(
      "Failed Bearer eyJhbGciOiJIUzI1NiJ9.secret.sig api_key=sk-or-v1-abcdef123456789012345678 " + "x".repeat(250)
    );
    assert.ok(redacted.length <= 200);
    assert.ok(!redacted.includes("eyJhbGciOiJIUzI1NiJ9"));
    assert.ok(!redacted.includes("sk-or-v1-abcdef"));

    const db = createFakeFirestore();
    const bLogger = new BridgeFirestoreLogger({
      db,
      logger: { info() {}, warn() {}, error() {} },
      maxEntries: 5,
      pruneEveryWrites: 2,
    });

    for (let i = 1; i <= 8; i++) {
      await bLogger.log("uid_logs", {
        level: "info",
        step: "upsert_received",
        message: `event ${i}`,
        jid: "923001234567@s.whatsapp.net",
        ts: 1000 + i,
      });
    }

    const snap = await db.collection("bridge_logs").doc("uid_logs").collection("events").get();
    assert.equal(snap.docs.length, 5);
    const messages = snap.docs.map((d) => d.data().message).sort();
    assert.deepEqual(messages, ["event 4", "event 5", "event 6", "event 7", "event 8"]);

    const cleared = await bLogger.clearLogs("uid_logs");
    assert.equal(cleared, 5);
    const afterClear = await db.collection("bridge_logs").doc("uid_logs").collection("events").get();
    assert.equal(afterClear.docs.length, 0);
  });

  it("exposes telemetry on /health and supports /test-reply, /connect, /reset, and /logs/clear", async () => {
    const db = createFakeFirestore({
      "users/seller_dev/shop_profile/config": {
        shopName: "Noor Studio",
        botActive: true,
      },
    });
    const authRootDir = createTempAuthDir();
    const mgr = new SessionManager({
      db,
      authRootDir,
      env: {},
      config: {
        dailyCap: 35,
        repliesPerMinCap: 10,
        customerHourlyCap: 10,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      logger: { info() {}, warn() {}, error() {} },
    });

    const entry = mgr._getOrCreateEntry("seller_dev");
    entry.state = "connected";
    entry.connectionState = "connected";
    entry.lastStatusCode = 200;
    entry.lastIncomingAtMs = 1_700_000_001_000;
    entry.lastBotActive = true;
    const sent = [];
    entry.socket = {
      async sendMessage(jid, payload) {
        sent.push({ jid, text: payload.text });
        return { key: { id: "t_1", remoteJid: jid } };
      },
      sendPresenceUpdate: async () => {},
      ev: { removeAllListeners() {} },
      ws: { close() {} },
    };

    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async (token) => {
        if (token === "tok_dev") return { uid: "seller_dev" };
        throw new Error("Invalid");
      },
      db,
    });
    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;

    try {
      const healthRes = await fetch(`${baseUrl}/health`, {
        headers: { Authorization: "Bearer tok_dev" },
      });
      assert.equal(healthRes.status, 200);
      const health = await healthRes.json();
      assert.equal(health.ok, true);
      assert.equal(health.connectionState, "connected");
      assert.equal(health.lastStatusCode, 200);
      assert.equal(health.activeSessions, 1);
      assert.equal(health.lastIncomingAtMs, 1_700_000_001_000);
      assert.equal(health.botActive, true);

      const testRes = await fetch(`${baseUrl}/test-reply`, {
        method: "POST",
        headers: {
          Authorization: "Bearer tok_dev",
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ phone: "03001234567" }),
      });
      assert.equal(testRes.status, 200);
      const testJson = await testRes.json();
      assert.equal(testJson.ok, true);
      assert.equal(testJson.targetJidMasked, "***4567");
      assert.equal(sent.length, 1);
      assert.equal(sent[0].jid, "923001234567@s.whatsapp.net");

      // POST /whitelist saves normalized numbers, updates Firestore & rateGuard, and GET /whitelist returns them
      const wlPostRes = await fetch(`${baseUrl}/whitelist`, {
        method: "POST",
        headers: {
          Authorization: "Bearer tok_dev",
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ numbers: ["03001234567", "+92 321-9876543"] }),
      });
      assert.equal(wlPostRes.status, 200);
      const wlPostJson = await wlPostRes.json();
      assert.deepEqual(wlPostJson.whitelistedNumbers, [
        "923001234567@s.whatsapp.net",
        "923219876543@s.whatsapp.net",
      ]);

      const wlGetRes = await fetch(`${baseUrl}/whitelist`, {
        headers: { Authorization: "Bearer tok_dev" },
      });
      assert.equal(wlGetRes.status, 200);
      const wlGetJson = await wlGetRes.json();
      assert.deepEqual(wlGetJson.whitelistedNumbers, [
        "923001234567@s.whatsapp.net",
        "923219876543@s.whatsapp.net",
      ]);
      const profileSnap = await db.collection("users").doc("seller_dev").collection("shop_profile").doc("config").get();
      assert.deepEqual(profileSnap.data().whitelistedNumbers, [
        "923001234567@s.whatsapp.net",
        "923219876543@s.whatsapp.net",
      ]);

      // POST /behavior and GET /behavior update caps, delay, and instructions live + in Firestore
      const behaviorPostRes = await fetch(`${baseUrl}/behavior`, {
        method: "POST",
        headers: {
          Authorization: "Bearer tok_dev",
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          botInstructions: "Reply in short Roman Urdu and ask delivery city.",
          dailyCap: 1000,
          repliesPerMinCap: 40,
          customerHourlyCap: 80,
          delayMinMs: 500,
          delayMaxMs: 1200,
        }),
      });
      assert.equal(behaviorPostRes.status, 200);
      const behaviorPostJson = await behaviorPostRes.json();
      assert.equal(behaviorPostJson.dailyCap, 1000);
      assert.equal(behaviorPostJson.delayMinMs, 500);
      assert.equal(behaviorPostJson.delayMaxMs, 1200);
      assert.equal(behaviorPostJson.botInstructions, "Reply in short Roman Urdu and ask delivery city.");

      const behaviorGetRes = await fetch(`${baseUrl}/behavior`, {
        headers: { Authorization: "Bearer tok_dev" },
      });
      assert.equal(behaviorGetRes.status, 200);
      const behaviorGetJson = await behaviorGetRes.json();
      assert.equal(behaviorGetJson.dailyCap, 1000);
      assert.equal(behaviorGetJson.botInstructions, "Reply in short Roman Urdu and ask delivery city.");

      // Verify SellerAiResponder injects botInstructions into OpenRouter system prompt
      let capturedSystemPrompt = "";
      const policyResponder = new SellerAiResponder({
        db: createFakeFirestore({
          "users/seller_pol/shop_profile/config": {
            shopName: "Zari House",
            botActive: true,
            botInstructions: "Delivery charges Rs. 200 across Pakistan.",
          },
          "users/seller_pol/catalogue/p1": {
            name: "Kurta",
            pricePkr: 2500,
            available: true,
          },
        }),
        uid: "seller_pol",
        openRouterRunner: async ({ messages }) => {
          capturedSystemPrompt = messages[0]?.content || "";
          return {
            ok: true,
            modelUsed: "mock:free",
            rawText: "{}",
            parsedJson: { replyText: "Kurta is Rs. 2,500." },
          };
        },
      });
      await policyResponder.handleCustomerText({
        remoteJid: "923001112233@s.whatsapp.net",
        text: "Kurta price?",
      });
      assert.ok(capturedSystemPrompt.includes("Delivery charges Rs. 200 across Pakistan."));
      policyResponder.stopListeners();

      const clearRes = await fetch(`${baseUrl}/logs/clear`, {
        method: "POST",
        headers: { Authorization: "Bearer tok_dev" },
      });
      assert.equal(clearRes.status, 200);
      const clearJson = await clearRes.json();
      assert.equal(clearJson.ok, true);

      const resetRes = await fetch(`${baseUrl}/reset`, {
        method: "POST",
        headers: { Authorization: "Bearer tok_dev" },
      });
      assert.equal(resetRes.status, 200);
      const resetJson = await resetRes.json();
      assert.equal(resetJson.state, "disconnected");

      // Unauthenticated /health returns only { ok: true } without session details
      const publicHealthRes = await fetch(`${baseUrl}/health`);
      assert.equal(publicHealthRes.status, 200);
      const publicHealthJson = await publicHealthRes.json();
      assert.deepEqual(publicHealthJson, { ok: true });

      // Invalid Authorization header on /health returns 401
      const badHealthRes = await fetch(`${baseUrl}/health`, {
        headers: { Authorization: "Bearer invalid_token" },
      });
      assert.equal(badHealthRes.status, 401);
    } finally {
      server.close();
      await mgr.shutdown();
      fs.rmSync(authRootDir, { recursive: true, force: true });
    }
  });
});

describe("13. WhatsApp sw.js version resolution, 405 stop after 3 attempts, and tunnel URL validator", () => {
  it("resolves live revision from web.whatsapp.com/sw.js, caches it, and only accepts strictly higher Baileys version", async () => {
    const db = createFakeFirestore();
    let swCalls = 0;
    const mgr = new SessionManager({
      db,
      encryptionKey: crypto.randomBytes(32),
      config: {
        dailyCap: 35,
        repliesPerMinCap: 6,
        customerHourlyCap: 6,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      fetchImpl: async () => {
        swCalls += 1;
        return {
          ok: true,
          async text() {
            return 'self.__BUILD_INFO__={"client_revision":1056639999};';
          },
        };
      },
      fetchLatestBaileysVersionFn: async () => ({ version: [2, 3000, 1043857760] }),
      logger: { info() {}, warn() {}, error() {} },
    });

    const first = await mgr._resolveWhatsAppVersion();
    assert.deepEqual(first.version, [2, 3000, 1056639999]);
    assert.equal(first.source, "sw.js");
    assert.equal(swCalls, 1);

    const cached = await mgr._resolveWhatsAppVersion();
    assert.deepEqual(cached.version, [2, 3000, 1056639999]);
    assert.equal(cached.source, "cache");
    assert.equal(swCalls, 1);

    // Falls back to hardcoded [2, 3000, 1056633114] when both sources fail on cold start
    const coldMgr = new SessionManager({
      db,
      encryptionKey: crypto.randomBytes(32),
      config: {
        dailyCap: 35,
        repliesPerMinCap: 6,
        customerHourlyCap: 6,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      fetchImpl: async () => {
        throw new Error("network down");
      },
      fetchLatestBaileysVersionFn: async () => {
        throw new Error("baileys fetch down");
      },
      logger: { info() {}, warn() {}, error() {} },
    });
    const fallbackRes = await coldMgr._resolveWhatsAppVersion();
    assert.deepEqual(fallbackRes.version, FALLBACK_BAILEYS_VERSION);
    assert.equal(fallbackRes.source, "fallback");

    await mgr.shutdown();
    await coldMgr.shutdown();
  });

  it("classifies 405 as version handshake error without clearing session and reserves restricted text for 403", () => {
    const out405 = classifyDisconnectOutcome({ error: { output: { statusCode: 405 }, message: "Connection Failure" } });
    assert.equal(out405.statusCode, 405);
    assert.equal(out405.clearStoredSession, false);
    assert.equal(out405.reason, HANDSHAKE_405_ERROR_MESSAGE);
    assert.ok(!out405.reason.toLowerCase().includes("restricted"));

    const out403 = classifyDisconnectOutcome({ error: { output: { statusCode: 403 }, message: "Forbidden" } });
    assert.equal(out403.statusCode, 403);
    assert.equal(out403.fatal, true);
    assert.ok(out403.reason.toLowerCase().includes("restricted or blocked"));
  });

  it("validates trycloudflare.com tunnel URLs strictly", () => {
    assert.equal(
      validateTunnelUrl("https://abc-123-xyz.trycloudflare.com"),
      "https://abc-123-xyz.trycloudflare.com"
    );
    assert.throws(() => validateTunnelUrl("http://abc.trycloudflare.com"));
    assert.throws(() => validateTunnelUrl("https://evil.example.com"));
    assert.throws(() => validateTunnelUrl("https://abc.trycloudflare.com/extra"));
  });
});

describe("14. Baileys 6.7.24 @lid direct reply, senderPn fallback, and unified customer key", () => {
  it("replies directly to @lid first, maps @lid and senderPn forms to one customer key, and preserves phone/lid order & notification routing", async () => {
    const db = createFakeFirestore({
      "users/seller_lid_key/shop_profile/config": {
        shopName: "Meher Closet",
        whatsappNumber: "03009991111",
        paymentMethod: "EASYPAISA",
        accountNumber: "03009991111",
        botActive: true,
      },
      "users/seller_lid_key/catalogue/c1": {
        name: "Chiffon Suit",
        pricePkr: 4500,
        available: true,
      },
    });
    const messagesSeen = [];
    const mgr = new SessionManager({
      db,
      env: {},
      config: {
        dailyCap: 50,
        repliesPerMinCap: 20,
        customerHourlyCap: 2,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      logger: { info() {}, warn() {}, error() {} },
    });

    const entry = mgr._getOrCreateEntry("seller_lid_key");
    entry.state = "connected";
    const sent = [];
    entry.socket = {
      user: { id: "923009991111:1@s.whatsapp.net" },
      async sendMessage(jid, payload) {
        sent.push({ jid, text: payload.text });
        return { key: { id: `out_${sent.length}`, remoteJid: jid } };
      },
      readMessages: async () => {},
      sendPresenceUpdate: async () => {},
    };
    entry.responder = new SellerAiResponder({
      db,
      uid: "seller_lid_key",
      env: {},
      openRouterRunner: async ({ messages }) => {
        messagesSeen.push(messages.slice());
        const lastUser = String(messages[messages.length - 1]?.content || "").toLowerCase();
        if (lastUser.includes("confirm")) {
          return {
            ok: true,
            modelUsed: "mock:free",
            rawText: "{}",
            parsedJson: {
              replyText: "Order noted",
              orderConfirmed: true,
              orderedItems: [{ productName: "Chiffon Suit", quantity: 1 }],
              orderedItemsSummary: "1x Chiffon Suit",
            },
          };
        }
        return {
          ok: true,
          modelUsed: "mock:free",
          rawText: "{}",
          parsedJson: { replyText: "Chiffon Suit is Rs. 4,500." },
        };
      },
    });

    const lidJid = "243519773208378@lid";
    const phoneJid = "923001234567@s.whatsapp.net";

    // Message 1: arrives on @lid with key.senderPn set and Alt/Lid fields undefined
    await mgr._handleIncomingMessage(
      entry,
      {
        key: {
          id: "m_lid_1",
          fromMe: false,
          remoteJid: lidJid,
          senderPn: phoneJid,
          remoteJidAlt: undefined,
          participantAlt: undefined,
          senderLid: undefined,
        },
        pushName: "Sana",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "Price of Chiffon Suit?" },
      },
      "notify"
    );

    // First send succeeds directly on @lid without triggering senderPn fallback
    assert.equal(sent.length, 1);
    assert.equal(sent[0].jid, lidJid);

    // Message 2: same buyer arrives from @s.whatsapp.net form -> same customer key (shares memory & cap)
    await mgr._handleIncomingMessage(
      entry,
      {
        key: {
          id: "m_pn_2",
          fromMe: false,
          remoteJid: phoneJid,
        },
        pushName: "Sana",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "Please confirm 1 Chiffon Suit" },
      },
      "notify"
    );

    assert.equal(messagesSeen.length, 2);
    // Turn 2 messages = [system, user("Price..."), assistant("Chiffon Suit..."), user("Please confirm...")]
    assert.equal(messagesSeen[1].length, 4, "phone form must inherit conversation memory from @lid turn");
    assert.equal(sent[1].jid, phoneJid);

    // Check order record stored real phone digits from senderPn and preserved lidJid mapping
    const ordersSnap = await db.collection("users").doc("seller_lid_key").collection("orders").get();
    assert.equal(ordersSnap.docs.length, 1);
    const createdOrder = ordersSnap.docs[0].data();
    assert.equal(createdOrder.customerPhone, "923001234567");
    assert.equal(resolveOrderBuyerTargetJid(createdOrder), phoneJid);

    // Payment notification uses the real phone from senderPn
    const notifyRes = await mgr.notifyOrderPaid("seller_lid_key", ordersSnap.docs[0].id, createdOrder);
    assert.equal(notifyRes.buyerSent, true);
    assert.equal(sent.find((m) => String(m.text || "").includes("confirmed PAID"))?.jid, phoneJid);

    // Message 3: same buyer hits customerHourlyCap=2 even on a subsequent @lid-only message
    await mgr._handleIncomingMessage(
      entry,
      {
        key: {
          id: "m_lid_3",
          fromMe: false,
          remoteJid: lidJid,
        },
        pushName: "Sana",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "Are you there?" },
      },
      "notify"
    );

    assert.equal(
      normalizeCustomerKey(lidJid),
      normalizeCustomerKey("243519773208378@lid")
    );
    assert.equal(entry.rateGuard.resolveCustomerKey(lidJid), phoneJid);
    assert.equal(entry.rateGuard.resolveCustomerKey(phoneJid), phoneJid);
    assert.equal(entry.rateGuard.canSendReply(lidJid).reason, "customer_hourly_cap_reached");
    assert.equal(entry.rateGuard.canSendReply(phoneJid).reason, "customer_hourly_cap_reached");

    // Failed @lid send during third-turn notice falls back to senderPn resolved via alias/map
    const lidFailMgr = new SessionManager({
      db,
      env: {},
      config: {
        dailyCap: 50,
        repliesPerMinCap: 20,
        customerHourlyCap: 2,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      logger: { info() {}, warn() {}, error() {} },
    });
    const failEntry = lidFailMgr._getOrCreateEntry("seller_lid_key");
    failEntry.state = "connected";
    const attempts = [];
    failEntry.socket = {
      async sendMessage(jid) {
        attempts.push(jid);
        if (jid === lidJid) throw new Error("lid send failed");
        return { key: { id: "fb_ok", remoteJid: jid } };
      },
      readMessages: async () => {},
      sendPresenceUpdate: async () => {},
    };
    await lidFailMgr._handleIncomingMessage(
      failEntry,
      {
        key: {
          id: "m_fail_only",
          fromMe: false,
          remoteJid: lidJid,
          senderPn: phoneJid,
          remoteJidAlt: undefined,
          participantAlt: undefined,
          senderLid: undefined,
        },
        pushName: "Sana",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "Price?" },
      },
      "notify"
    );
    assert.deepEqual(attempts, [lidJid, phoneJid]);

    // Pure @lid buyer (no senderPn) must NOT turn @lid digits into a fake @s.whatsapp.net phone
    assert.equal(normalizePakistaniPhone("888877776666555@lid").ok, false);
    assert.equal(
      resolveOrderBuyerTargetJid({ customerPhone: "888877776666555@lid", customerJid: "888877776666555@lid" }),
      "888877776666555@lid"
    );

    // If pure @lid arrives first and later arrives with senderPn, rate hits migrate under the phone key
    const guard = new SellerRateGuard({ customerHourlyCap: 2, delayMinMs: 0, delayMaxMs: 0 });
    const pureLid = "777766665555444@lid";
    const t0 = 1_700_000_000_000;
    assert.equal(guard.canSendReply(pureLid, t0).allowed, true);
    guard.recordReplySent(pureLid, t0);
    guard.appendCustomerTurn(pureLid, true, "First lid message", t0);
    guard.linkCustomerAlias(pureLid, phoneJid);
    assert.equal(guard.canSendReply(phoneJid, t0 + 1000).allowed, true);
    guard.recordReplySent(phoneJid, t0 + 1000);
    assert.equal(guard.canSendReply(pureLid, t0 + 2000).reason, "customer_hourly_cap_reached");
    assert.equal(guard.canSendReply(phoneJid, t0 + 2000).reason, "customer_hourly_cap_reached");
    assert.equal(guard.getCustomerHistory(phoneJid, t0 + 2000).length, 1);

    await mgr.shutdown();
    await lidFailMgr.shutdown();
  });
});

describe("15. Local disk auth reload on 515, disconnect folder retention, startup restore, and Connect reuse", () => {
  it("reloads disk creds on 515 after pairing without emitting QR and keeps one live socket", async () => {
    const db = createFakeFirestore();
    const authRootDir = createTempAuthDir();
    const sockets = [];
    const seenMe = [];
    let endCount = 0;

    const mgr = new SessionManager({
      db,
      authRootDir,
      config: {
        dailyCap: 35,
        repliesPerMinCap: 15,
        customerHourlyCap: 20,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      fetchImpl: async () => ({
        ok: true,
        async text() {
          return 'client_revision":1056670190';
        },
      }),
      socketFactory: async ({ auth }) => {
        seenMe.push(Boolean(auth?.creds?.me?.id));
        const ev = new EventEmitter();
        let ended = false;
        const sock = {
          ev: {
            on: (name, fn) => ev.on(name, fn),
            removeAllListeners: () => ev.removeAllListeners(),
          },
          ws: { close() {} },
          end() {
            if (!ended) {
              ended = true;
              endCount += 1;
            }
          },
          isEnded: () => ended,
          emit: (name, payload) => ev.emit(name, payload),
          auth,
        };
        sockets.push(sock);
        return sock;
      },
      logger: { info() {}, warn() {}, error() {} },
    });

    try {
      await mgr.connectSeller("uid_pair_515");
      assert.equal(sockets.length, 1);
      assert.deepEqual(seenMe, [false]);

      // Pair: set creds.me and emit creds.update so useMultiFileAuthState persists creds.json to disk
      sockets[0].auth.creds.me = { id: "923001234567:1@s.whatsapp.net", name: "Seller" };
      sockets[0].emit("creds.update", { me: sockets[0].auth.creds.me });
      await mgr.sessions.get("uid_pair_515").credsSaveQueue;

      // WhatsApp closes socket with 515 after pairing
      sockets[0].emit("connection.update", {
        connection: "close",
        lastDisconnect: { error: { output: { statusCode: 515 }, message: "Stream Errored (restart required)" } },
      });

      await new Promise((r) => setTimeout(r, 80));

      assert.equal(endCount >= 1, true);
      assert.equal(sockets[0].isEnded(), true);
      assert.equal(sockets.length, 2);
      assert.deepEqual(seenMe, [false, true]);
      assert.equal(sockets.filter((s) => !s.isEnded()).length, 1);

      // Even if WA emits a stray QR on the paired second socket, it must be suppressed and logged
      sockets[1].emit("connection.update", { qr: "2@unexpected_qr_after_pairing" });
      assert.equal(mgr.getStatus("uid_pair_515").qr, "");

      sockets[1].emit("connection.update", { connection: "open" });
      assert.equal(mgr.getStatus("uid_pair_515").state, "connected");
    } finally {
      await mgr.shutdown();
      fs.rmSync(authRootDir, { recursive: true, force: true });
    }
  });

  it("preserves auth folder across 515, 408, 405, 428 and deletes it only on 401 loggedOut", async () => {
    const db = createFakeFirestore();
    const authRootDir = createTempAuthDir();
    const uid = "uid_keep_folder";
    const mgr = new SessionManager({
      db,
      authRootDir,
      config: {
        dailyCap: 35,
        repliesPerMinCap: 15,
        customerHourlyCap: 20,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      fetchImpl: async () => ({
        ok: true,
        async text() {
          return 'client_revision":1056670190';
        },
      }),
      socketFactory: async () => {
        const ev = new EventEmitter();
        return {
          ev: {
            on: (name, fn) => ev.on(name, fn),
            removeAllListeners: () => ev.removeAllListeners(),
          },
          ws: { close() {} },
          end() {},
          emit: (name, payload) => ev.emit(name, payload),
        };
      },
      logger: { info() {}, warn() {}, error() {} },
    });

    try {
      for (const code of [515, 408, 405, 428]) {
        const out = classifyDisconnectOutcome({ error: { output: { statusCode: code }, message: `err_${code}` } });
        assert.equal(out.clearStoredSession, false, `status ${code} must never delete auth folder`);
      }

      const start = await mgr.connectSeller(uid);
      assert.ok(start);
      const sellerDir = path.join(authRootDir, uid);
      fs.writeFileSync(path.join(sellerDir, "creds.json"), JSON.stringify({ me: { id: "923001112222:1@s.whatsapp.net" } }));

      const entry = mgr.sessions.get(uid);
      // Force close with 408 and 428 -> folder remains intact
      for (const code of [408, 428]) {
        if (!entry.socket) {
          await mgr._startSocket(uid);
        }
        const sock = entry.socket;
        assert.ok(sock);
        sock.emit("connection.update", {
          connection: "close",
          lastDisconnect: { error: { output: { statusCode: code }, message: `close_${code}` } },
        });
        await new Promise((r) => setTimeout(r, 20));
        assert.equal(fs.existsSync(sellerDir), true, `folder must exist after ${code}`);
        if (entry.reconnectTimer) {
          clearTimeout(entry.reconnectTimer);
          entry.reconnectTimer = null;
        }
      }

      // Now close with 401 loggedOut -> auth folder MUST be deleted
      await mgr._startSocket(uid);
      assert.ok(entry.socket);
      entry.socket.emit("connection.update", {
        connection: "close",
        lastDisconnect: { error: { output: { statusCode: 401 }, message: "loggedOut" } },
      });
      await new Promise((r) => setTimeout(r, 40));
      assert.equal(fs.existsSync(sellerDir), false);
    } finally {
      await mgr.shutdown();
      fs.rmSync(authRootDir, { recursive: true, force: true });
    }
  });

  it("restores paired auth folders at startup without QR and skips unpaired folders, and reuses active QR socket on repeated Connect", async () => {
    const db = createFakeFirestore();
    const authRootDir = createTempAuthDir();
    const pairedDir = path.join(authRootDir, "uid_paired");
    const unpairedDir = path.join(authRootDir, "uid_unpaired");
    fs.mkdirSync(pairedDir, { recursive: true, mode: 0o700 });
    fs.mkdirSync(unpairedDir, { recursive: true, mode: 0o700 });
    fs.writeFileSync(path.join(pairedDir, "creds.json"), JSON.stringify({ me: { id: "923005551111:1@s.whatsapp.net" } }));
    fs.writeFileSync(path.join(unpairedDir, "creds.json"), JSON.stringify({ noiseKey: { private: "x" } }));

    const createdForAuthDirs = [];
    const mgr = new SessionManager({
      db,
      authRootDir,
      startupStaggerMs: 0,
      config: {
        dailyCap: 35,
        repliesPerMinCap: 15,
        customerHourlyCap: 20,
        delayMinMs: 0,
        delayMaxMs: 0,
        customerMemoryTtlMs: 900_000,
        profileRefreshMs: 300_000,
      },
      fetchImpl: async () => ({
        ok: true,
        async text() {
          return 'client_revision":1056670190';
        },
      }),
      socketFactory: async ({ authDir }) => {
        createdForAuthDirs.push(path.basename(authDir));
        const ev = new EventEmitter();
        setTimeout(() => ev.emit("connection.update", { qr: `2@qr_for_${path.basename(authDir)}` }), 10);
        return {
          ev: {
            on: (name, fn) => ev.on(name, fn),
            removeAllListeners: () => ev.removeAllListeners(),
          },
          ws: { close() {} },
          end() {},
        };
      },
      useMultiFileAuthStateFn: async (dir) => {
        const credsPath = path.join(dir, "creds.json");
        const creds = fs.existsSync(credsPath) ? JSON.parse(fs.readFileSync(credsPath, "utf8")) : {};
        return {
          state: { creds, keys: { get: async () => ({}), set: async () => {} } },
          saveCreds: async () => {},
        };
      },
      logger: { info() {}, warn() {}, error() {} },
    });

    try {
      const restoredCount = await mgr.startAllStoredSessions();
      assert.equal(restoredCount, 1);
      assert.deepEqual(createdForAuthDirs, ["uid_paired"]);

      // Repeated connectSeller calls while QR is active must reuse the same single socket
      const s1 = await mgr.connectSeller("uid_unpaired");
      await new Promise((r) => setTimeout(r, 30));
      const s2 = await mgr.connectSeller("uid_unpaired");
      const s3 = await mgr.connectSeller("uid_unpaired");
      assert.equal(createdForAuthDirs.filter((d) => d === "uid_unpaired").length, 1);
      assert.ok(s2.qr && s2.qr === s3.qr);
      assert.ok(s1);
    } finally {
      await mgr.shutdown();
      fs.rmSync(authRootDir, { recursive: true, force: true });
    }
  });
});

describe("16. Bridge POST /ai proxy fallback endpoint", () => {
  it("authenticates seller Firebase token and runs shared AI task via bridge aiRunner", async () => {
    const fakeDb = createFakeFirestore({});
    const authRootDir = createTempAuthDir();
    const mgr = new SessionManager({
      db: fakeDb,
      authRootDir,
      startupStaggerMs: 0,
      logger: { info() {}, warn() {}, error() {} },
    });
    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async (token) => {
        if (token === "valid-tok") return { uid: "seller_ai" };
        throw new Error("Invalid token");
      },
      env: { GROQ_API_KEY: "test-groq-key" },
      aiRunner: async () => ({
        ok: true,
        status: 200,
        modelUsed: "qwen/qwen3.8-27b",
        rawText: '{"status":"ok"}',
        parsedJson: { status: "ok" },
        attempts: [{ provider: "groq", model: "qwen/qwen3.8-27b", status: 200, error: null, latencyMs: 42 }],
      }),
    });

    await new Promise((r) => server.listen(0, "127.0.0.1", r));
    const port = server.address().port;
    try {
      const unauth = await fetch(`http://127.0.0.1:${port}/ai`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ task: "ping" }),
      });
      assert.equal(unauth.status, 401);

      const okRes = await fetch(`http://127.0.0.1:${port}/ai`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: "Bearer valid-tok",
        },
        body: JSON.stringify({ task: "ping" }),
      });
      assert.equal(okRes.status, 200);
      const data = await okRes.json();
      assert.equal(data.ok, true);
      assert.equal(data.modelUsed, "qwen/qwen3.8-27b");
    } finally {
      server.close();
      await mgr.shutdown();
      fs.rmSync(authRootDir, { recursive: true, force: true });
    }
  });
});



