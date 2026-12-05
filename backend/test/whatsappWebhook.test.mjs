import { test } from "node:test";
import assert from "node:assert/strict";
import { handleRequest } from "../src/index.js";
import {
  resetWhatsAppGuardrailsForTest,
  setWhatsAppMonthlyCountForTest,
  signMetaWebhookPayload,
} from "../src/whatsappWebhook.js";

const BASE_ENV = {
  OPENROUTER_API_KEY: "test-or-key",
  OPENROUTER_TEXT_MODELS: "model/free-chat:free",
  META_VERIFY_TOKEN: "verify-secret-123",
  META_APP_SECRET: "app-secret-456",
  META_ACCESS_TOKEN: "meta-token-789",
  META_PHONE_NUMBER_ID: "1234567890",
  FREE_MONTHLY_LIMIT: "1000",
  FREE_WARN_THRESHOLD: "800",
  WA_DAILY_REPLY_LIMIT: "45",
  WA_SENDER_DAILY_LIMIT: "10",
  WA_SENDER_COOLDOWN_MS: "4000",
  WA_ALLOWED_EMOJIS: "\uD83C\uDF38",
  WA_SHOP_NAME: "Noor Silk Studio",
};

function makeIncomingTextWebhook(from = "923001234567", bodyText = "Price of Pink Lawn Suit?", timestampSec) {
  return JSON.stringify({
    object: "whatsapp_business_account",
    entry: [
      {
        changes: [
          {
            value: {
              metadata: { phone_number_id: "1234567890" },
              contacts: [{ profile: { name: "Amina" }, wa_id: from }],
              messages: [
                {
                  from,
                  id: "wamid.test1",
                  timestamp: String(timestampSec ?? Math.floor(Date.now() / 1000)),
                  type: "text",
                  text: { body: bodyText },
                },
              ],
            },
          },
        ],
      },
    ],
  });
}

test("GET /whatsapp-webhook verifies hub.challenge and rejects wrong token", async () => {
  const okReq = new Request(
    "https://sakhisafe.workers.dev/whatsapp-webhook?hub.mode=subscribe&hub.verify_token=verify-secret-123&hub.challenge=998877"
  );
  const okRes = await handleRequest(okReq, BASE_ENV);
  assert.equal(okRes.status, 200);
  assert.equal(await okRes.text(), "998877");

  const badReq = new Request(
    "https://sakhisafe.workers.dev/whatsapp-webhook?hub.mode=subscribe&hub.verify_token=wrong&hub.challenge=998877"
  );
  const badRes = await handleRequest(badReq, BASE_ENV);
  assert.equal(badRes.status, 403);
});

test("POST /whatsapp-webhook rejects missing or tampered HMAC signature", async () => {
  resetWhatsAppGuardrailsForTest();
  const payload = makeIncomingTextWebhook();
  const reqNoSig = new Request("https://sakhisafe.workers.dev/whatsapp-webhook", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: payload,
  });
  const resNoSig = await handleRequest(reqNoSig, BASE_ENV);
  assert.equal(resNoSig.status, 401);

  const reqBadSig = new Request("https://sakhisafe.workers.dev/whatsapp-webhook", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Hub-Signature-256": "sha256=deadbeef",
    },
    body: payload,
  });
  const resBadSig = await handleRequest(reqBadSig, BASE_ENV);
  assert.equal(resBadSig.status, 401);
});

test("POST /whatsapp-webhook ignores delivery status events cleanly", async () => {
  resetWhatsAppGuardrailsForTest();
  const raw = JSON.stringify({
    entry: [{ changes: [{ value: { statuses: [{ id: "wamid.1", status: "read" }] } }] }],
  });
  const sig = await signMetaWebhookPayload(raw, BASE_ENV.META_APP_SECRET);
  const req = new Request("https://sakhisafe.workers.dev/whatsapp-webhook", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Hub-Signature-256": sig },
    body: raw,
  });
  const res = await handleRequest(req, BASE_ENV);
  assert.equal(res.status, 200);
  const json = await res.json();
  assert.equal(json.ignored, "status");
});

