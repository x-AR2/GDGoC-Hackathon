import { authenticateRequest } from "./firebaseAuth.js";
import { runOpenRouterChain } from "./openrouter.js";
import { checkInMemoryRateLimit } from "./rateLimit.js";
import { getAiConfig } from "./config.js";
import { sanitizeJsonStrings, sanitizeOutput } from "./sanitizer.js";
import {
  getWhatsAppGuardrailStatus,
  handleWhatsAppVerifyGet,
  handleWhatsAppWebhookPost,
} from "./whatsappWebhook.js";

function jsonResponse(body, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      ...extraHeaders,
    },
  });
}

export async function handleRequest(request, env, options = {}) {
  const url = new URL(request.url);

  if (request.method === "GET" && (url.pathname === "/health" || url.pathname === "/")) {
    const cfg = getAiConfig(env);
    return jsonResponse({
      ok: true,
      service: "sakhisafe-worker",
      textModels: cfg.textModels,
      visionModels: cfg.visionModels,
      configuredProviders: (cfg.providers || []).map((p) => ({
        name: p.name,
        keyCount: (p.apiKeys || (p.apiKey ? [p.apiKey] : [])).length,
        textModels: p.textModels,
        visionModels: p.visionModels,
      })),
      hasOpenRouterKey: (cfg.providers || []).some((p) => p.name === "openrouter"),
      hasAnyAiProvider: (cfg.providers || []).length > 0,
      whatsappGuardrails: getWhatsAppGuardrailStatus(env, options.nowMs),
    });
  }

  if (request.method === "GET" && url.pathname === "/whatsapp-webhook") {
    return handleWhatsAppVerifyGet(request, env);
  }

  if (request.method === "POST" && url.pathname === "/whatsapp-webhook") {
    return handleWhatsAppWebhookPost(request, env, options);
  }

  if (request.method === "POST" && url.pathname === "/ai") {
    return handleAiPost(request, env, options);
  }

  return jsonResponse({ ok: false, error: "Not found" }, 404);
}

async function handleAiPost(request, env, options = {}) {
  let authUser;
  try {
    authUser = await authenticateRequest(request, env, options);
  } catch (err) {
    return jsonResponse(
      {
        ok: false,
        error: sanitizeOutput(err instanceof Error ? err.message : "Unauthorized", ""),
      },
      401
    );
  }

  const cfg = getAiConfig(env);
  const rate = checkInMemoryRateLimit(authUser.uid, cfg.rateLimitMax, cfg.rateLimitWindowMs);
  if (!rate.allowed) {
    return jsonResponse(
      {
        ok: false,
        error: `Rate limit reached (${cfg.rateLimitMax} requests/minute). Wait ${rate.retryAfterSec}s and try again.`,
        retryAfterSec: rate.retryAfterSec,
      },
      429,
      { "Retry-After": String(rate.retryAfterSec) }
    );
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return jsonResponse({ ok: false, error: "Request body must be valid JSON" }, 400);
  }

  const task = String(body?.task || "chat").trim().toLowerCase();
  const allowedEmojis = String(body?.allowedEmojis || "").slice(0, 40);
  const out = await executeAiTask({
    body: { ...body, task, allowedEmojis },
    authMode: authUser.authMode,
    env,
    fetchImpl: options.fetchImpl || fetch,
  });
  return jsonResponse(out.payload, out.statusCode);
}

/**
 * Shared AI task runner used by both the Cloudflare Worker (/ai) and the linked WhatsApp Bridge (/ai).
 */
