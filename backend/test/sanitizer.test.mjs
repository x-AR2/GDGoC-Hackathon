import test from "node:test";
import assert from "node:assert/strict";
import { sanitizeOutput, sanitizeJsonStrings } from "../src/sanitizer.js";
import { handleRequest } from "../src/index.js";

test("sanitizeOutput replaces em-dashes and en-dashes naturally", () => {
  assert.equal(sanitizeOutput("PKR 1,500 \u2013 paid", ""), "PKR 1,500, paid");
  assert.equal(sanitizeOutput("Hello \u2014 welcome!", ""), "Hello, welcome!");
  assert.equal(sanitizeOutput("Rs. 1,500\u20132,000", ""), "Rs. 1,500-2,000");
});

test("sanitizeOutput strips skin-tone, flag, ZWJ, keycap, and variation emojis when allowlist empty", () => {
  const dirty =
    "Salam \uD83C\uDF38! Confirm 👍🏽 order 🇵🇰 for family 👨‍👩‍👧 1️⃣ item ❤️ ©️ ✨";
  assert.equal(
    sanitizeOutput(dirty, ""),
    "Salam! Confirm order for family item"
  );
});

test("sanitizeOutput keeps only seller-allowed emojis and strips others", () => {
  const dirty = "Salam 🙂🌸! Order ready 🚀 👍🏽 🎉";
  assert.equal(sanitizeOutput(dirty, "🙂🌸"), "Salam 🙂🌸! Order ready");
});

test("sanitizeOutput handles ZWJ and skin-tone emojis inside allowed list strictly", () => {
  const dirty = "Hi 👍 👍🏽 👨‍👩‍👧 👩";
  assert.equal(sanitizeOutput(dirty, "👍"), "Hi 👍");
  assert.equal(sanitizeOutput(dirty, "👍🏽👨‍👩‍👧"), "Hi 👍🏽 👨‍👩‍👧");
});

test("sanitizeJsonStrings cleans replyText and redFlags without corrupting numbers", () => {
  const cleaned = sanitizeJsonStrings(
    {
      replyText: "Total Rs. 3,500 \u2013 confirm 🙂🚀",
      orderedItemsSummary: "1x Suit 🌸",
      redFlags: ["Warning \u2014 edited receipt 🚨"],
    },
    "🙂"
  );
  assert.equal(cleaned.replyText, "Total Rs. 3,500, confirm 🙂");
  assert.equal(cleaned.orderedItemsSummary, "1x Suit");
  assert.deepEqual(cleaned.redFlags, ["Warning, edited receipt"]);
});

test("POST /ai chat sanitizes AI output according to allowedEmojis", async () => {
  const mockFetch = async () =>
    new Response(
      JSON.stringify({
        choices: [
          {
            message: {
              content: JSON.stringify({
                replyText: "PKR 1,500 \u2013 paid 🙂🎉👍🏽",
                orderConfirmed: false,
                orderedItems: [],
                orderedItemsSummary: "",
                totalAmountPkr: 0,
                customerNameDetected: "",
              }),
            },
          },
        ],
      }),
      { status: 200 }
    );

  const req = new Request("http://127.0.0.1:8787/ai", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      task: "chat",
      allowedEmojis: "🙂",
      messages: [{ role: "user", content: "Hi" }],
    }),
  });

  const res = await handleRequest(
    req,
    { OPENROUTER_API_KEY: "test-key", DEV_ALLOW_UNAUTH_LOCAL: "true" },
    { fetchImpl: mockFetch }
  );
  const data = await res.json();
  assert.equal(res.status, 200);
  assert.equal(data.parsedJson.replyText, "PKR 1,500, paid 🙂");
});