test("POST /whatsapp-webhook runs free AI, sanitizes dashes/emojis, and sends text-only Meta reply", async () => {
  resetWhatsAppGuardrailsForTest();
  const nowMs = 1_795_000_000_000;
  const nowSec = Math.floor(nowMs / 1000);
  const raw = makeIncomingTextWebhook("923001112233", "Confirm 1 pink suit please", nowSec - 10);
  const sig = await signMetaWebhookPayload(raw, BASE_ENV.META_APP_SECRET);

  const calls = [];
  const mockFetch = async (url, init) => {
    calls.push({ url, body: JSON.parse(init.body) });
    if (String(url).includes("openrouter.ai")) {
      return new Response(
        JSON.stringify({
          choices: [
            {
              message: {
                content: JSON.stringify({
                  replyText: "Assalam-o-Alaikum \u2014 Pink Suit Rs. 3,500 \uD83C\uDF38 \uD83D\uDE80",
                  orderConfirmed: true,
                  orderedItemsSummary: "1x Pink Lawn Suit",
                  totalAmountPkr: 3500,
                }),
              },
            },
          ],
        }),
        { status: 200 }
      );
    }
    return new Response(JSON.stringify({ messages: [{ id: "wamid.out1" }] }), { status: 200 });
  };

  const req = new Request("https://sakhisafe.workers.dev/whatsapp-webhook", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Hub-Signature-256": sig },
    body: raw,
  });
  const res = await handleRequest(req, BASE_ENV, { fetchImpl: mockFetch, nowMs });
  assert.equal(res.status, 200);
  const json = await res.json();
  assert.equal(json.replied, true);
  assert.match(json.orderRef, /^SK-[A-Z0-9]{6}$/);
  assert.equal(json.monthlyCount, 1);

  const graphCall = calls.find((c) => String(c.url).includes("graph.facebook.com"));
  assert.ok(graphCall, "Expected outbound Meta Graph API text call");
  assert.equal(graphCall.body.type, "text");
  assert.equal(graphCall.body.text.body.includes("\u2014"), false);
  assert.equal(graphCall.body.text.body.includes("\uD83D\uDE80"), false);
  assert.equal(graphCall.body.text.body.includes("\uD83C\uDF38"), true);
});

test("POST /whatsapp-webhook blocks replies once FREE_MONTHLY_LIMIT is reached and blocks outside 24h window", async () => {
  resetWhatsAppGuardrailsForTest();
  const nowMs = 1_795_000_000_000;
  const nowSec = Math.floor(nowMs / 1000);
  setWhatsAppMonthlyCountForTest(1000, nowMs);

  let aiCalled = false;
  const mockFetch = async () => {
    aiCalled = true;
    return new Response("{}", { status: 200 });
  };

  const raw = makeIncomingTextWebhook("923001112233", "Hello?", nowSec - 10);
  const sig = await signMetaWebhookPayload(raw, BASE_ENV.META_APP_SECRET);
  const req = new Request("https://sakhisafe.workers.dev/whatsapp-webhook", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Hub-Signature-256": sig },
    body: raw,
  });
  const res = await handleRequest(req, BASE_ENV, { fetchImpl: mockFetch, nowMs });
  const json = await res.json();
  assert.equal(res.status, 200);
  assert.equal(json.replied, false);
  assert.equal(json.blocked, "monthly_free_limit_reached");
  assert.equal(aiCalled, false);

  // Also test outside 24h free customer-initiated service window
  setWhatsAppMonthlyCountForTest(10, nowMs);
  const oldRaw = makeIncomingTextWebhook("923001112233", "Old message", nowSec - 90000);
  const oldSig = await signMetaWebhookPayload(oldRaw, BASE_ENV.META_APP_SECRET);
  const oldReq = new Request("https://sakhisafe.workers.dev/whatsapp-webhook", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Hub-Signature-256": oldSig },
    body: oldRaw,
  });
  const oldRes = await handleRequest(oldReq, BASE_ENV, { fetchImpl: mockFetch, nowMs });
  const oldJson = await oldRes.json();
  assert.equal(oldJson.blocked, "outside_24h_free_window");
  assert.equal(aiCalled, false);
});
