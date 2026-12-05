import { describe, it } from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { EventEmitter } from "node:events";
import { createSafepayProvider } from "../src/payments/safepay.js";
import { computeJazzCashSecureHash, createMockJazzCashProvider } from "../src/payments/mock.js";
import { getPaymentProvider } from "../src/payments/index.js";
import { SellerAiResponder } from "../src/aiResponder.js";
import { SessionManager } from "../src/sessionManager.js";
import { createBridgeHttpServer } from "../src/server.js";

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
        ref: makeDocRef(path),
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
  });

  return {
    _store: store,
    collection(name) {
      return makeColRef(name);
    },
    async runTransaction(fn) {
      const tx = {
        get: (ref) => ref.get(),
        update: (ref, data) => ref.update(data),
      };
      return fn(tx);
    },
  };
}

function signSafepayReturn(tracker, secret) {
  return crypto.createHmac("sha256", secret).update(tracker).digest("hex");
}

function signSafepayWebhook(dataObj, webhookSecret) {
  return crypto
    .createHmac("sha512", webhookSecret)
    .update(Buffer.from(JSON.stringify(dataObj)))
    .digest("hex");
}

describe("1. Safepay sandbox adapter", () => {
  it("initializes /order/v1/init in PKR rupees, builds checkout URL, and verifies return/webhook signatures", async () => {
    const fakePub = "sec_test_public_key_placeholder";
    const fakeSecret = "test_safepay_secret_placeholder";
    const fakeWebhookSecret = "test_safepay_webhook_secret_placeholder";
    const capturedCalls = [];
    const loggedErrors = [];

    const provider = createSafepayProvider(
      {
        SAFEPAY_PUBLIC_KEY: fakePub,
        SAFEPAY_SECRET: fakeSecret,
        SAFEPAY_WEBHOOK_SECRET: fakeWebhookSecret,
      },
      {
        fetchImpl: async (url, init) => {
          capturedCalls.push({ url, body: JSON.parse(init.body) });
          return {
            ok: true,
            status: 200,
            async text() {
              return JSON.stringify({ data: { token: "track_abc123" }, status: { errors: [] } });
            },
          };
        },
        logger: {
          error: (...args) => loggedErrors.push(args.join(" ")),
        },
      }
    );

    const payment = await provider.createPayment(
      { id: "ord_101", amount: 3500, currency: "PKR" },
      { publicUrl: "https://tunnel-one.trycloudflare.com/" }
    );

    assert.equal(capturedCalls.length, 1);
    assert.equal(capturedCalls[0].url, "https://sandbox.api.getsafepay.com/order/v1/init");
    assert.deepEqual(capturedCalls[0].body, {
      client: fakePub,
      amount: 3500,
      currency: "PKR",
      environment: "sandbox",
    });
    assert.equal(payment.trackerToken, "track_abc123");
    const checkoutUrl = new URL(payment.redirectUrl);
    assert.equal(checkoutUrl.origin + checkoutUrl.pathname, "https://sandbox.api.getsafepay.com/checkout/pay");
    assert.equal(checkoutUrl.searchParams.get("env"), "sandbox");
    assert.equal(checkoutUrl.searchParams.get("beacon"), "track_abc123");
    assert.equal(checkoutUrl.searchParams.get("source"), "custom");
    assert.equal(checkoutUrl.searchParams.get("order_id"), "ord_101");
    assert.equal(checkoutUrl.searchParams.get("redirect_url"), "https://tunnel-one.trycloudflare.com/pay/return");
    assert.equal(checkoutUrl.searchParams.get("cancel_url"), "https://tunnel-one.trycloudflare.com/pay/cancel");

    const validSig = signSafepayReturn("track_abc123", fakeSecret);
    assert.equal(
      provider.verifyReturn({ query: { tracker: "track_abc123", sig: validSig, order_id: "ord_101" } }).paid,
      true
    );
    assert.equal(
      provider.verifyReturn({ body: { tracker: "track_abc123", sig: validSig, order_id: "ord_101" } }).paid,
      true
    );
    assert.equal(
      provider.verifyReturn({ query: { tracker: "track_abc123", sig: "0".repeat(64) } }).valid,
      false
    );

    const webhookPayload = {
      type: "payment.succeeded",
      data: {
        tracker: "track_abc123",
        state: "TRACKER_ENDED",
        metadata: { order_id: "ord_101" },
      },
    };
    const webhookSig = signSafepayWebhook(webhookPayload.data, fakeWebhookSecret);
    const verifiedWebhook = provider.verifyWebhook({
      headers: { "x-sfpy-signature": webhookSig },
      body: webhookPayload,
    });
    assert.equal(verifiedWebhook.valid, true);
    assert.equal(verifiedWebhook.paid, true);
    assert.equal(verifiedWebhook.reference, "track_abc123");
    assert.equal(verifiedWebhook.orderId, "ord_101");

    const tamperedWebhook = provider.verifyWebhook({
      headers: { "x-sfpy-signature": "a".repeat(128) },
      body: webhookPayload,
    });
    assert.equal(tamperedWebhook.valid, false);
    assert.equal(tamperedWebhook.paid, false);

    // Ensure init failures log response details without leaking the public key
    const failingProvider = createSafepayProvider(
      { SAFEPAY_PUBLIC_KEY: fakePub },
      {
        fetchImpl: async () => ({
          ok: false,
          status: 400,
          async text() {
            return JSON.stringify({ data: { client: fakePub }, status: { message: "bad request" } });
          },
        }),
        logger: {
          error: (...args) => loggedErrors.push(args.join(" ")),
        },
      }
    );
    await assert.rejects(
      () => failingProvider.createPayment({ id: "ord_bad", amount: 500 }, { publicUrl: "https://x.trycloudflare.com" }),
      /Could not initialize Safepay payment session/
    );
    assert.equal(loggedErrors.length, 1);
    assert.ok(loggedErrors[0].includes("bad request"));
    assert.ok(!loggedErrors[0].includes(fakePub));
  });
});

