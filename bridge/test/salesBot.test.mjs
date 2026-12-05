import { describe, it } from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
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
    async runTransaction(fn) {
      const tx = {
        get: (ref) => ref.get(),
        update: (ref, data) => ref.update(data),
      };
      return fn(tx);
    },
  };
}

function createNoobShopDb(profileOverrides = {}) {
  // Deliberately insert catalogue items out of price order to verify deterministic sorting
  return createFakeFirestore({
    "users/seller_noob/shop_profile/config": {
      shopName: "Noob Store",
      whatsappNumber: "03001112233",
      paymentMethod: "EASYPAISA",
      accountTitle: "Seller Owner",
      accountNumber: "03001112233",
      allowedEmojis: "🌸",
      botActive: true,
      ...profileOverrides,
    },
    "users/seller_noob/catalogue/item_large": {
      name: "Large Noob",
      pricePkr: 1000,
      available: true,
    },
    "users/seller_noob/catalogue/item_small": {
      name: "Small Noob",
      pricePkr: 100,
      available: true,
    },
    "users/seller_noob/catalogue/item_big": {
      name: "Big Noob",
      pricePkr: 500,
      available: true,
    },
  });
}

describe("Sales bot memory, order accuracy, tone, complaints, and end-to-end regression", () => {
  it("AT-1, AT-2, AT-8: summarizes 'Order 2 small noob' = Rs. 200 without catalogue dump, greets once, and books exact order on 'Confirm'", async () => {
    const db = createNoobShopDb();
    const responder = new SellerAiResponder({
      db,
      uid: "seller_noob",
      env: { PUBLIC_URL: "https://shop-test.trycloudflare.com" },
      // Simulate an LLM that fails/hallucinates so we prove plain code stays accurate
      openRouterRunner: async () => ({
        ok: true,
        modelUsed: "mock:hallucinator",
        parsedJson: {
          intent: "order",
          replyText: "Assalam-o-Alaikum! Total is Rs. 1,600 for 1x Big Noob, 1x Large Noob.",
          orderConfirmed: true,
          orderedItems: [
            { productName: "Big Noob", quantity: 1 },
            { productName: "Large Noob", quantity: 1 },
          ],
        },
      }),
    });

    const buyerJid = "923001234567@s.whatsapp.net";
    const t0 = 1_750_000_000_000;

    // Turn 1: "Order 2 small noob"
    const r1 = await responder.handleCustomerText({
      remoteJid: buyerJid,
      customerName: "Ali",
      text: "Order 2 small noob",
      nowMs: t0,
    });
    assert.equal(r1.shouldReply, true);
    assert.equal(r1.orderCreated, null);
    assert.ok(r1.replyText.includes("Assalam-o-Alaikum"));
    assert.ok(r1.replyText.includes("2x Small Noob = Rs. 200"));
    assert.ok(r1.replyText.includes("Confirm"));
    assert.ok(!r1.replyText.includes("Big Noob"));
    assert.ok(!r1.replyText.includes("Large Noob"));

    // Turn 2: "Confirm" (same chat, no repeated greeting!)
    const r2 = await responder.handleCustomerText({
      remoteJid: buyerJid,
      customerName: "Ali",
      text: "Confirm",
      nowMs: t0 + 15_000,
    });
    assert.equal(r2.shouldReply, true);
    assert.ok(r2.orderCreated);
    assert.equal(r2.orderCreated.itemNote, "2x Small Noob");
    assert.equal(r2.orderCreated.totalAmount, 200);
    assert.match(r2.orderCreated.orderRef, /^SK-[A-Z2-9]{6}$/);
    assert.ok(r2.orderCreated.paymentLink.startsWith("https://shop-test.trycloudflare.com/pay/"));
    assert.ok(!r2.replyText.includes("Assalam-o-Alaikum"), "must not repeat greeting on 2nd message");
    assert.ok(!r2.replyText.includes("Big Noob"));

    // After 12+ hours idle gap, bot greets once again
    const r3 = await responder.handleCustomerText({
      remoteJid: buyerJid,
      customerName: "Ali",
      text: "Do you have big noob?",
      nowMs: t0 + 13 * 60 * 60 * 1000,
    });
    assert.ok(r3.replyText.includes("Assalam-o-Alaikum"), "should greet again after 12+ hour idle gap");
    assert.ok(r3.replyText.includes("Big Noob"));
    assert.ok(r3.replyText.includes("500"));
  });

  it("AT-3: handles 'Small noob, 2' then 'Confirm' accurately", async () => {
    const db = createNoobShopDb();
    const responder = new SellerAiResponder({
      db,
      uid: "seller_noob",
      env: { PUBLIC_URL: "https://shop-test.trycloudflare.com" },
      openRouterRunner: async () => ({ ok: false, status: 503, error: "busy" }),
    });

    const r1 = await responder.handleCustomerText({
      remoteJid: "923009998877@s.whatsapp.net",
      customerName: "Sana",
      text: "Small noob, 2",
    });
    assert.equal(r1.orderCreated, null);
    assert.ok(r1.replyText.includes("2x Small Noob = Rs. 200"));

    const r2 = await responder.handleCustomerText({
      remoteJid: "923009998877@s.whatsapp.net",
      customerName: "Sana",
      text: "Confirm",
    });
    assert.ok(r2.orderCreated);
    assert.equal(r2.orderCreated.itemNote, "2x Small Noob");
    assert.equal(r2.orderCreated.totalAmount, 200);
  });

  it("AT-4: refuses to create an order on 'Confirm' when pending cart is empty even if LLM hallucinates", async () => {
    const db = createNoobShopDb();
    const responder = new SellerAiResponder({
      db,
      uid: "seller_noob",
      env: { PUBLIC_URL: "https://shop-test.trycloudflare.com" },
      openRouterRunner: async () => ({
        ok: true,
        modelUsed: "mock:bad",
        parsedJson: {
          replyText: "Booked 1x Big Noob, 1x Large Noob, 1x Small Noob = Rs. 1,600!",
          orderConfirmed: true,
          orderedItems: [
            { productName: "Big Noob", quantity: 1 },
            { productName: "Large Noob", quantity: 1 },
            { productName: "Small Noob", quantity: 1 },
          ],
          totalAmountPkr: 1600,
        },
      }),
    });

    const out = await responder.handleCustomerText({
      remoteJid: "923001119999@s.whatsapp.net",
      customerName: "Zain",
      text: "Confirm",
    });
    assert.equal(out.shouldReply, true);
    assert.equal(out.orderCreated, null);
    assert.ok(out.replyText.toLowerCase().includes("empty"));
    const orders = await db.collection("users").doc("seller_noob").collection("orders").get();
    assert.equal(orders.docs.length, 0);
  });

  it("AT-5: handles complaint on unpaid order, cancels old unpaid order on Confirm, and books corrected order", async () => {
    const db = createNoobShopDb();
    const responder = new SellerAiResponder({
      db,
      uid: "seller_noob",
      env: { PUBLIC_URL: "https://shop-test.trycloudflare.com" },
      openRouterRunner: async () => ({ ok: false, status: 503, error: "offline" }),
    });

    const jid = "923007771122@s.whatsapp.net";
    const t0 = 1_750_000_000_000;

    // Customer initially booked wrong order (e.g. 1x Big Noob)
    await responder.handleCustomerText({ remoteJid: jid, text: "Order 1 big noob", nowMs: t0 });
    const firstConfirm = await responder.handleCustomerText({ remoteJid: jid, text: "Confirm", nowMs: t0 + 1000 });
    const oldOrderId = firstConfirm.orderCreated.id;
    const oldOrderRef = firstConfirm.orderCreated.orderRef;
    assert.equal(firstConfirm.orderCreated.totalAmount, 500);

    // Customer complains: "This order is incorrect, I ordered 2 small noob"
    const complaintRes = await responder.handleCustomerText({
      remoteJid: jid,
      text: "This order is incorrect, I ordered 2 small noob",
      nowMs: t0 + 2000,
    });
    assert.equal(complaintRes.orderCreated, null);
    assert.ok(complaintRes.replyText.toLowerCase().includes("sorry"));
    assert.ok(complaintRes.replyText.includes("2x Small Noob = Rs. 200"));
    assert.ok(complaintRes.replyText.includes("Confirm"));
    assert.ok(!complaintRes.replyText.includes("Large Noob"), "must not dump catalogue on complaint");

    // Customer replies Confirm -> old unpaid order cancelled (EXPIRED + paymentStatus: cancelled), new order created
    const fixConfirm = await responder.handleCustomerText({
      remoteJid: jid,
      text: "Confirm",
      nowMs: t0 + 3000,
    });
    assert.ok(fixConfirm.orderCreated);
    assert.equal(fixConfirm.orderCreated.itemNote, "2x Small Noob");
    assert.equal(fixConfirm.orderCreated.totalAmount, 200);
    assert.notEqual(fixConfirm.orderCreated.id, oldOrderId);
    assert.notEqual(fixConfirm.orderCreated.orderRef, oldOrderRef);

    const oldSnap = await db.collection("users").doc("seller_noob").collection("orders").doc(oldOrderId).get();
    assert.equal(oldSnap.exists, true, "old order record must not be deleted");
    assert.equal(oldSnap.data().status, "EXPIRED");
    assert.equal(oldSnap.data().paymentStatus, "cancelled");
  });

  it("AT-5b: does not modify PAID order on complaint and escalates to shop owner via WhatsApp", async () => {
    const db = createNoobShopDb();
    const mgr = new SessionManager({
      db,
      env: { PUBLIC_URL: "https://shop-test.trycloudflare.com" },
      config: { dailyCap: 50, repliesPerMinCap: 20, customerHourlyCap: 20, delayMinMs: 0, delayMaxMs: 0 },
      logger: { info() {}, warn() {}, error() {} },
    });
    const entry = mgr._getOrCreateEntry("seller_noob");
    entry.state = "connected";
    const sent = [];
    entry.socket = {
      user: { id: "923001112233:1@s.whatsapp.net" },
      async sendMessage(jid, payload) {
        sent.push({ jid, text: payload.text || payload.caption || "" });
        return { key: { id: `m_${sent.length}`, remoteJid: jid } };
      },
      readMessages: async () => {},
      sendPresenceUpdate: async () => {},
    };

    const buyerJid = "923008881122@s.whatsapp.net";
    await mgr._handleIncomingMessage(
      entry,
      {
        key: { id: "in_p1", fromMe: false, remoteJid: buyerJid },
        pushName: "Hina",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "Confirm 1 big noob" },
      },
      "notify"
    );
    const ordersSnap = await db.collection("users").doc("seller_noob").collection("orders").get();
    const paidOrderId = ordersSnap.docs[0].id;
    const paidOrderRef = ordersSnap.docs[0].data().orderRef;
    await db.collection("users").doc("seller_noob").collection("orders").doc(paidOrderId).update({
      status: "PAID",
      paymentStatus: "paid",
      paidAmount: 500,
    });

    await mgr._handleIncomingMessage(
      entry,
      {
        key: { id: "in_p2", fromMe: false, remoteJid: buyerJid },
        pushName: "Hina",
        messageTimestamp: Math.floor(Date.now() / 1000),
        message: { conversation: "This order is incorrect, I ordered 2 small noob" },
      },
      "notify"
    );

    const paidAfter = await db.collection("users").doc("seller_noob").collection("orders").doc(paidOrderId).get();
    assert.equal(paidAfter.data().status, "PAID");
    assert.equal(paidAfter.data().totalAmount, 500);

    const buyerReply = sent.find((m) => m.jid === buyerJid && m.text.toLowerCase().includes("already been paid"));
    assert.ok(buyerReply, "buyer should get warm apology + owner escalation notice");
    const ownerAlert = sent.find(
      (m) => m.jid === "923001112233@s.whatsapp.net" && m.text.includes(paidOrderRef)
    );
    assert.ok(ownerAlert, "shop owner should receive escalation alert on WhatsApp");
    await mgr.shutdown();
  });

  it("AT-6, AT-7, AT-9 & cart edge cases: answers specific item only, deterministic menu, Roman Urdu, typos, missing qty, ambiguity, and merge", async () => {
    const db = createNoobShopDb();
    const responder = new SellerAiResponder({
      db,
      uid: "seller_noob",
      env: { PUBLIC_URL: "https://shop-test.trycloudflare.com" },
      openRouterRunner: async () => ({ ok: false, status: 503, error: "offline" }),
    });

    // AT-6: "Do you have big noob?" -> Big Noob only
    const q = await responder.handleCustomerText({
      remoteJid: "923001110001@s.whatsapp.net",
      text: "Do you have big noob?",
    });
    assert.ok(q.replyText.includes("Big Noob"));
    assert.ok(q.replyText.includes("500"));
    assert.ok(!q.replyText.includes("Small Noob"));
    assert.ok(!q.replyText.includes("Large Noob"));

    // AT-7: "menu" -> deterministic price-ascending order (Small 100, Big 500, Large 1000)
    const menu = await responder.handleCustomerText({
      remoteJid: "923001110001@s.whatsapp.net",
      text: "menu",
    });
    const idxSmall = menu.replyText.indexOf("Small Noob");
    const idxBig = menu.replyText.indexOf("Big Noob");
    const idxLarge = menu.replyText.indexOf("Large Noob");
    assert.ok(idxSmall >= 0 && idxBig > idxSmall && idxLarge > idxBig);
    assert.ok(!menu.replyText.includes("Assalam-o-Alaikum"), "no repeated greeting on 2nd message");

    // AT-9: Roman Urdu "mujhe 3 big noob chahiye" -> 3x Big Noob = Rs. 1,500
    const ur = await responder.handleCustomerText({
      remoteJid: "923002220002@s.whatsapp.net",
      text: "mujhe 3 big noob chahiye",
    });
    assert.ok(ur.replyText.includes("3x Big Noob = Rs. 1,500"));
    assert.ok(ur.replyText.includes("Confirm"));

    // Typo + missing qty -> asks "How many Small Noob would you like?" -> "2" -> 2x Small Noob = Rs. 200 -> "make it 3" -> 3x Small Noob = Rs. 300
    const typoJid = "923003330003@s.whatsapp.net";
    const typoAsk = await responder.handleCustomerText({ remoteJid: typoJid, text: "Order smol noob" });
    assert.ok(typoAsk.replyText.includes("How many Small Noob would you like?"));

    const qtyReply = await responder.handleCustomerText({ remoteJid: typoJid, text: "2" });
    assert.ok(qtyReply.replyText.includes("2x Small Noob = Rs. 200"));

    const updateQty = await responder.handleCustomerText({ remoteJid: typoJid, text: "make it 3" });
    assert.ok(updateQty.replyText.includes("3x Small Noob = Rs. 300"));

    // Ambiguous query "2 noob" -> asks clarifying question listing options, never guesses
    const ambig = await responder.handleCustomerText({
      remoteJid: "923004440004@s.whatsapp.net",
      text: "Order 2 noob",
    });
    assert.equal(ambig.orderCreated, null);
    assert.ok(ambig.replyText.includes("Small Noob"));
    assert.ok(ambig.replyText.includes("Big Noob"));
    assert.ok(ambig.replyText.includes("Large Noob"));
  });

  it("AT-10: end-to-end WhatsApp order -> payment link -> Demo checkout -> automatic PAID verification & notifications", async () => {
    const db = createNoobShopDb();
    const env = {
      PUBLIC_URL: "https://e2e-sales.trycloudflare.com",
      PAYMENT_PROVIDER: "safepay",
      SAFEPAY_PUBLIC_KEY: "sec_test_pub",
      SAFEPAY_SECRET: "test_secret",
      SAFEPAY_ENV: "sandbox",
      SAFEPAY_DEMO_ENABLED: "true",
    };

    const mgr = new SessionManager({
      db,
      encryptionKey: crypto.randomBytes(32),
      env,
      config: { dailyCap: 100, repliesPerMinCap: 25, customerHourlyCap: 50, delayMinMs: 0, delayMaxMs: 0 },
      logger: { info() {}, warn() {}, error() {} },
    });

    const entry = mgr._getOrCreateEntry("seller_noob");
    entry.state = "connected";
    const sentPayloads = [];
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
      verifyIdTokenFn: async () => ({ uid: "seller_noob" }),
      db,
      env,
      payRateLimitMaxPerMin: 50,
      logger: { warn() {}, info() {}, error() {} },
    });
    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const baseUrl = `http://127.0.0.1:${server.address().port}`;

    try {
      const buyerJid = "923215551234@s.whatsapp.net";
      // 1. Buyer sends "Order 2 small noob"
      await mgr._handleIncomingMessage(
        entry,
        {
          key: { id: "e2e_1", fromMe: false, remoteJid: buyerJid },
          pushName: "Ayesha",
          messageTimestamp: Math.floor(Date.now() / 1000),
          message: { conversation: "Order 2 small noob" },
        },
        "notify"
      );
      assert.equal(sentPayloads.length, 1);
      assert.ok(sentPayloads[0].payload.text.includes("2x Small Noob = Rs. 200"));

      // 2. Buyer sends "Confirm" -> receives QR image + payment link for Rs. 200
      await mgr._handleIncomingMessage(
        entry,
        {
          key: { id: "e2e_2", fromMe: false, remoteJid: buyerJid },
          pushName: "Ayesha",
          messageTimestamp: Math.floor(Date.now() / 1000),
          message: { conversation: "Confirm" },
        },
        "notify"
      );
      assert.equal(sentPayloads.length, 2);
      assert.ok(Buffer.isBuffer(sentPayloads[1].payload.image));
      const caption = sentPayloads[1].payload.caption;
      assert.ok(caption.includes("2x Small Noob"));
      assert.ok(caption.includes("Rs. 200"));
      const linkMatch = caption.match(/https:\/\/e2e-sales\.trycloudflare\.com\/pay\/([a-f0-9]{64})/);
      assert.ok(linkMatch, "payment link must be present in confirmation caption");
      const payToken = linkMatch[1];

      // 3. Payment page loads and Demo Sandbox checkout completes -> order automatically becomes PAID
      const portalRes = await fetch(`${baseUrl}/pay/${payToken}`);
      assert.equal(portalRes.status, 200);
      const portalHtml = await portalRes.text();
      assert.ok(portalHtml.includes("2x Small Noob"));
      assert.ok(portalHtml.includes("200 PKR"));

      const startDemo = await fetch(`${baseUrl}/pay/${payToken}/safepay`, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({ mode: "demo" }).toString(),
        redirect: "manual",
      });
      assert.equal(startDemo.status, 302);
      const demoLoc = new URL(startDemo.headers.get("location"));
      const tracker = demoLoc.searchParams.get("tracker");
      const sig = demoLoc.searchParams.get("sig");

      const completeRes = await fetch(`${baseUrl}/pay/demo-checkout/${payToken}/complete`, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({
          tracker,
          sig,
          action: "approve",
          otp: "123456",
          method: "card",
        }).toString(),
      });
      assert.equal(completeRes.status, 200);

      const linkDoc = await db.collection("payment_links").doc(payToken).get();
      const orderId = linkDoc.data().orderId;
      const paidOrder = await db.collection("users").doc("seller_noob").collection("orders").doc(orderId).get();
      assert.equal(paidOrder.data().status, "PAID");
      assert.equal(paidOrder.data().paidAmount, 200);
      assert.equal(paidOrder.data().verified, true);

      // Buyer + seller WhatsApp confirmation messages automatically dispatched
      assert.equal(sentPayloads.length, 4);
      assert.equal(sentPayloads[2].jid, buyerJid);
      assert.ok(sentPayloads[2].payload.text.includes("confirmed PAID"));
      assert.equal(sentPayloads[3].jid, "923001112233@s.whatsapp.net");
      assert.ok(sentPayloads[3].payload.text.includes("Payment Confirmed"));
    } finally {
      await mgr.shutdown();
      await new Promise((resolve) => server.close(resolve));
    }
  });

  it("AT-11: uses grounded friendly LLM replies across greeting, cart, missing qty, menu, and not-found without double greeting or catalogue dumps", async () => {
    const db = createNoobShopDb();
    const seenPrompts = [];
    const responder = new SellerAiResponder({
      db,
      uid: "seller_noob",
      env: { PUBLIC_URL: "https://shop-test.trycloudflare.com" },
      openRouterRunner: async ({ messages }) => {
        const sys = String(messages[0]?.content || "");
        const user = String(messages[messages.length - 1]?.content || "");
        seenPrompts.push({ sys, user });
        if (user === "Ali: hi") {
          return {
            ok: true,
            modelUsed: "mock:friendly",
            parsedJson: {
              intent: "greeting",
              replyText: "Hi Ali! Happy to help you today, what are you looking for?",
            },
          };
        }
        if (user.includes("Order smol noob")) {
          return {
            ok: true,
            modelUsed: "mock:friendly",
            parsedJson: {
              intent: "order",
              replyText: "Sure! How many Small Noob would you like?",
            },
          };
        }
        if (user === "Ali: 2") {
          return {
            ok: true,
            modelUsed: "mock:friendly",
            parsedJson: {
              intent: "order",
              replyText: "Lovely, added 2x Small Noob (Rs. 200). Reply Confirm whenever you're ready!",
            },
          };
        }
        if (user.includes("red velvet cake")) {
          return {
            ok: true,
            modelUsed: "mock:friendly",
            parsedJson: {
              intent: "question",
              replyText: "Sorry, we don't carry red velvet cake right now! Want to peek at our menu?",
            },
          };
        }
        return {
          ok: true,
          modelUsed: "mock:friendly",
          parsedJson: {
            intent: "menu",
            replyText: "Here's what we have today!",
          },
        };
      },
    });

    const jid = "923005556677@s.whatsapp.net";
    const t0 = 1_750_000_000_000;

    // 1. Greeting on fresh session replies immediately in English (no forced language menu)
    const g = await responder.handleCustomerText({ remoteJid: jid, customerName: "Ali", text: "hi", nowMs: t0 });
    assert.equal(g.replyText, "Hi Ali! Happy to help you today, what are you looking for?");

    // 2. Missing qty receives grounded outcome in prompt and uses natural LLM question
    const q = await responder.handleCustomerText({ remoteJid: jid, customerName: "Ali", text: "Order smol noob", nowMs: t0 + 1000 });
    assert.equal(q.replyText, "Sure! How many Small Noob would you like?");
    assert.ok(seenPrompts[1].sys.includes("Small Noob"));

    // 3. Numeric "2" here is quantity and uses natural LLM phrasing
    const c = await responder.handleCustomerText({ remoteJid: jid, customerName: "Ali", text: "2", nowMs: t0 + 2000 });
    assert.equal(c.replyText, "Lovely, added 2x Small Noob (Rs. 200). Reply Confirm whenever you're ready!");

    // 4. Item not found stays polite and brief without dumping catalogue
    const nf = await responder.handleCustomerText({ remoteJid: jid, customerName: "Ali", text: "Do you have red velvet cake?", nowMs: t0 + 3000 });
    assert.equal(nf.replyText, "Sorry, we don't carry red velvet cake right now! Want to peek at our menu?");
    assert.ok(!nf.replyText.includes("Large Noob"));

    // 5. Menu wraps LLM's friendly 1-line intro around the deterministic formatted list
    const m = await responder.handleCustomerText({ remoteJid: jid, customerName: "Ali", text: "menu", nowMs: t0 + 4000 });
    assert.ok(m.replyText.startsWith("Here's what we have today!"));
    const idxSmall = m.replyText.indexOf("Small Noob");
    const idxBig = m.replyText.indexOf("Big Noob");
    const idxLarge = m.replyText.indexOf("Large Noob");
    assert.ok(idxSmall > 0 && idxBig > idxSmall && idxLarge > idxBig);
  });

  it("AT-12: automatically picks buyer language (Urdu, Roman Urdu, English), enforces highest-priority seller instructions, and formats cleanly for WhatsApp", async () => {
    const db = createNoobShopDb({
      botInstructions: "Always mention delivery is Rs. 200 across Pakistan.",
    });
    const seenSystems = [];
    const responder = new SellerAiResponder({
      db,
      uid: "seller_noob",
      env: { PUBLIC_URL: "https://shop-test.trycloudflare.com" },
      openRouterRunner: async ({ messages }) => {
        seenSystems.push(String(messages[0]?.content || ""));
        return { ok: false, status: 503, error: "offline" };
      },
    });

    // Customer A writes in Urdu script -> bot auto-detects pure Urdu immediately and formats invoice cleanly
    const urJid = "923006661111@s.whatsapp.net";
    const u1 = await responder.handleCustomerText({
      remoteJid: urJid,
      text: "السلام علیکم مجھے فہرست دکھا دیں",
    });
    assert.ok(u1.replyText.includes("السلام علیکم!"));
    assert.ok(u1.replyText.includes("• *Small Noob* - Rs. 100"));
    assert.ok(seenSystems[0].indexOf("HIGHEST PRIORITY SELLER BOT BEHAVIOR") < seenSystems[0].indexOf("DEFAULT STYLE"));
    assert.ok(seenSystems[0].includes("Always mention delivery is Rs. 200 across Pakistan."));

    const u2 = await responder.handleCustomerText({ remoteJid: urJid, text: "2 Small Noob" });
    assert.ok(u2.replyText.includes("2x Small Noob = Rs. 200"));
    assert.ok(u2.replyText.includes("تصدیق"));

    const u3 = await responder.handleCustomerText({ remoteJid: urJid, text: "تصدیق" });
    assert.ok(u3.orderCreated);
    assert.ok(u3.replyText.includes("*Order Ref:*"));
    assert.ok(u3.replyText.includes("*کل رقم:* Rs. 200"));

    // Customer B starts in English, then switches naturally to Roman Urdu
    const switchJid = "923006662222@s.whatsapp.net";
    const e1 = await responder.handleCustomerText({
      remoteJid: switchJid,
      text: "Assalam o Alaikum, show me your menu please",
    });
    assert.ok(e1.replyText.includes("Here's what we have:"));

    const r1 = await responder.handleCustomerText({
      remoteJid: switchJid,
      text: "mujhe 2 small noob chahiye",
    });
    assert.ok(r1.replyText.includes("2x Small Noob = Rs. 200"));
    assert.ok(r1.replyText.includes("tasdeeq"));
    assert.ok(seenSystems[seenSystems.length - 1].includes("authentic Urdu terminologies"));
  });
});