export async function executeAiTask({
  body,
  authMode = "firebase_id_token",
  env,
  fetchImpl = fetch,
  aiRunner = runOpenRouterChain,
}) {
  const task = String(body?.task || "chat").trim().toLowerCase();
  const allowedEmojis = String(body?.allowedEmojis || "").slice(0, 40);

  if (task === "ping") {
    const res = await aiRunner({
      env,
      messages: [
        {
          role: "system",
          content: "Reply strictly with JSON: {\"status\":\"ok\"}. Never use em-dashes or emojis.",
        },
        {
          role: "user",
          content: "Connection test. Respond with {\"status\":\"ok\"}.",
        },
      ],
      isVision: false,
      requireJson: true,
      allowPlainTextFallback: true,
      maxTokens: 120,
      temperature: 0,
      timeoutMs: 7000,
      fetchImpl,
    });

    return {
      statusCode: res.ok ? 200 : res.status || 502,
      payload: {
        ok: res.ok,
        task: "ping",
        authMode,
        modelUsed: res.modelUsed,
        rawText: sanitizeOutput(res.rawText, ""),
        parsedJson: sanitizeJsonStrings(res.parsedJson, ""),
        error: res.error ? sanitizeOutput(res.error, "") : null,
        attempts: res.attempts,
      },
    };
  }

  if (task === "verify_receipt") {
    const imageBase64 = String(body?.imageBase64 || "").trim();
    const mimeType = String(body?.mimeType || "image/jpeg").trim();
    const prompt = String(body?.prompt || "").trim();

    if (!imageBase64 || !prompt) {
      return { statusCode: 400, payload: { ok: false, error: "imageBase64 and prompt are required" } };
    }
    if (imageBase64.length > 6_000_000) {
      return { statusCode: 413, payload: { ok: false, error: "Image payload is too large (max ~4.5 MB)" } };
    }

    const res = await aiRunner({
      env,
      messages: [
        {
          role: "user",
          content: [
            { type: "text", text: prompt },
            {
              type: "image_url",
              image_url: { url: `data:${mimeType};base64,${imageBase64}` },
            },
          ],
        },
      ],
      isVision: true,
      requireJson: true,
      allowPlainTextFallback: false,
      maxTokens: 800,
      temperature: 0.1,
      fetchImpl,
    });

    return {
      statusCode: res.ok ? 200 : res.status || 502,
      payload: {
        ok: res.ok,
        task,
        authMode,
        modelUsed: res.modelUsed,
        rawText: sanitizeOutput(res.rawText, ""),
        parsedJson: sanitizeJsonStrings(res.parsedJson, ""),
        visionUnavailable: Boolean(res.visionUnavailable),
        error: res.error ? sanitizeOutput(res.error, "") : null,
        attempts: res.attempts,
      },
    };
  }

  if (task === "verify_sms") {
    const prompt = String(body?.prompt || "").trim();
    if (!prompt) {
      return { statusCode: 400, payload: { ok: false, error: "prompt is required" } };
    }

    const res = await aiRunner({
      env,
      messages: [{ role: "user", content: prompt }],
      isVision: false,
      requireJson: true,
      allowPlainTextFallback: false,
      maxTokens: 700,
      temperature: 0.1,
      fetchImpl,
    });

    return {
      statusCode: res.ok ? 200 : res.status || 502,
      payload: {
        ok: res.ok,
        task,
        authMode,
        modelUsed: res.modelUsed,
        rawText: sanitizeOutput(res.rawText, ""),
        parsedJson: sanitizeJsonStrings(res.parsedJson, ""),
        error: res.error ? sanitizeOutput(res.error, "") : null,
        attempts: res.attempts,
      },
    };
  }

  if (task === "chat") {
    const systemPrompt = String(body?.systemPrompt || "").trim();
    const rawMessages = Array.isArray(body?.messages) ? body.messages : [];
    const emojiRule = allowedEmojis
      ? `OUTPUT STYLE: Be warm, friendly, and concise (1-2 short sentences unless listing items). Match the customer's language. Never use em-dashes or en-dashes. Only use these allowed emojis if helpful: ${allowedEmojis}. Never use any other emoji.`
      : "OUTPUT STYLE: Be warm, friendly, and concise (1-2 short sentences unless listing items). Match the customer's language. Never use em-dashes or en-dashes. Do NOT use any emojis at all.";
    const messages = [];
    messages.push({
      role: "system",
      content: systemPrompt ? `${systemPrompt}\n\n${emojiRule}` : emojiRule,
    });
    for (const m of rawMessages.slice(-14)) {
      const role = m?.role === "assistant" || m?.role === "model" ? "assistant" : "user";
      const content = String(m?.content || "").trim();
      if (content) {
        messages.push({ role, content: content.slice(0, 4000) });
      }
    }
    if (messages.length <= 1) {
      return { statusCode: 400, payload: { ok: false, error: "At least one message is required" } };
    }

    const res = await aiRunner({
      env,
      messages,
      isVision: false,
      requireJson: true,
      allowPlainTextFallback: true,
      maxTokens: 450,
      temperature: 0.45,
      timeoutMs: 9500,
      fetchImpl,
    });

    return {
      statusCode: res.ok ? 200 : res.status || 502,
      payload: {
        ok: res.ok,
        task,
        authMode,
        modelUsed: res.modelUsed,
        rawText: sanitizeOutput(res.rawText, allowedEmojis),
        parsedJson: sanitizeJsonStrings(res.parsedJson, allowedEmojis),
        textFallback: Boolean(res.textFallback),
        error: res.error ? sanitizeOutput(res.error, "") : null,
        attempts: res.attempts,
      },
    };
  }

  return { statusCode: 400, payload: { ok: false, error: `Unknown task: ${sanitizeOutput(task, "")}` } };
}

export async function handleScheduled(event, env, options = {}) {
  const bridgeUrl = String(env?.WHATSAPP_BRIDGE_URL || "").trim().replace(/\/+$/, "");
  const cronSecret = String(env?.BRIDGE_CRON_SECRET || "").trim();
  if (!bridgeUrl || !cronSecret) {
    return { skipped: true, reason: "missing_bridge_url_or_cron_secret" };
  }
  const fetchImpl = options.fetchImpl || fetch;
  const res = await fetchImpl(`${bridgeUrl}/internal/reap-stale`, {
    method: "POST",
    headers: {
      "X-Cron-Secret": cronSecret,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ scheduledTime: event?.scheduledTime || Date.now() }),
  });
  const payload = await res.json().catch(() => ({}));
  return { skipped: false, status: res.status, ok: res.ok, payload };
}

export default {
  fetch: (request, env, ctx) => handleRequest(request, env, { ctx }),
  scheduled: (event, env, ctx) => {
    const p = handleScheduled(event, env, { ctx });
    if (typeof ctx?.waitUntil === "function") {
      ctx.waitUntil(p);
    }
    return p;
  },
};