describe("2. Mock JazzCash adapter", () => {
  it("computes valid pp_SecureHash in paisa and verifies signed returns", async () => {
    const env = {
      PAYMENT_PROVIDER: "mock",
      JC_URL: "http://127.0.0.1:4100/checkout",
      JC_MERCHANT_ID: "MC_TEST_1",
      JC_PASSWORD: "pw_test_value",
      JC_SALT: "salt_test_value",
    };

    const provider = getPaymentProvider(env);
    assert.equal(provider.name, "mock");

    const payment = await provider.createPayment(
      {
        id: "ord_jc_1",
        userId: "seller_1",
        amount: 2450,
        currency: "PKR",
        orderRef: "SK-JC01",
        itemNote: "1x Kurta",
        payToken: "a".repeat(64),
      },
      { publicUrl: "https://tunnel-jc.trycloudflare.com" }
    );

    assert.equal(payment.formAction, "http://127.0.0.1:4100/checkout");
    assert.equal(payment.formFields.pp_Amount, "245000");
    assert.equal(payment.formFields.pp_ReturnURL, "https://tunnel-jc.trycloudflare.com/pay/return");
    assert.equal(
      payment.formFields.pp_SecureHash,
      computeJazzCashSecureHash(payment.formFields, env.JC_SALT)
    );

    const callbackFields = {
      pp_ResponseCode: "000",
      pp_TxnRefNo: payment.trackerToken,
      ppmpf_1: "ord_jc_1",
      pp_Amount: "245000",
    };
    callbackFields.pp_SecureHash = computeJazzCashSecureHash(callbackFields, env.JC_SALT);

    const verified = provider.verifyReturn({ body: callbackFields });
    assert.equal(verified.valid, true);
    assert.equal(verified.paid, true);
    assert.equal(verified.orderId, "ord_jc_1");
    assert.equal(verified.reference, payment.trackerToken);

    const tampered = provider.verifyReturn({
      body: { ...callbackFields, pp_Amount: "100" },
    });
    assert.equal(tampered.valid, false);
    assert.equal(tampered.paid, false);
  });
});

