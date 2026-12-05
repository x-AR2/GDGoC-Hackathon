const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const AYESHA_UID = "ayesha_boutique_123";
const SANA_UID = "sana_crafts_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function validShopProfile(uid, now = new Date(Date.now() - 2000)) {
  return {
    userId: uid,
    shopName: "Ayesha Lawn Boutique",
    whatsappNumber: "03001234567",
    paymentMethod: "EASYPAISA",
    accountTitle: "Ayesha Bibi",
    accountNumber: "03001234567",
    greetingMessage: "Assalam-o-Alaikum! Welcome to Ayesha Lawn Boutique.",
    allowedEmojis: "🙂🌸",
    botActive: true,
    createdAt: now,
    updatedAt: now,
  };
}

function validProduct(uid, now = new Date(Date.now() - 2000)) {
  return {
    userId: uid,
    name: "Rose Pink Embroidered 3pc Suit",
    pricePkr: 3500,
    category: "Suits",
    description: "Soft lawn fabric with floral chiffon dupatta",
    available: true,
    createdAt: now,
    updatedAt: now,
  };
}

function validPaymentCheckPayload(uid, now = new Date(Date.now() - 2000)) {
  return {
    userId: uid,
    checkType: "SCREENSHOT",
    verdict: "INCOMPLETE",
    expectedAmount: 3500,
    detectedAmount: 1500,
    shortfallAmount: 2000,
    provider: "EasyPaisa",
    senderName: "Hina Tariq",
    senderPhone: "03001234567",
    transactionId: "TID99887766",
    summaryEn: "Short paid by Rs. 2,000. Only Rs. 1,500 found.",
    summaryUrdu: "Pooray paisay nahi aaye. Sirf Rs. 1,500 bheje hain, Rs. 2,000 baqi hain.",
    redFlags: ["Paid Rs. 1,500 instead of Rs. 3,500"],
    createdAt: now,
    updatedAt: now,
  };
}

function validOrderPayload(uid, now = new Date(Date.now() - 2000)) {
  const expires = new Date(now.getTime() + 24 * 60 * 60 * 1000);
  return {
    userId: uid,
    customerName: "Zara Ahmed",
    customerPhone: "03211234567",
    itemNote: "1x Rose Pink Embroidered 3pc Suit",
    orderRef: "SK-4821",
    source: "WHATSAPP_BOT",
    paymentLink: "https://sakhisafe.app/pay?ref=SK-4821&amt=3500",
    verified: false,
    totalAmount: 3500,
    paidAmount: 0,
    status: "PENDING",
    expiresAt: expires,
    evidenceIds: [],
    trustLevel: "UNCONFIRMED",
    notifyBuyer: false,
    createdAt: now,
    updatedAt: now,
  };
}

function validPaymentEvidencePayload(uid, now = new Date(Date.now() - 2000)) {
  return {
    userId: uid,
    source: "SMS",
    strength: "MEDIUM",
    provider: "EasyPaisa",
    amountPkr: 3500,
    senderName: "Zara Ahmed",
    senderPhoneMasked: "0321***4567",
    transactionId: "EP99881122",
    receivedAt: now,
    parserId: "generic_heuristic_v1",
    parserConfidence: "LOW",
    contentHash: "a".repeat(64),
    matchedOrderId: "",
    matchState: "UNMATCHED",
    createdAt: now,
    updatedAt: now,
  };
}

function validFlaggedBuyerPayload(uid, now = new Date(Date.now() - 2000)) {
  return {
    userId: uid,
    buyerName: "Fake Buyer Account",
    phoneNumber: "03129876543",
    reason: "FAKE_SMS",
    notes: "Sent fake EasyPaisa alert from personal 0312 number.",
    createdAt: now,
    updatedAt: now,
  };
}

test("Unauthenticated users are denied across all 6 collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(AYESHA_UID).collection("shop_profile").get());
  await assertFails(unauthDb.collection("users").doc(AYESHA_UID).collection("catalogue").get());
  await assertFails(unauthDb.collection("users").doc(AYESHA_UID).collection("orders").get());
  await assertFails(unauthDb.collection("users").doc(AYESHA_UID).collection("payment_checks").get());
  await assertFails(unauthDb.collection("users").doc(AYESHA_UID).collection("payment_evidence").get());
  await assertFails(unauthDb.collection("users").doc(AYESHA_UID).collection("flagged_buyers").get());
});

