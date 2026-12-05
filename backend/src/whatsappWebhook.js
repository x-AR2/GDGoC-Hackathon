import { getWhatsAppConfig } from "./config.js";
import { runOpenRouterChain } from "./openrouter.js";
import { sanitizeOutput } from "./sanitizer.js";

const FREE_WINDOW_SECONDS = 24 * 60 * 60;

// Zero-cost isolate-local quota state (or shared via optional RATE_LIMIT_KV if configured).
const quotaState = {
  monthKey: "",
  monthlyCount: 0,
  dayKey: "",
  dailyCount: 0,
  senderDayCounts: new Map(),
  senderLastReplyMs: new Map(),
};

export function resetWhatsAppGuardrailsForTest() {
  quotaState.monthKey = "";
  quotaState.monthlyCount = 0;
  quotaState.dayKey = "";
  quotaState.dailyCount = 0;
  quotaState.senderDayCounts.clear();
  quotaState.senderLastReplyMs.clear();
}

export function setWhatsAppMonthlyCountForTest(count, nowMs = Date.now()) {
  quotaState.monthKey = utcMonthKey(nowMs);
  quotaState.monthlyCount = Math.max(0, Number(count) || 0);
}

function utcMonthKey(nowMs = Date.now()) {
  return new Date(nowMs).toISOString().slice(0, 7);
}

function utcDayKey(nowMs = Date.now()) {
  return new Date(nowMs).toISOString().slice(0, 10);
}

function rollCountersIfNeeded(nowMs) {
  const mKey = utcMonthKey(nowMs);
  if (quotaState.monthKey !== mKey) {
    quotaState.monthKey = mKey;
    quotaState.monthlyCount = 0;
  }
  const dKey = utcDayKey(nowMs);
  if (quotaState.dayKey !== dKey) {
    quotaState.dayKey = dKey;
    quotaState.dailyCount = 0;
    quotaState.senderDayCounts.clear();
  }
}

export function getWhatsAppGuardrailStatus(env = {}, nowMs = Date.now()) {
  rollCountersIfNeeded(nowMs);
  const cfg = getWhatsAppConfig(env);
  const monthlyCount = quotaState.monthlyCount;
  return {
    monthKey: quotaState.monthKey,
    monthlyCount,
    freeMonthlyLimit: cfg.freeMonthlyLimit,
    freeWarnThreshold: cfg.freeWarnThreshold,
    warnThresholdReached: monthlyCount >= cfg.freeWarnThreshold,
    monthlyCapReached: monthlyCount >= cfg.freeMonthlyLimit,
    dayKey: quotaState.dayKey,
    dailyCount: quotaState.dailyCount,
    dailyReplyLimit: cfg.dailyReplyLimit,
    hasMetaConfig: Boolean(
      (env.META_VERIFY_TOKEN || "").trim() &&
        (env.META_APP_SECRET || "").trim() &&
        (env.META_ACCESS_TOKEN || "").trim() &&
        (env.META_PHONE_NUMBER_ID || "").trim()
    ),
  };
}

function timingSafeEqualString(a, b) {
  const strA = String(a || "");
  const strB = String(b || "");
  const len = Math.max(strA.length, strB.length);
  let diff = strA.length ^ strB.length;
  for (let i = 0; i < len; i++) {
    const codeA = i < strA.length ? strA.charCodeAt(i) : 0;
    const codeB = i < strB.length ? strB.charCodeAt(i) : 0;
    diff |= codeA ^ codeB;
  }
  return diff === 0;
}