describe("3. End-to-end WhatsApp QR, dynamic PUBLIC_URL, /pay routes, and idempotent payment confirmation", () => {
  it("creates order payToken, reads PUBLIC_URL dynamically, sends QR PNG + link, verifies webhook/return, and prevents duplicate notifications", async () => {
    const db = createFakeFirestore({
      "users/seller_1/shop_profile/config": {
        shopName: "Noor Craft",
        whatsappNumber: "03001112233",
        paymentMethod: "EASYPAISA",
        accountTitle: "Noor",
        accountNumber: "03001112233",
        allowedEmojis: "",
        botActive: true,
      },
      "users/seller_1/catalogue/p1": {
        name: "Cotton Kurta",
        pricePkr: 2500,
        available: true,
      },
    });

    const env = {
      PUBLIC_URL: "https://first-tunnel.trycloudflare.com",
      PAYMENT_PROVIDER: "safepay",
      SAFEPAY_PUBLIC_KEY: "sec_test_pub_e2e",
      SAFEPAY_SECRET: "test_secret_e2e",
      SAFEPAY_WEBHOOK_SECRET: "test_webhook_secret_e2e",
    };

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

    const entry = mgr._getOrCreateEntry("seller_1");
    entry.state = "connected";
    const sentPayloads = [];
    entry.socket = {
      user: { id: "923001112233:1@s.whatsapp.net" },
      async sendMessage(jid, payload) {
        sentPayloads.push({ jid, payload });
        return { key: { id: `out_${sentPayloads.length}`, remoteJid: jid } };
      },
      readMessages: async () => {},
      sendPresenceUpdate: async () => {},
    };
    entry.responder = new SellerAiResponder({
      db,
      uid: "seller_1",
      env,
      openRouterRunner: async () => ({
        ok: true,
        modelUsed: "mock:free",
        rawText: "{}",
        parsedJson: {
          replyText: "Your kurta order is ready.",
          orderConfirmed: true,
          orderedItems: [{ productName: "Cotton Kurta", quantity: 2 }],
          orderedItemsSummary: "2x Cotton Kurta",
          customerNameDetected: "Bilal",
        },
      }),
    });

    await mgr._handleIncomingMessage(
      entry,
      {
        key: { id: "in_1", fromMe: false, remoteJid: "923214445566@s.whatsapp.net" },
        pushName: "Bilal",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "Confirm 2 Cotton Kurta" },
      },
      "notify"
    );

    // 1. Single message containing 1 QR PNG + full order summary + 1 payment link
    assert.equal(sentPayloads.length, 1);
    assert.equal(sentPayloads[0].jid, "923214445566@s.whatsapp.net");
    assert.ok(Buffer.isBuffer(sentPayloads[0].payload.image));
    assert.deepEqual([...sentPayloads[0].payload.image.subarray(0, 4)], [0x89, 0x50, 0x4e, 0x47]);
    const caption = sentPayloads[0].payload.caption;
    assert.ok(caption.includes("2x Cotton Kurta"));
    assert.ok(caption.includes("5,000"));
    assert.ok(caption.includes("Order Ref:"));
    const payLinksInCaption = caption.match(/https:\/\/first-tunnel\.trycloudflare\.com\/pay\/[a-f0-9]{64}/g) || [];
    assert.equal(payLinksInCaption.length, 1);

    const payUrl = new URL(payLinksInCaption[0]);
    const payToken = payUrl.pathname.split("/").pop();
    const linkSnap = await db.collection("payment_links").doc(payToken).get();
    assert.equal(linkSnap.exists, true);
    const orderId = linkSnap.data().orderId;

    // 2. PUBLIC_URL changes on tunnel restart without restarting responder
    env.PUBLIC_URL = "https://restarted-tunnel.trycloudflare.com";
    const secondOut = await entry.responder.handleCustomerText({
      remoteJid: "923217778899@s.whatsapp.net",
      customerName: "Hina",
      text: "Confirm 1 Cotton Kurta",
    });
    assert.ok(secondOut.orderCreated.paymentLink.startsWith("https://restarted-tunnel.trycloudflare.com/pay/"));

    // 3. Spin up bridge HTTP server with mocked Safepay init fetch
    const warnings = [];
    const safepayProvider = createSafepayProvider(env, {
      fetchImpl: async (url, init) => {
        const body = JSON.parse(init.body);
        assert.equal(url, "https://sandbox.api.getsafepay.com/order/v1/init");
        // Strictly uses Firestore amount (5000), ignoring tampered query ?amount=1
        assert.equal(body.amount, 5000);
        return {
          ok: true,
          status: 200,
          async text() {
            return JSON.stringify({ data: { token: "track_live_order1" } });
          },
        };
      },
      logger: {
        warn: (m) => warnings.push(m),
        error: () => {},
      },
    });

    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async () => ({ uid: "seller_1" }),
      db,
      env,
      paymentProvider: safepayProvider,
      payRateLimitMaxPerMin: 8,
      logger: {
        warn: (m) => warnings.push(m),
        info: () => {},
        error: () => {},
      },
    });
    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;

    try {
      // GET /pay/:token renders interactive Checkout Portal (ignoring tampered ?amount=1)
      const portalRes = await fetch(`${baseUrl}/pay/${payToken}?amount=1`, { redirect: "manual" });
      assert.equal(portalRes.status, 200);
      const portalHtml = await portalRes.text();
      assert.ok(portalHtml.includes("Noor Craft"));
      assert.ok(portalHtml.includes("5,000"));

      // POST /pay/:token/safepay redirects to Safepay checkout with dynamic PUBLIC_URL
      const redirectRes = await fetch(`${baseUrl}/pay/${payToken}/safepay?amount=1`, {
        method: "POST",
        redirect: "manual",
      });
      assert.equal(redirectRes.status, 302);
      const location = new URL(redirectRes.headers.get("location"));
      assert.equal(location.searchParams.get("beacon"), "track_live_order1");
      assert.equal(
        location.searchParams.get("redirect_url"),
        "https://restarted-tunnel.trycloudflare.com/pay/return"
      );

      // Tampered webhook is rejected with 401 and leaves order PENDING
      const badWebhookRes = await fetch(`${baseUrl}/pay/webhook`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-SFPY-SIGNATURE": "f".repeat(128),
        },
        body: JSON.stringify({
          type: "payment.succeeded",
          data: { tracker: "track_live_order1", state: "TRACKER_ENDED", metadata: { order_id: orderId } },
        }),
      });
      assert.equal(badWebhookRes.status, 401);
      const beforePaidSnap = await db.collection("users").doc("seller_1").collection("orders").doc(orderId).get();
      assert.equal(beforePaidSnap.data().status, "PENDING");

      // Bad browser return signature returns 400
      const badReturnRes = await fetch(`${baseUrl}/pay/return?tracker=track_live_order1&sig=bad`);
      assert.equal(badReturnRes.status, 400);

      // Valid webhook marks PAID once and sends buyer confirmation + seller notification
      const webhookPayload = {
        type: "payment.succeeded",
        data: { tracker: "track_live_order1", state: "TRACKER_ENDED", metadata: { order_id: orderId } },
      };
      const validWebhookSig = signSafepayWebhook(webhookPayload.data, env.SAFEPAY_WEBHOOK_SECRET);
      const goodWebhookRes = await fetch(`${baseUrl}/pay/webhook`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-SFPY-SIGNATURE": validWebhookSig,
        },
        body: JSON.stringify(webhookPayload),
      });
      assert.equal(goodWebhookRes.status, 200);
      const goodWebhookJson = await goodWebhookRes.json();
      assert.equal(goodWebhookJson.paid, true);
      assert.equal(goodWebhookJson.alreadyPaid, false);

      const paidSnap = await db.collection("users").doc("seller_1").collection("orders").doc(orderId).get();
      assert.equal(paidSnap.data().status, "PAID");
      assert.equal(paidSnap.data().paymentStatus, "paid");
      assert.equal(paidSnap.data().paymentRef, "track_live_order1");
      assert.ok(paidSnap.data().paidAt);

      // Expect 1 initial QR+summary message + 1 buyer confirmation + 1 seller notification = 3 messages
      assert.equal(sentPayloads.length, 3);
      assert.equal(sentPayloads[1].jid, "923214445566@s.whatsapp.net");
      assert.ok(sentPayloads[1].payload.text.includes("PAID"));
      assert.equal(sentPayloads[2].jid, "923001112233@s.whatsapp.net");
      assert.ok(sentPayloads[2].payload.text.includes("Payment Confirmed"));

      // Duplicate webhook is idempotent and sends NO extra WhatsApp messages
      const dupWebhookRes = await fetch(`${baseUrl}/pay/webhook`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-SFPY-SIGNATURE": validWebhookSig,
        },
        body: JSON.stringify(webhookPayload),
      });
      assert.equal(dupWebhookRes.status, 200);
      const dupJson = await dupWebhookRes.json();
      assert.equal(dupJson.alreadyPaid, true);
      assert.equal(sentPayloads.length, 3);

      // Re-opening pay link on already paid order returns 409
      const paidLinkRes = await fetch(`${baseUrl}/pay/${payToken}`, { redirect: "manual" });
      assert.equal(paidLinkRes.status, 409);

      // Rate limit check after 5 requests on same IP -> 6th returns 429
      const expiredToken = "b".repeat(64);
      const secondLinkSnap = await db.collection("users").doc("seller_1").collection("orders").doc(secondOut.orderCreated.id).get();
      const secondPayToken = secondLinkSnap.data().payToken;
      await db
        .collection("users")
        .doc("seller_1")
        .collection("orders")
        .doc(secondOut.orderCreated.id)
        .update({ paymentExpiresAt: new Date(Date.now() - 60_000) });

      const expiredRes = await fetch(`${baseUrl}/pay/${secondPayToken}`, { redirect: "manual" });
      assert.equal(expiredRes.status, 410);

      // 6th request in same minute triggers per-IP rate limit (429)
      const rateLimitedRes = await fetch(`${baseUrl}/pay/${expiredToken}`, { redirect: "manual" });
      assert.equal(rateLimitedRes.status, 429);
    } finally {
      await mgr.shutdown();
      await new Promise((resolve) => server.close(resolve));
    }
  });

  it("handles empty SAFEPAY_WEBHOOK_SECRET return fallback with warning and records cancel", async () => {
    const orderToken = "c".repeat(64);
    const db = createFakeFirestore({
      "users/seller_1/shop_profile/config": {
        shopName: "Zainab Closet",
        whatsappNumber: "03005556677",
        botActive: true,
      },
      [`payment_links/${orderToken}`]: {
        uid: "seller_1",
        orderId: "ord_fb_1",
      },
      "users/seller_1/orders/ord_fb_1": {
        userId: "seller_1",
        customerName: "Ayesha",
        customerPhone: "03219998877",
        itemNote: "1x Dupatta",
        orderRef: "SK-FB01",
        amount: 1200,
        totalAmount: 1200,
        currency: "PKR",
        status: "PENDING",
        paymentStatus: "pending",
        payToken: orderToken,
        paymentTracker: "track_fb_1",
        paymentExpiresAt: new Date(Date.now() + 3600_000),
      },
      "payment_trackers/track_fb_1": {
        uid: "seller_1",
        orderId: "ord_fb_1",
      },
    });

    const env = {
      PUBLIC_URL: "https://fb-tunnel.trycloudflare.com",
      PAYMENT_PROVIDER: "safepay",
      SAFEPAY_PUBLIC_KEY: "sec_test_pub_fb",
      SAFEPAY_SECRET: "test_secret_fb",
      SAFEPAY_WEBHOOK_SECRET: "",
    };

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

    const warnings = [];
    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async () => ({ uid: "seller_1" }),
      db,
      env,
      payRateLimitMaxPerMin: 20,
      logger: {
        warn: (m) => warnings.push(m),
        info: () => {},
        error: () => {},
      },
    });

    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;

    try {
      // Cancel route records cancelled without marking PAID
      const cancelRes = await fetch(`${baseUrl}/pay/cancel?tracker=track_fb_1`);
      assert.equal(cancelRes.status, 200);
      const afterCancel = await db.collection("users").doc("seller_1").collection("orders").doc("ord_fb_1").get();
      assert.equal(afterCancel.data().status, "PENDING");
      assert.equal(afterCancel.data().paymentStatus, "cancelled");

      // Verified POST /pay/return with empty webhook secret falls back to marking paid and logs warning
      const sig = signSafepayReturn("track_fb_1", env.SAFEPAY_SECRET);
      const returnRes = await fetch(`${baseUrl}/pay/return`, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({ tracker: "track_fb_1", sig, order_id: "ord_fb_1" }).toString(),
      });
      assert.equal(returnRes.status, 200);
      assert.ok(warnings.some((w) => w.includes("SAFEPAY_WEBHOOK_SECRET is empty")));

      const afterReturn = await db.collection("users").doc("seller_1").collection("orders").doc("ord_fb_1").get();
      assert.equal(afterReturn.data().status, "PAID");
      assert.equal(afterReturn.data().notifyBuyer, true);

      // Cancel route includes a clean retry link when order is unpaid and payToken exists
      assert.ok((await cancelRes.text()).includes(`/pay/${orderToken}`));
    } finally {
      await mgr.shutdown();
      await new Promise((resolve) => server.close(resolve));
    }
  });

  it("confirms Safepay /pay/return via Reporter API when webhook secret is configured but webhook delivery lags", async () => {
    const orderToken = "d".repeat(64);
    const db = createFakeFirestore({
      "users/seller_1/shop_profile/config": {
        shopName: "Hina Studio",
        whatsappNumber: "03004445566",
        botActive: true,
      },
      [`payment_links/${orderToken}`]: {
        uid: "seller_1",
        orderId: "ord_rep_1",
      },
      "users/seller_1/orders/ord_rep_1": {
        userId: "seller_1",
        customerName: "Sadia",
        customerPhone: "03215554433",
        itemNote: "1x Shawl",
        orderRef: "SK-REP01",
        amount: 3200,
        totalAmount: 3200,
        currency: "PKR",
        status: "PENDING",
        paymentStatus: "pending",
        payToken: orderToken,
        paymentTracker: "track_rep_1",
        paymentExpiresAt: new Date(Date.now() + 3600_000),
      },
      "payment_trackers/track_rep_1": {
        uid: "seller_1",
        orderId: "ord_rep_1",
      },
    });

    const env = {
      PUBLIC_URL: "https://rep-tunnel.trycloudflare.com",
      PAYMENT_PROVIDER: "safepay",
      SAFEPAY_PUBLIC_KEY: "sec_test_pub_rep",
      SAFEPAY_SECRET: "test_secret_rep",
      SAFEPAY_WEBHOOK_SECRET: "test_webhook_secret_rep",
    };

    const provider = createSafepayProvider(env, {
      fetchImpl: async (url, init) => {
        assert.equal(url, "https://sandbox.api.getsafepay.com/reporter/api/v1/payments/track_rep_1");
        assert.equal(init.headers["X-SFPY-MERCHANT-SECRET"], env.SAFEPAY_SECRET);
        return {
          ok: true,
          status: 200,
          async json() {
            return { data: { state: "TRACKER_ENDED" } };
          },
        };
      },
    });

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

    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async () => ({ uid: "seller_1" }),
      db,
      env,
      paymentProvider: provider,
      payRateLimitMaxPerMin: 20,
      logger: { warn: () => {}, info: () => {}, error: () => {} },
    });

    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;

    try {
      const sig = signSafepayReturn("track_rep_1", env.SAFEPAY_SECRET);
      const returnRes = await fetch(
        `${baseUrl}/pay/return?beacon=track_rep_1&sig=${sig}&order_id=ord_rep_1`
      );
      assert.equal(returnRes.status, 200);
      const html = await returnRes.text();
      assert.ok(html.includes("Payment Confirmed"));

      const paidSnap = await db.collection("users").doc("seller_1").collection("orders").doc("ord_rep_1").get();
      assert.equal(paidSnap.data().status, "PAID");
      assert.equal(paidSnap.data().paymentRef, "track_rep_1");
    } finally {
      await mgr.shutdown();
      await new Promise((resolve) => server.close(resolve));
    }
  });

  it("shows manual account fallback on /pay/:token if Safepay fails and settles already-paid tracker on revisit", async () => {
    const orderToken = "e".repeat(64);
    const db = createFakeFirestore({
      "users/seller_1/shop_profile/config": {
        shopName: "Kiran Crafts",
        whatsappNumber: "03007778899",
        paymentMethod: "JAZZCASH",
        accountTitle: "Kiran Bibi",
        accountNumber: "03007778899",
        botActive: true,
      },
      [`payment_links/${orderToken}`]: {
        uid: "seller_1",
        orderId: "ord_rev_1",
      },
      "users/seller_1/orders/ord_rev_1": {
        userId: "seller_1",
        customerName: "Zara",
        customerPhone: "03218889900",
        itemNote: "1x Silk Suit",
        orderRef: "SK-REV01",
        amount: 4500,
        totalAmount: 4500,
        currency: "PKR",
        status: "PENDING",
        paymentStatus: "pending",
        payToken: orderToken,
        paymentTracker: "track_rev_1",
        paymentExpiresAt: new Date(Date.now() + 3600_000),
      },
      "payment_trackers/track_rev_1": {
        uid: "seller_1",
        orderId: "ord_rev_1",
      },
    });

    const env = {
      PUBLIC_URL: "https://rev-tunnel.trycloudflare.com",
      PAYMENT_PROVIDER: "safepay",
      SAFEPAY_PUBLIC_KEY: "sec_test_pub_rev",
      SAFEPAY_SECRET: "test_secret_rev",
      SAFEPAY_WEBHOOK_SECRET: "test_webhook_secret_rev",
    };

    let reporterState = "TRACKER_STARTED";
    const provider = createSafepayProvider(env, {
      fetchImpl: async (url) => {
        if (url.includes("/reporter/api/v1/payments/")) {
          return {
            ok: true,
            status: 200,
            async json() {
              return { data: { state: reporterState } };
            },
          };
        }
        // Simulate Safepay /order/v1/init failure
        return {
          ok: false,
          status: 502,
          async text() {
            return JSON.stringify({ status: { message: "gateway busy" } });
          },
        };
      },
      logger: { warn: () => {}, error: () => {} },
    });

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

    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async () => ({ uid: "seller_1" }),
      db,
      env,
      paymentProvider: provider,
      payRateLimitMaxPerMin: 20,
      logger: { warn: () => {}, info: () => {}, error: () => {} },
    });

    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;

    try {
      // 1. Portal returns HTTP 200 with direct account details + Safepay CTA; POST /safepay falls back 503 if init fails
      const portalRes = await fetch(`${baseUrl}/pay/${orderToken}`, { redirect: "manual" });
      assert.equal(portalRes.status, 200);
      const failRes = await fetch(`${baseUrl}/pay/${orderToken}/safepay`, { method: "POST", redirect: "manual" });
      assert.equal(failRes.status, 503);
      const failHtml = await failRes.text();
      assert.ok(failHtml.includes("03007778899"));
      assert.ok(failHtml.includes("SK-REV01"));
      assert.ok(failHtml.includes("Verify Payment On-Site"));

      // 2. When tracker already settled in Safepay before webhook arrived, revisiting confirms PAID cleanly
      reporterState = "TRACKER_ENDED";
      const revisitRes = await fetch(`${baseUrl}/pay/${orderToken}`, { redirect: "manual" });
      assert.equal(revisitRes.status, 200);
      const revisitHtml = await revisitRes.text();
      assert.ok(revisitHtml.includes("Payment Confirmed"));

      const paidSnap = await db.collection("users").doc("seller_1").collection("orders").doc("ord_rev_1").get();
      assert.equal(paidSnap.data().status, "PAID");
    } finally {
      await mgr.shutdown();
      await new Promise((resolve) => server.close(resolve));
    }
  });

  it("renders HTTP 200 manual payment checkout page when no online gateway keys are configured", async () => {
    const orderToken = "f".repeat(64);
    const db = createFakeFirestore({
      "users/seller_manual/shop_profile/config": {
        shopName: "Naya Studio",
        whatsappNumber: "03286449515",
        paymentMethod: "NAYAPAY",
        accountTitle: "Sannan Ahmad",
        accountNumber: "03286449515",
        botActive: true,
      },
      [`payment_links/${orderToken}`]: {
        uid: "seller_manual",
        orderId: "ord_manual_1",
      },
      "users/seller_manual/orders/ord_manual_1": {
        userId: "seller_manual",
        customerName: "Ali",
        customerPhone: "03001112233",
        itemNote: "1x Hehe",
        orderRef: "SK-2JYPQD",
        amount: 250,
        totalAmount: 250,
        currency: "PKR",
        status: "PENDING",
        paymentStatus: "pending",
        payToken: orderToken,
        paymentExpiresAt: new Date(Date.now() + 3600_000),
      },
    });
    const env = { PUBLIC_URL: "https://manual-check.trycloudflare.com" };
    const mgr = new SessionManager({
      db,
      env,
      config: { dailyCap: 200, repliesPerMinCap: 15, customerHourlyCap: 20, delayMinMs: 0, delayMaxMs: 0 },
    });
    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async () => ({ uid: "seller_manual" }),
      db,
      env,
      payRateLimitMaxPerMin: 20,
      logger: { warn: () => {}, info: () => {}, error: () => {} },
    });

    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;
    try {
      const res = await fetch(`${baseUrl}/pay/${orderToken}`, { redirect: "manual" });
      assert.equal(res.status, 200);
      const html = await res.text();
      assert.ok(html.includes("Pay Order SK-2JYPQD"));
      assert.ok(html.includes("1x Hehe"));
      assert.ok(html.includes("250 PKR"));
      assert.ok(html.includes("NAYAPAY"));
      assert.ok(html.includes("03286449515"));
      assert.ok(html.includes("Sannan Ahmad"));

      // Even if shop accountNumber is not configured yet, order checkout details still return HTTP 200
      await db.collection("users").doc("seller_manual").collection("shop_profile").doc("config").set({
        shopName: "Naya Studio",
        accountNumber: "",
      });
      const noAccRes = await fetch(`${baseUrl}/pay/${orderToken}`, { redirect: "manual" });
      assert.equal(noAccRes.status, 200);
      const noAccHtml = await noAccRes.text();
      assert.ok(noAccHtml.includes("SK-2JYPQD"));
      assert.ok(noAccHtml.includes("message the shop on WhatsApp"));
    } finally {
      await mgr.shutdown();
      await new Promise((resolve) => server.close(resolve));
    }
  });
});