test("Owner can manage shop_profile and cross-user access is blocked", async () => {
  const ayeshaDb = testEnv.authenticatedContext(AYESHA_UID).firestore();
  const sanaDb = testEnv.authenticatedContext(SANA_UID).firestore();
  const ref = ayeshaDb.collection("users").doc(AYESHA_UID).collection("shop_profile").doc("config");

  await assertSucceeds(ref.set({ ...validShopProfile(AYESHA_UID), allowedEmojis: "🙂🌸" }));
  await assertSucceeds(
    ref.update({
      botActive: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Update WhatsApp Cloud API settings cleanly
  await assertSucceeds(
    ref.update({
      whatsappMode: "CLOUD_API",
      whatsappVerifyToken: "sakhi_verify_token_123",
      updatedAt: new Date(Date.now() - 450),
    })
  );

  // Reject invalid whatsappMode enum
  await assertFails(
    ref.update({
      whatsappMode: "UNLIMITED_PAID",
      whatsappVerifyToken: "tok",
      updatedAt: new Date(Date.now() - 420),
    })
  );

  // Reject allowedEmojis over 40 chars
  await assertFails(
    ref.update({
      allowedEmojis: "🙂".repeat(25),
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Reject ghost field
  await assertFails(
    ref.update({
      botActive: true,
      isAdmin: true,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Reject allowedEmojis longer than 40 characters
  await assertFails(
    ref.update({
      shopName: "Ayesha Lawn Boutique",
      whatsappNumber: "03001234567",
      paymentMethod: "EASYPAISA",
      accountTitle: "Ayesha Bibi",
      accountNumber: "03001234567",
      greetingMessage: "Assalam-o-Alaikum!",
      allowedEmojis: "x".repeat(41),
      botActive: true,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Cross-user read/write blocked
  await assertFails(
    sanaDb.collection("users").doc(AYESHA_UID).collection("shop_profile").doc("config").get()
  );
});

test("Owner can manage catalogue items with price/bounds checks and isolation", async () => {
  const ayeshaDb = testEnv.authenticatedContext(AYESHA_UID).firestore();
  const sanaDb = testEnv.authenticatedContext(SANA_UID).firestore();
  const col = ayeshaDb.collection("users").doc(AYESHA_UID).collection("catalogue");

  await assertSucceeds(col.doc("prod_1").set(validProduct(AYESHA_UID)));
  await assertSucceeds(
    col.doc("prod_1").update({
      available: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Zero or negative price rejected
  await assertFails(
    col.doc("prod_bad").set({
      ...validProduct(AYESHA_UID),
      pricePkr: 0,
    })
  );

  // Cross-user read rejected
  await assertFails(
    sanaDb.collection("users").doc(AYESHA_UID).collection("catalogue").get()
  );
});

test("Enriched WhatsApp Bot orders support verified payments, one-time notifyBuyer, and lock on terminal PAID", async () => {
  const db = testEnv.authenticatedContext(AYESHA_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const ref = db.collection("users").doc(AYESHA_UID).collection("orders").doc("ord_1");

  await assertSucceeds(ref.set(validOrderPayload(AYESHA_UID, created)));

  // Partial payment update
  await assertSucceeds(
    ref.update({
      paidAmount: 1500,
      status: "PARTIAL",
      verified: false,
      evidenceIds: ["ev_1"],
      trustLevel: "UNCONFIRMED",
      notifyBuyer: true,
      updatedAt: new Date(Date.now() - 3000),
    })
  );

  // Confirmed full payment transition to terminal PAID with notifyBuyer flag
  await assertSucceeds(
    ref.update({
      paidAmount: 3500,
      status: "PAID",
      verified: true,
      evidenceIds: ["ev_1", "ev_2"],
      trustLevel: "VERIFIED",
      notifyBuyer: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Terminal lock rejects any payment/status update
  await assertFails(
    ref.update({
      paidAmount: 1000,
      status: "PARTIAL",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // WhatsApp bridge may clear notifyBuyer from true -> false once
  await assertSucceeds(
    ref.update({
      notifyBuyer: false,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Once cleared, no further update is permitted (even re-enabling notifyBuyer)
  await assertFails(
    ref.update({
      notifyBuyer: true,
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("Payment evidence forbids raw text, enforces owner isolation, and allows strength upgrade", async () => {
  const ayeshaDb = testEnv.authenticatedContext(AYESHA_UID).firestore();
  const sanaDb = testEnv.authenticatedContext(SANA_UID).firestore();
  const ref = ayeshaDb.collection("users").doc(AYESHA_UID).collection("payment_evidence").doc("ev_1");

  // Reject raw message text field
  await assertFails(
    ref.set({
      ...validPaymentEvidencePayload(AYESHA_UID),
      rawText: "Rs 3500 received from Zara",
    })
  );

  // Reject invalid contentHash
  await assertFails(
    ref.set({
      ...validPaymentEvidencePayload(AYESHA_UID),
      contentHash: "not_a_sha256_hash",
    })
  );

  // Valid SMS evidence creation succeeds
  await assertSucceeds(ref.set(validPaymentEvidencePayload(AYESHA_UID)));

  // Suggest/confirm order match succeeds
  await assertSucceeds(
    ref.update({
      matchedOrderId: "ord_1",
      matchState: "SUGGESTED",
      updatedAt: new Date(Date.now() - 800),
    })
  );

  // Merging stronger NOTIFICATION evidence into existing SMS record succeeds
  await assertSucceeds(
    ref.update({
      source: "NOTIFICATION",
      strength: "STRONG",
      contentHash: "b".repeat(64),
      matchState: "CONFIRMED",
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Downgrading STRONG back to MEDIUM is rejected
  await assertFails(
    ref.update({
      source: "SMS",
      strength: "MEDIUM",
      contentHash: "c".repeat(64),
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Cross-user read/write blocked
  await assertFails(
    sanaDb.collection("users").doc(AYESHA_UID).collection("payment_evidence").doc("ev_1").get()
  );
});

test("Payment checks remain immutable and flagged_buyers stay isolated per owner", async () => {
  const ayeshaDb = testEnv.authenticatedContext(AYESHA_UID).firestore();
  const sanaDb = testEnv.authenticatedContext(SANA_UID).firestore();

  const checkRef = ayeshaDb.collection("users").doc(AYESHA_UID).collection("payment_checks").doc("chk_1");
  await assertSucceeds(checkRef.set(validPaymentCheckPayload(AYESHA_UID)));
  await assertFails(checkRef.update({ verdict: "SAFE", updatedAt: new Date(Date.now() - 500) }));

  const buyerRef = ayeshaDb.collection("users").doc(AYESHA_UID).collection("flagged_buyers").doc("b_1");
  await assertSucceeds(buyerRef.set(validFlaggedBuyerPayload(AYESHA_UID)));
  await assertFails(
    sanaDb.collection("users").doc(AYESHA_UID).collection("flagged_buyers").doc("b_1").get()
  );
});

test("Sandbox isSynthetic records validate type and remain immutable across orders, evidence, and checks", async () => {
  const db = testEnv.authenticatedContext(AYESHA_UID).firestore();
  const created = new Date(Date.now() - 5000);

  // Orders with isSynthetic = true succeed, non-boolean isSynthetic fails, flipping isSynthetic fails
  const ordRef = db.collection("users").doc(AYESHA_UID).collection("orders").doc("sim_ord_1");
  await assertSucceeds(ordRef.set({ ...validOrderPayload(AYESHA_UID, created), isSynthetic: true }));
  await assertFails(
    db.collection("users").doc(AYESHA_UID).collection("orders").doc("sim_ord_bad").set({
      ...validOrderPayload(AYESHA_UID, created),
      isSynthetic: "true",
    })
  );
  await assertFails(
    ordRef.update({
      isSynthetic: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // PaymentEvidence with isSynthetic = true succeeds and cannot flip to false on update
  const evRef = db.collection("users").doc(AYESHA_UID).collection("payment_evidence").doc("sim_ev_1");
  await assertSucceeds(evRef.set({ ...validPaymentEvidencePayload(AYESHA_UID, created), isSynthetic: true }));
  await assertFails(
    evRef.update({
      matchedOrderId: "sim_ord_1",
      matchState: "SUGGESTED",
      isSynthetic: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // PaymentCheck with isSynthetic = true succeeds
  const chkRef = db.collection("users").doc(AYESHA_UID).collection("payment_checks").doc("sim_chk_1");
  await assertSucceeds(chkRef.set({ ...validPaymentCheckPayload(AYESHA_UID, created), isSynthetic: true }));
});

test("bridge_sessions denies all unauthenticated and authenticated client access", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ayeshaDb = testEnv.authenticatedContext(AYESHA_UID).firestore();
  const sanaDb = testEnv.authenticatedContext(SANA_UID).firestore();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("bridge_sessions").doc(AYESHA_UID).set({
      uid: AYESHA_UID,
      encryptedPayload: "{\"v\":1,\"alg\":\"aes-256-gcm\",\"iv\":\"a\",\"tag\":\"b\",\"ciphertext\":\"c\"}",
      keyVersion: 1,
      updatedAt: new Date(),
    });
  });

  await assertFails(unauthDb.collection("bridge_sessions").doc(AYESHA_UID).get());
  await assertFails(unauthDb.collection("bridge_sessions").get());
  await assertFails(ayeshaDb.collection("bridge_sessions").doc(AYESHA_UID).get());
  await assertFails(ayeshaDb.collection("bridge_sessions").get());
  await assertFails(
    ayeshaDb.collection("bridge_sessions").doc(AYESHA_UID).set({
      uid: AYESHA_UID,
      encryptedPayload: "tampered",
      keyVersion: 1,
      updatedAt: new Date(),
    })
  );
  await assertFails(ayeshaDb.collection("bridge_sessions").doc(AYESHA_UID).update({ encryptedPayload: "x" }));
  await assertFails(ayeshaDb.collection("bridge_sessions").doc(AYESHA_UID).delete());
  await assertFails(sanaDb.collection("bridge_sessions").doc(AYESHA_UID).get());
});

test("bridge_logs allows signed-in owner read-only access and denies cross-user reads and all client writes", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ayeshaDb = testEnv.authenticatedContext(AYESHA_UID).firestore();
  const sanaDb = testEnv.authenticatedContext(SANA_UID).firestore();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore()
      .collection("bridge_logs").doc(AYESHA_UID)
      .collection("events").doc("ev_1")
      .set({
        ts: Date.now(),
        level: "info",
        step: "reply_sent",
        message: "Reply sent via model",
        jid: "***4567",
      });
  });

  // Owner can read single event and list with orderBy("ts", "desc").limit(200)
  await assertSucceeds(
    ayeshaDb.collection("bridge_logs").doc(AYESHA_UID).collection("events").doc("ev_1").get()
  );
  await assertSucceeds(
    ayeshaDb.collection("bridge_logs").doc(AYESHA_UID).collection("events")
      .orderBy("ts", "desc")
      .limit(200)
      .get()
  );

  // Owner cannot create, update, or delete bridge log events from client
  await assertFails(
    ayeshaDb.collection("bridge_logs").doc(AYESHA_UID).collection("events").doc("ev_2").set({
      ts: Date.now(),
      level: "info",
      step: "spoof",
      message: "client write",
      jid: "***1111",
    })
  );
  await assertFails(
    ayeshaDb.collection("bridge_logs").doc(AYESHA_UID).collection("events").doc("ev_1").update({
      message: "tampered",
    })
  );
  await assertFails(
    ayeshaDb.collection("bridge_logs").doc(AYESHA_UID).collection("events").doc("ev_1").delete()
  );

  // Cross-user and unauthenticated reads/writes are blocked
  await assertFails(
    sanaDb.collection("bridge_logs").doc(AYESHA_UID).collection("events").doc("ev_1").get()
  );
  await assertFails(
    sanaDb.collection("bridge_logs").doc(AYESHA_UID).collection("events").get()
  );
  await assertFails(
    unauthDb.collection("bridge_logs").doc(AYESHA_UID).collection("events").doc("ev_1").get()
  );
  await assertFails(
    unauthDb.collection("bridge_logs").doc(AYESHA_UID).collection("events").get()
  );
});

test("bridge_config allows signed-in read-only access and denies unauthenticated reads and all client writes", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ayeshaDb = testEnv.authenticatedContext(AYESHA_UID).firestore();
  const sanaDb = testEnv.authenticatedContext(SANA_UID).firestore();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("bridge_config").doc("current").set({
      url: "https://sample-tunnel.trycloudflare.com",
      updatedAt: new Date(),
    });
  });

  await assertSucceeds(ayeshaDb.collection("bridge_config").doc("current").get());
  await assertSucceeds(sanaDb.collection("bridge_config").doc("current").get());

  await assertFails(unauthDb.collection("bridge_config").doc("current").get());
  await assertFails(
    ayeshaDb.collection("bridge_config").doc("current").set({
      url: "https://evil.trycloudflare.com",
      updatedAt: new Date(),
    })
  );
  await assertFails(
    ayeshaDb.collection("bridge_config").doc("current").update({
      url: "https://evil.trycloudflare.com",
    })
  );
  await assertFails(ayeshaDb.collection("bridge_config").doc("current").delete());
});