export async function signMetaWebhookPayload(rawBody, appSecret) {
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey(
    "raw",
    enc.encode(String(appSecret || "")),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sigBuffer = await crypto.subtle.sign("HMAC", key, enc.encode(String(rawBody || "")));
  const hex = Array.from(new Uint8Array(sigBuffer))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
  return `sha256=${hex}`;
}

export async function verifyMetaWebhookSignature(rawBody, signatureHeader, appSecret) {
  const secret = String(appSecret || "").trim();
  const header = String(signatureHeader || "").trim();
  if (!secret || !header.startsWith("sha256=")) {
    return false;
  }
  const expected = await signMetaWebhookPayload(rawBody, secret);
  return timingSafeEqualString(expected, header);
}

export function handleWhatsAppVerifyGet(request, env = {}) {
  const verifyToken = String(env.META_VERIFY_TOKEN || "").trim();
  if (!verifyToken) {
    return new Response("META_VERIFY_TOKEN is not configured", { status: 503 });
  }
  const url = new URL(request.url);
  const mode = url.searchParams.get("hub.mode");
  const token = url.searchParams.get("hub.verify_token");
  const challenge = url.searchParams.get("hub.challenge") || "";

  if (mode === "subscribe" && timingSafeEqualString(token, verifyToken)) {
    return new Response(challenge, {
      status: 200,
      headers: { "Content-Type": "text/plain; charset=utf-8" },
    });
  }
  return new Response("Forbidden", { status: 403 });
}

function jsonReply(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

function extractIncomingTextMessage(payload) {
  const entries = Array.isArray(payload?.entry) ? payload.entry : [];
  for (const entry of entries) {
    const changes = Array.isArray(entry?.changes) ? entry.changes : [];
    for (const change of changes) {
      const value = change?.value;
      if (!value || typeof value !== "object") continue;

      if (Array.isArray(value.messages) && value.messages.length > 0) {
        const msg = value.messages[0];
        const contacts = Array.isArray(value.contacts) ? value.contacts : [];
        const contactName = contacts[0]?.profile?.name || "";
        return {
          kind: "message",
          from: String(msg?.from || "").trim(),
          senderName: String(contactName).trim(),
          type: String(msg?.type || "").trim().toLowerCase(),
          text: String(msg?.text?.body || "").trim(),
          timestampSec: Number.parseInt(String(msg?.timestamp || "0"), 10) || 0,
          phoneNumberId: String(value?.metadata?.phone_number_id || "").trim(),
        };
      }

      if (Array.isArray(value.statuses) && value.statuses.length > 0) {
        return { kind: "status" };
      }
    }
  }
  return { kind: "unknown" };
}

function generateOrderRef() {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const bytes = new Uint8Array(6);
  crypto.getRandomValues(bytes);
  let suffix = "";
  for (let i = 0; i < 6; i++) {
    suffix += alphabet[bytes[i] % alphabet.length];
  }
  return `SK-${suffix}`;
}

export async function handleWhatsAppWebhookPost(request, env = {}, options = {}) {
  const appSecret = String(env.META_APP_SECRET || "").trim();
  const signature = request.headers.get("X-Hub-Signature-256") || "";
  const rawBody = await request.text();

  const signatureOk = await verifyMetaWebhookSignature(rawBody, signature, appSecret);
  if (!signatureOk) {
    return jsonReply({ ok: false, error: "Invalid or missing Meta webhook signature" }, 401);
  }

  let payload;
  try {
    payload = JSON.parse(rawBody);
  } catch {
    return jsonReply({ ok: false, error: "Invalid JSON payload" }, 400);
  }

  const event = extractIncomingTextMessage(payload);
  if (event.kind === "status") {
    return jsonReply({ ok: true, ignored: "status" }, 200);
  }
  if (event.kind !== "message" || !event.from) {
    return jsonReply({ ok: true, ignored: "no_customer_message" }, 200);
  }
  if (event.type !== "text" || !event.text) {
    return jsonReply({ ok: true, ignored: "non_text_message" }, 200);
  }

  const nowMs = options.nowMs ?? Date.now();
  const nowSec = Math.floor(nowMs / 1000);
  rollCountersIfNeeded(nowMs);
  const cfg = getWhatsAppConfig(env);

  // Guardrail 1: Only reply inside Meta's 24h free customer-initiated service window (never paid templates)
  if (event.timestampSec > 0 && nowSec - event.timestampSec > FREE_WINDOW_SECONDS) {
    return jsonReply({
      ok: true,
      replied: false,
      blocked: "outside_24h_free_window",
      monthlyCount: quotaState.monthlyCount,
      freeMonthlyLimit: cfg.freeMonthlyLimit,
    }, 200);
  }

  // Guardrail 2: Monthly free service-conversation cap (default 1,000/month)
  if (quotaState.monthlyCount >= cfg.freeMonthlyLimit) {
    return jsonReply({
      ok: true,
      replied: false,
      blocked: "monthly_free_limit_reached",
      monthlyCount: quotaState.monthlyCount,
      freeMonthlyLimit: cfg.freeMonthlyLimit,
      warnThresholdReached: true,
    }, 200);
  }

  // Guardrail 3: Daily free-tier AI reply cap
  if (quotaState.dailyCount >= cfg.dailyReplyLimit) {
    return jsonReply({
      ok: true,
      replied: false,
      blocked: "daily_free_limit_reached",
      dailyCount: quotaState.dailyCount,
      dailyReplyLimit: cfg.dailyReplyLimit,
    }, 200);
  }

  // Guardrail 4: Per-sender daily cap & cooldown against loops/spam
  const senderToday = quotaState.senderDayCounts.get(event.from) || 0;
  if (senderToday >= cfg.perSenderDailyLimit) {
    return jsonReply({
      ok: true,
      replied: false,
      blocked: "sender_daily_limit_reached",
    }, 200);
  }
  const lastSenderAt = quotaState.senderLastReplyMs.get(event.from) || 0;
  if (lastSenderAt > 0 && nowMs - lastSenderAt < cfg.senderCooldownMs) {
    return jsonReply({
      ok: true,
      replied: false,
      blocked: "sender_cooldown",
    }, 200);
  }

  // Guardrail 5: Do not burn quota if shop catalogue is intentionally disabled/empty
  if (!cfg.catalogueSummary && String(env.WA_REQUIRE_CATALOGUE || "false").toLowerCase() === "true") {
    return jsonReply({
      ok: true,
      replied: false,
      blocked: "empty_catalogue",
    }, 200);
  }

  const emojiRule = cfg.allowedEmojis
    ? `Only use these emojis if needed: ${cfg.allowedEmojis}. Never use any other emoji.`
    : "Do NOT use any emojis at all.";

  const systemPrompt = [
    `You are the warm, friendly WhatsApp assistant for ${cfg.shopName} in Pakistan. Chat naturally like a kind shopkeeper.`,
    cfg.catalogueSummary ? `Catalogue:\n${cfg.catalogueSummary}` : "Help the buyer politely with prices and orders in PKR.",
    `OUTPUT RULES: Keep replies genuinely warm, polite, and concise (1-2 short sentences unless listing items). Never use em-dashes or en-dashes. ${emojiRule} Match the buyer's language (English or Roman Urdu).`,
    'Respond with JSON: {"replyText":"...","orderConfirmed":false,"orderedItemsSummary":"","totalAmountPkr":0}',
  ].join("\n\n");

  const aiResult = await runOpenRouterChain({
    env,
    messages: [
      { role: "system", content: systemPrompt },
      {
        role: "user",
        content: event.senderName ? `${event.senderName}: ${event.text}` : event.text,
      },
    ],
    isVision: false,
    requireJson: true,
    allowPlainTextFallback: true,
    maxTokens: 320,
    temperature: 0.45,
    fetchImpl: options.fetchImpl || fetch,
  });

  if (!aiResult.ok) {
    return jsonReply({
      ok: false,
      replied: false,
      error: sanitizeOutput(aiResult.error || "Free AI reply failed", ""),
    }, 502);
  }

  const parsed = aiResult.parsedJson && typeof aiResult.parsedJson === "object"
    ? aiResult.parsedJson
    : null;
  let replyBody = parsed && typeof parsed.replyText === "string" && parsed.replyText.trim()
    ? parsed.replyText.trim()
    : String(aiResult.rawText || "").trim();

  let orderRef = "";
  const totalPkr = Number(parsed?.totalAmountPkr || 0);
  if (parsed?.orderConfirmed === true && Number.isFinite(totalPkr) && totalPkr > 0) {
    orderRef = generateOrderRef();
    const itemsText = String(parsed.orderedItemsSummary || "Order").trim();
    replyBody = `${replyBody}\n\nOrder Ref: ${orderRef}\nItems: ${itemsText}\nTotal: Rs. ${Math.round(totalPkr)}`;
  }

  const cleanReply = sanitizeOutput(replyBody, cfg.allowedEmojis).slice(0, 1500);

  const phoneNumberId = String(env.META_PHONE_NUMBER_ID || event.phoneNumberId || "").trim();
  const accessToken = String(env.META_ACCESS_TOKEN || "").trim();
  if (!phoneNumberId || !accessToken) {
    return jsonReply({
      ok: false,
      replied: false,
      error: "META_PHONE_NUMBER_ID and META_ACCESS_TOKEN must be configured as Worker secrets.",
    }, 503);
  }

  const fetchImpl = options.fetchImpl || fetch;
  const graphUrl = `https://graph.facebook.com/v21.0/${encodeURIComponent(phoneNumberId)}/messages`;
  const graphPayload = {
    messaging_product: "whatsapp",
    recipient_type: "individual",
    to: event.from,
    type: "text",
    text: {
      preview_url: false,
      body: cleanReply,
    },
  };

  const graphRes = await fetchImpl(graphUrl, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${accessToken}`,
    },
    body: JSON.stringify(graphPayload),
  });

  if (!graphRes.ok) {
    const errText = await graphRes.text().catch(() => "");
    return jsonReply({
      ok: false,
      replied: false,
      error: sanitizeOutput(`WhatsApp Graph API error (${graphRes.status}): ${errText.slice(0, 180)}`, ""),
    }, 502);
  }

  quotaState.monthlyCount += 1;
  quotaState.dailyCount += 1;
  quotaState.senderDayCounts.set(event.from, senderToday + 1);
  quotaState.senderLastReplyMs.set(event.from, nowMs);

  return jsonReply({
    ok: true,
    replied: true,
    modelUsed: aiResult.modelUsed,
    orderRef,
    replyPreview: cleanReply.slice(0, 120),
    monthlyCount: quotaState.monthlyCount,
    freeMonthlyLimit: cfg.freeMonthlyLimit,
    warnThresholdReached: quotaState.monthlyCount >= cfg.freeWarnThreshold,
  }, 200);
}