describe("4. Safepay Demo Sandbox checkout, on-site proof verification, and per-seller config", () => {
  it("supports Safepay Demo Sandbox checkout flow end-to-end and blocks tampered/prod demo requests", async () => {
    const orderToken = "a1".repeat(32);
    const db = createFakeFirestore({
      "users/seller_demo/shop_profile/config": {
        shopName: "Demo Boutique",
        whatsappNumber: "03001112233",
        paymentMethod: "EASYPAISA",
        accountTitle: "Demo Owner",
        accountNumber: "03001112233",
        botActive: true,
      },
      [`payment_links/${orderToken}`]: { uid: "seller_demo", orderId: "ord_demo_1" },
      "users/seller_demo/orders/ord_demo_1": {
        userId: "seller_demo",
        customerName: "Zara",
        customerPhone: "03214445566",
        itemNote: "1x Silk Dupatta",
        orderRef: "SK-DEMO1",
        amount: 1500,
        totalAmount: 1500,
        paidAmount: 0,
        currency: "PKR",
        status: "PENDING",
        paymentStatus: "pending",
        payToken: orderToken,
        paymentExpiresAt: new Date(Date.now() + 3600_000),
      },
    });
    const env = {
      PUBLIC_URL: "https://demo-tunnel.trycloudflare.com",
      PAYMENT_PROVIDER: "safepay",
      SAFEPAY_PUBLIC_KEY: "sec_test_demo_coexist",
      SAFEPAY_SECRET: "test_secret_coexist",
      SAFEPAY_ENV: "sandbox",
      SAFEPAY_DEMO_ENABLED: "true",
      SESSION_ENCRYPTION_KEY: "0".repeat(64),
    };
    const mgr = new SessionManager({
      db,
      env,
      config: { dailyCap: 100, repliesPerMinCap: 25, customerHourlyCap: 50, delayMinMs: 0, delayMaxMs: 0 },
    });
    const sentPayloads = [];
    const entry = mgr._getOrCreateEntry("seller_demo");
    entry.state = "connected";
    entry.socket = {
      user: { id: "923001112233:1@s.whatsapp.net" },
      async sendMessage(jid, payload) {
        sentPayloads.push({ jid, payload });
        return { key: { id: `m_${sentPayloads.length}`, remoteJid: jid } };
      },
      readMessages: async () => {},
      sendPresenceUpdate: async () => {},
    };

    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async () => ({ uid: "seller_demo" }),
      db,
      env,
      payRateLimitMaxPerMin: 40,
      logger: { warn: () => {}, info: () => {}, error: () => {} },
    });
    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;

    try {
      const portalBothRes = await fetch(`${baseUrl}/pay/${orderToken}`, { redirect: "manual" });
      assert.equal(portalBothRes.status, 200);
      const portalBothHtml = await portalBothRes.text();
      assert.ok(portalBothHtml.includes('href="/pay/favicon.png"'));
      assert.ok(!portalBothHtml.includes("Safepay Payment Gateway"));
      assert.ok(portalBothHtml.includes("Launch Safepay Demo Card / Wallet UI"));
      assert.ok(portalBothHtml.includes("Direct Transfer &amp; Official TID Verification"));
      assert.ok(!portalBothHtml.includes('id="safepayDemoForm"'));
      assert.ok(!portalBothHtml.includes('<div class="urdu-ribbon"'));
      assert.ok(!portalBothHtml.includes("Safepay Sandbox Active"));
      assert.ok(!/sandbox/i.test(portalBothHtml));

      const favRes = await fetch(`${baseUrl}/pay/favicon.png`);
      assert.equal(favRes.status, 200);
      assert.equal(favRes.headers.get("content-type"), "image/png");
      const favBuf = Buffer.from(await favRes.arrayBuffer());
      assert.equal(favBuf[0], 0x89);
      assert.equal(favBuf[1], 0x50);
      const icoRes = await fetch(`${baseUrl}/favicon.ico`);
      assert.equal(icoRes.status, 200);
      assert.equal(icoRes.headers.get("content-type"), "image/png");

      const startRes = await fetch(`${baseUrl}/pay/${orderToken}/safepay`, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({ mode: "demo" }).toString(),
        redirect: "manual",
      });
      assert.equal(startRes.status, 302);
      const demoUrl = new URL(startRes.headers.get("location"));
      assert.ok(demoUrl.pathname.startsWith(`/pay/demo-checkout/${orderToken}`));
      const tracker = demoUrl.searchParams.get("tracker");
      const sig = demoUrl.searchParams.get("sig");
      assert.ok(tracker && sig);

      // Tampered signature must fail
      const badDemoRes = await fetch(`${baseUrl}/pay/demo-checkout/${orderToken}?tracker=${tracker}&sig=${"0".repeat(64)}`);
      assert.equal(badDemoRes.status, 400);

      // Valid demo page loads with editable card presets & wallet selector
      const demoPageRes = await fetch(`${baseUrl}/pay/demo-checkout/${orderToken}?tracker=${tracker}&sig=${sig}`);
      assert.equal(demoPageRes.status, 200);
      const demoPageHtml = await demoPageRes.text();
      assert.ok(demoPageHtml.includes("Safepay Demo Checkout"));
      assert.ok(!demoPageHtml.includes('<div class="urdu-ribbon"'));
      assert.ok(!/sandbox/i.test(demoPageHtml));
      assert.ok(demoPageHtml.includes("4111 1111 1111 1111"));
      assert.ok(demoPageHtml.includes("Declined Card (4000...)"));

      // Declined test card simulates failure without marking PAID
      const declinedCardRes = await fetch(`${baseUrl}/pay/demo-checkout/${orderToken}/complete`, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({
          tracker,
          sig,
          action: "approve",
          method: "card",
          cardNumber: "4000 0000 0000 0002",
          otp: "123456",
        }).toString(),
      });
      assert.equal(declinedCardRes.status, 200);
      assert.ok((await declinedCardRes.text()).includes("Demo Payment Declined"));

      // Invalid wallet phone is rejected with 400
      const badWalletRes = await fetch(`${baseUrl}/pay/demo-checkout/${orderToken}/complete`, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({
          tracker,
          sig,
          action: "approve",
          method: "wallet",
          walletPhone: "12345",
          otp: "123456",
        }).toString(),
      });
      assert.equal(badWalletRes.status, 400);
      assert.ok((await badWalletRes.text()).includes("Invalid Wallet Number"));

      // Wrong OTP is rejected
      const badOtpRes = await fetch(`${baseUrl}/pay/demo-checkout/${orderToken}/complete`, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({ tracker, sig, action: "approve", otp: "000000" }).toString(),
      });
      assert.equal(badOtpRes.status, 400);

      // Valid OTP completes Demo Sandbox payment, marks PAID, and sends buyer+seller confirmations
      const completeRes = await fetch(`${baseUrl}/pay/demo-checkout/${orderToken}/complete`, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({
          tracker,
          sig,
          action: "approve",
          otp: "123456",
          method: "wallet",
          walletPhone: "03001234567",
        }).toString(),
      });
      assert.equal(completeRes.status, 200);
      const completeHtml = await completeRes.text();
      assert.ok(completeHtml.includes("Payment Confirmed (Demo)"));
      assert.ok(!completeHtml.includes('<div class="urdu-ribbon"'));
      assert.ok(!/sandbox/i.test(completeHtml));

      const orderSnap = await db.collection("users").doc("seller_demo").collection("orders").doc("ord_demo_1").get();
      assert.equal(orderSnap.data().status, "PAID");
      assert.equal(orderSnap.data().paymentMode, "DEMO_SANDBOX");
      assert.equal(orderSnap.data().paymentRef, tracker);
      assert.equal(sentPayloads.length, 2);

      // Status polling endpoint reflects PAID
      const statusRes = await fetch(`${baseUrl}/pay/${orderToken}/status`);
      assert.equal(statusRes.status, 200);
      const statusJson = await statusRes.json();
      assert.equal(statusJson.paid, true);
      assert.equal(statusJson.paymentMode, "DEMO_SANDBOX");

      // Disabling demo in production rejects /pay/demo-checkout/... with 403
      env.SAFEPAY_ENV = "production";
      const prodBlockRes = await fetch(`${baseUrl}/pay/demo-checkout/${orderToken}?tracker=${tracker}&sig=${sig}`);
      assert.equal(prodBlockRes.status, 403);
    } finally {
      await mgr.shutdown();
      await new Promise((resolve) => server.close(resolve));
    }
  });

  it("verifies receipt screenshot on-site, blocks duplicate TID reuse, wrong recipient, and saves per-seller Safepay keys", async () => {
    const token1 = "b1".repeat(32);
    const token2 = "b2".repeat(32);
    const db = createFakeFirestore({
      "users/seller_onsite/shop_profile/config": {
        shopName: "Sakhi Craft",
        whatsappNumber: "03286449515",
        paymentMethod: "NAYAPAY",
        accountTitle: "Sannan Ahmad",
        accountNumber: "03286449515",
        botActive: true,
      },
      [`payment_links/${token1}`]: { uid: "seller_onsite", orderId: "ord_1" },
      [`payment_links/${token2}`]: { uid: "seller_onsite", orderId: "ord_2" },
      "users/seller_onsite/orders/ord_1": {
        userId: "seller_onsite",
        customerName: "Ali",
        customerPhone: "03001112233",
        itemNote: "1x Kurta",
        orderRef: "SK-ON1",
        amount: 2500,
        totalAmount: 2500,
        paidAmount: 0,
        status: "PENDING",
        payToken: token1,
        paymentExpiresAt: new Date(Date.now() + 3600_000),
      },
      "users/seller_onsite/orders/ord_2": {
        userId: "seller_onsite",
        customerName: "Bilal",
        customerPhone: "03009998877",
        itemNote: "1x Kurta",
        orderRef: "SK-ON2",
        amount: 2500,
        totalAmount: 2500,
        paidAmount: 0,
        status: "PENDING",
        payToken: token2,
        paymentExpiresAt: new Date(Date.now() + 3600_000),
      },
    });

    let mockScenario = "valid";
    const tmpDataDir = fs.mkdtempSync(path.join(os.tmpdir(), "sakhisafe-data-"));
    const mgr = new SessionManager({
      db,
      env: { PUBLIC_URL: "https://onsite.trycloudflare.com" },
      config: { dailyCap: 100, repliesPerMinCap: 25, customerHourlyCap: 50, delayMinMs: 0, delayMaxMs: 0 },
    });

    const server = createBridgeHttpServer({
      sessionManager: mgr,
      verifyIdTokenFn: async () => ({ uid: "seller_onsite" }),
      db,
      env: { PUBLIC_URL: "https://onsite.trycloudflare.com" },
      dataRootDir: tmpDataDir,
      payRateLimitMaxPerMin: 50,
      aiRunner: async () => {
        if (mockScenario === "partial") {
          return {
            ok: true,
            modelUsed: "gemini-2.5-flash",
            parsedJson: {
              isPaymentReceipt: true,
              verdict: "INCOMPLETE",
              detectedAmount: 1000,
              provider: "NayaPay",
              recipientAccount: "03286449515",
              transactionId: "TID777888999",
              recipientMatchesSeller: true,
              summaryEn: "Detected Rs. 1,000 PKR only.",
              summaryUrdu: "Sirf Rs. 1,000 mile hain.",
              redFlags: [],
            },
          };
        }
        if (mockScenario === "wrong_account") {
          return {
            ok: true,
            modelUsed: "gemini-2.5-flash",
            parsedJson: {
              isPaymentReceipt: true,
              verdict: "SAFE",
              detectedAmount: 2500,
              provider: "EasyPaisa",
              recipientAccount: "03001239999",
              transactionId: "TID555444333",
              recipientMatchesSeller: true,
              summaryEn: "Looks good.",
              summaryUrdu: "Theek hai.",
              redFlags: [],
            },
          };
        }
        return {
          ok: true,
          modelUsed: "gemini-2.5-flash",
          parsedJson: {
            isPaymentReceipt: true,
            verdict: "SAFE",
            detectedAmount: 2500,
            provider: "NayaPay",
            recipientAccount: "03286449515",
            transactionId: "NP-99887766",
            recipientMatchesSeller: true,
            summaryEn: "Verified Rs. 2,500 via NayaPay.",
            summaryUrdu: "Rs. 2,500 verify ho gaye.",
            redFlags: [],
          },
        };
      },
      logger: { warn: () => {}, info: () => {}, error: () => {} },
    });

    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;
    try {
      // 1. Partial payment on ord_2 does NOT mark paid
      mockScenario = "partial";
      const partialRes = await fetch(`${baseUrl}/pay/${token2}/verify-proof`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ imageBase64: "AQIDBA==" }),
      });
      assert.equal(partialRes.status, 200);
      const partialJson = await partialRes.json();
      assert.equal(partialJson.paid, false);
      assert.equal(partialJson.verdict, "INCOMPLETE");
      assert.equal(partialJson.shortfallAmount, 1500);

      // 2. Wrong recipient account is rejected in code even if AI initially marked SAFE
      mockScenario = "wrong_account";
      const wrongRes = await fetch(`${baseUrl}/pay/${token2}/verify-proof`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ imageBase64: "AQIDBA==" }),
      });
      assert.equal(wrongRes.status, 422);
      const wrongJson = await wrongRes.json();
      assert.equal(wrongJson.verdict, "SCAM_ALERT");
      assert.equal(wrongJson.paid, false);

      // 3. Valid screenshot marks ord_1 PAID and records NP-99887766
      mockScenario = "valid";
      const okRes = await fetch(`${baseUrl}/pay/${token1}/verify-proof`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ imageBase64: "AQIDBA==", mimeType: "image/png" }),
      });
      assert.equal(okRes.status, 200);
      const okJson = await okRes.json();
      assert.equal(okJson.paid, true);
      assert.equal(okJson.verdict, "SAFE");
      const ord1 = await db.collection("users").doc("seller_onsite").collection("orders").doc("ord_1").get();
      assert.equal(ord1.data().status, "PAID");
      assert.equal(ord1.data().paymentRef, "NP99887766");

      // 4. Reusing same TID on ord_2 is blocked as SCAM_ALERT duplicate TID
      const dupRes = await fetch(`${baseUrl}/pay/${token2}/verify-proof`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ imageBase64: "AQIDBA==", mimeType: "image/png" }),
      });
      assert.equal(dupRes.status, 422);
      const dupJson = await dupRes.json();
      assert.equal(dupJson.verdict, "SCAM_ALERT");
      assert.ok(dupJson.summaryEn.includes("already used"));

      // 5. Authenticated GET/POST /payment-config stores per-seller Safepay keys and masks secrets
      const saveCfgRes = await fetch(`${baseUrl}/payment-config`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: "Bearer fake-token",
        },
        body: JSON.stringify({
          safepayPublicKey: "sec_sandbox_1234567890",
          safepaySecret: "sfpy_secret_abcdef",
          safepayEnv: "sandbox",
          demoEnabled: true,
        }),
      });
      assert.equal(saveCfgRes.status, 200);
      const cfgJson = await saveCfgRes.json();
      assert.equal(cfgJson.activeMode, "safepay_sandbox");
      assert.equal(cfgJson.hasSafepayPublicKey, true);
      assert.equal(cfgJson.hasSafepaySecret, true);
      assert.ok(!JSON.stringify(cfgJson).includes("sfpy_secret_abcdef"));
    } finally {
      fs.rmSync(tmpDataDir, { recursive: true, force: true });
      await mgr.shutdown();
      await new Promise((resolve) => server.close(resolve));
    }
  });
});

describe("5. WhatsApp chat picture receipt detection disabled & Safepay portal redirect", () => {
  it("ignores WhatsApp image OCR, redirects uncaptioned photos to checkout portal, and treats captioned photos as normal text", async () => {
    const db = createFakeFirestore({
      "users/seller_wa/shop_profile/config": {
        shopName: "Ayesha Threads",
        whatsappNumber: "03001112233",
        paymentMethod: "EASYPAISA",
        accountTitle: "Ayesha",
        accountNumber: "03001112233",
        botActive: true,
      },
      "users/seller_wa/catalogue/p1": {
        name: "Blue Lawn Suit",
        pricePkr: 3500,
        available: true,
      },
      "users/seller_wa/orders/ord_wa_1": {
        userId: "seller_wa",
        customerName: "Sana",
        customerPhone: "03215556677",
        customerJid: "554433221100@lid",
        orderRef: "SK-WA01",
        amount: 3500,
        totalAmount: 3500,
        paidAmount: 0,
        status: "PENDING",
        payToken: "c1".repeat(32),
        paymentLink: "https://wa-checkout.trycloudflare.com/pay/" + "c1".repeat(32),
        paymentExpiresAt: new Date(Date.now() + 3600_000),
      },
    });

    let mediaDownloadCalls = 0;
    let visionAiCalls = 0;
    const sentMessages = [];
    const mgr = new SessionManager({
      db,
      env: { PUBLIC_URL: "https://wa-checkout.trycloudflare.com" },
      config: { dailyCap: 100, repliesPerMinCap: 25, customerHourlyCap: 50, delayMinMs: 0, delayMaxMs: 0 },
      downloadMediaFn: async () => {
        mediaDownloadCalls += 1;
        return Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
      },
      aiRunner: async ({ isVision }) => {
        if (isVision) visionAiCalls += 1;
        return {
          ok: true,
          modelUsed: "google/gemma-4-26b-a4b-it:free",
          parsedJson: {
            replyText: "Yes, Blue Lawn Suit is available for Rs. 3,500 PKR!",
            orderConfirmed: false,
            orderedItems: [],
            orderedItemsSummary: "",
            customerNameDetected: "",
          },
        };
      },
    });

    const entry = mgr._getOrCreateEntry("seller_wa");
    entry.state = "connected";
    entry.socket = {
      user: { id: "923001112233:1@s.whatsapp.net" },
      async sendMessage(jid, payload) {
        sentMessages.push({ jid, payload });
        return { key: { id: `sent_${sentMessages.length}`, remoteJid: jid } };
      },
      readMessages: async () => {},
      sendPresenceUpdate: async () => {},
    };
    entry.responder = new SellerAiResponder({
      db,
      uid: "seller_wa",
      env: {},
      openRouterRunner: async ({ messages }) => {
        const userTurn = messages[messages.length - 1]?.content || "";
        assert.ok(userTurn.includes("Is suit ki price kya hai?"));
        return {
          ok: true,
          modelUsed: "mock-chat:free",
          parsedJson: {
            replyText: "Yes, Blue Lawn Suit is available for Rs. 3,500 PKR!",
            orderConfirmed: false,
            orderedItems: [],
            orderedItemsSummary: "",
            customerNameDetected: "",
          },
        };
      },
    });

    try {
      // 1. Uncaptioned image in WhatsApp chat -> NOT downloaded/scanned; directs buyer to checkout portal link
      await mgr._handleIncomingMessage(
        entry,
        {
          key: {
            id: "wa_img_1",
            fromMe: false,
            remoteJid: "554433221100@lid",
            senderPn: "923215556677@s.whatsapp.net",
          },
          pushName: "Sana",
          messageTimestamp: Math.floor(Date.now() / 1000),
          message: { imageMessage: { mimetype: "image/png", caption: "" } },
        },
        "notify"
      );

      assert.equal(mediaDownloadCalls, 0);
      assert.equal(visionAiCalls, 0);
      const orderSnap = await db.collection("users").doc("seller_wa").collection("orders").doc("ord_wa_1").get();
      assert.equal(orderSnap.data().status, "PENDING");
      assert.equal(sentMessages.length, 1);
      assert.ok(sentMessages[0].payload.text.includes("wa-checkout.trycloudflare.com/pay/"));

      // 2. Captioned photo -> caption text answered normally without downloading image
      await mgr._handleIncomingMessage(
        entry,
        {
          key: {
            id: "wa_img_2",
            fromMe: false,
            remoteJid: "554433221100@lid",
            senderPn: "923215556677@s.whatsapp.net",
          },
          pushName: "Sana",
          messageTimestamp: Math.floor(Date.now() / 1000),
          message: { imageMessage: { mimetype: "image/jpeg", caption: "Is suit ki price kya hai?" } },
        },
        "notify"
      );
      assert.equal(mediaDownloadCalls, 0);
      assert.equal(visionAiCalls, 0);
      assert.equal(sentMessages.length, 2);
      assert.ok(sentMessages[1].payload.text.includes("3,500"));
    } finally {
      await mgr.shutdown();
    }
  });
});
