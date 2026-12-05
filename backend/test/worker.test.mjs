import { test } from "node:test";
import assert from "node:assert/strict";
import { parseTolerantJson } from "../src/jsonParser.js";
import { clearAiHealthCacheForTest, runOpenRouterChain } from "../src/openrouter.js";
import { checkInMemoryRateLimit, resetRateLimitForTest } from "../src/rateLimit.js";
import { verifyFirebaseIdToken, authenticateRequest, clearJwkCacheForTest } from "../src/firebaseAuth.js";
import { parseModelChain, DEFAULT_TEXT_MODELS } from "../src/config.js";
import { handleRequest, handleScheduled } from "../src/index.js";

test("parseTolerantJson handles code fences, <think>, trailing commas, and leading prose", () => {
  const messy = `
  <think>Calculating Rs. 3500 total...</think>
  Sure, here is the response:
  \`\`\`json
  {
    "replyText": "Assalam-o-Alaikum! Total is Rs. 3,500.",
    "orderConfirmed": true,
    "totalAmountPkr": 3500,
  }
  \`\`\`
  `;
  const res = parseTolerantJson(messy);
  assert.equal(res.ok, true);
  assert.equal(res.parsed.orderConfirmed, true);
  assert.equal(res.parsed.totalAmountPkr, 3500);
});

test("parseTolerantJson rejects pure prose gracefully", () => {
  const res = parseTolerantJson("Assalam-o-Alaikum! We have pink suits for Rs. 3,500.");
  assert.equal(res.ok, false);
  assert.equal(res.parsed, null);
});

test("parseModelChain strictly keeps :free models", () => {
  const chain = parseModelChain("openai/gpt-4o,google/gemma-4-26b-a4b-it:free,openrouter/free", DEFAULT_TEXT_MODELS);
  assert.deepEqual(chain, ["google/gemma-4-26b-a4b-it:free", "openrouter/free"]);
});

test("runOpenRouterChain fails over on 429 and empty reply to third model", async () => {
  let callIndex = 0;
  const mockFetch = async () => {
    callIndex++;
    if (callIndex === 1) {
      return new Response(JSON.stringify({ error: { message: "Rate limited upstream" } }), { status: 429 });
    }
    if (callIndex === 2) {
      return new Response(JSON.stringify({ choices: [{ message: { content: "   " } }] }), { status: 200 });
    }
    return new Response(
      JSON.stringify({
        choices: [
          {
            message: {
              content: '```json\n{"replyText":"Yes, Pink Suit is Rs. 3,500.","orderConfirmed":false}\n```',
            },
          },
        ],
      }),
      { status: 200 }
    );
  };

  const result = await runOpenRouterChain({
    env: {
      OPENROUTER_API_KEY: "test-key",
      OPENROUTER_TEXT_MODELS: "model/one:free,model/two:free,model/three:free",
    },
    messages: [{ role: "user", content: "price?" }],
    requireJson: true,
    allowPlainTextFallback: true,
    fetchImpl: mockFetch,
  });

  assert.equal(result.ok, true);
  assert.equal(result.modelUsed, "model/three:free");
  assert.equal(result.parsedJson.replyText, "Yes, Pink Suit is Rs. 3,500.");
  assert.equal(result.attempts.length, 3);
  assert.equal(result.attempts[0].status, 429);
});

test("runOpenRouterChain falls back to plain text on chat when JSON parsing fails", async () => {
  const mockFetch = async () =>
    new Response(
      JSON.stringify({
        choices: [{ message: { content: "Assalam-o-Alaikum! Pink suit Rs. 3,500 ka hai." } }],
      }),
      { status: 200 }
    );

  const result = await runOpenRouterChain({
    env: {
      OPENROUTER_API_KEY: "test-key",
      OPENROUTER_TEXT_MODELS: "model/one:free",
    },
    messages: [{ role: "user", content: "hi" }],
    requireJson: true,
    allowPlainTextFallback: true,
    fetchImpl: mockFetch,
  });

  assert.equal(result.ok, true);
  assert.equal(result.textFallback, true);
  assert.equal(result.parsedJson, null);
  assert.match(result.rawText, /Pink suit Rs\. 3,500/);
});

test("runOpenRouterChain reports visionUnavailable when all vision models fail", async () => {
  const mockFetch = async () => new Response("Service busy", { status: 503 });

  const result = await runOpenRouterChain({
    env: {
      OPENROUTER_API_KEY: "test-key",
      OPENROUTER_VISION_MODELS: "vision/one:free,vision/two:free",
    },
    messages: [{ role: "user", content: "check" }],
    isVision: true,
    requireJson: true,
    fetchImpl: mockFetch,
  });

  assert.equal(result.ok, false);
  assert.equal(result.visionUnavailable, true);
  assert.match(result.error, /SMS text instead/i);
});

test("runOpenRouterChain fails over on 404/400 dead models cleanly", async () => {
  let calls = 0;
  const mockFetch = async () => {
    calls++;
    if (calls === 1) {
      return new Response(JSON.stringify({ error: { message: "Model not found" } }), { status: 404 });
    }
    return new Response(
      JSON.stringify({ choices: [{ message: { content: "Assalam-o-Alaikum! Available now." } }] }),
      { status: 200 }
    );
  };

  const result = await runOpenRouterChain({
    env: {
      OPENROUTER_API_KEY: "test-key",
      OPENROUTER_TEXT_MODELS: "dead/model:free,alive/model:free",
    },
    messages: [{ role: "user", content: "hi" }],
    fetchImpl: mockFetch,
  });

  assert.equal(result.ok, true);
  assert.equal(result.modelUsed, "alive/model:free");
  assert.equal(result.attempts[0].status, 404);
});

test("verifyFirebaseIdToken validates real RS256 JWT signature and claims", async () => {
  clearJwkCacheForTest();
  const keyPair = await crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256",
    },
    true,
    ["sign", "verify"]
  );
  const publicJwk = await crypto.subtle.exportKey("jwk", keyPair.publicKey);
  publicJwk.kid = "test-kid-1";
  publicJwk.use = "sig";
  publicJwk.alg = "RS256";

  const now = Math.floor(Date.now() / 1000);
  const b64u = (obj) =>
    Buffer.from(JSON.stringify(obj)).toString("base64url");
  const header = b64u({ alg: "RS256", kid: "test-kid-1", typ: "JWT" });
  const payload = b64u({
    aud: "sakhisafe-test",
    iss: "https://securetoken.google.com/sakhisafe-test",
    sub: "user_ayesha_1",
    email: "ayesha@example.com",
    iat: now - 10,
    exp: now + 3600,
  });
  const signingInput = new TextEncoder().encode(`${header}.${payload}`);
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", keyPair.privateKey, signingInput);
  const token = `${header}.${payload}.${Buffer.from(sig).toString("base64url")}`;

  const verified = await verifyFirebaseIdToken(token, "sakhisafe-test", {
    jwks: [publicJwk],
    nowSec: now,
  });
  assert.equal(verified.uid, "user_ayesha_1");
  assert.equal(verified.email, "ayesha@example.com");

  await assert.rejects(
    verifyFirebaseIdToken(token, "wrong-project", { jwks: [publicJwk], nowSec: now }),
    /audience mismatch/i
  );
});

test("DEV_ALLOW_UNAUTH_LOCAL only permits localhost/10.0.2.2, rejects production hosts", async () => {
  const localReq = new Request("http://10.0.2.2:8787/ai", { method: "POST" });
  const prodReq = new Request("https://sakhisafe-worker.example.workers.dev/ai", { method: "POST" });

  const localAuth = await authenticateRequest(localReq, { DEV_ALLOW_UNAUTH_LOCAL: "true" });
  assert.equal(localAuth.authMode, "dev_unauth_local");

  await assert.rejects(
    authenticateRequest(prodReq, { DEV_ALLOW_UNAUTH_LOCAL: "true" }),
    /Unauthorized/i
  );
});

test("Rate limiter enforces per-user limit and returns 429 on POST /ai", async () => {
  resetRateLimitForTest();
  const r1 = checkInMemoryRateLimit("u1", 2, 60_000, 1000);
  const r2 = checkInMemoryRateLimit("u1", 2, 60_000, 2000);
  const r3 = checkInMemoryRateLimit("u1", 2, 60_000, 3000);
  assert.equal(r1.allowed, true);
  assert.equal(r2.allowed, true);
  assert.equal(r3.allowed, false);

  resetRateLimitForTest();
  const env = {
    DEV_ALLOW_UNAUTH_LOCAL: "true",
    RATE_LIMIT_MAX_PER_MIN: "1",
    OPENROUTER_API_KEY: "test-key",
    OPENROUTER_TEXT_MODELS: "model/one:free",
  };
  const mockFetch = async () =>
    new Response(
      JSON.stringify({ choices: [{ message: { content: '{"status":"ok"}' } }] }),
      { status: 200 }
    );

  const req1 = new Request("http://127.0.0.1:8787/ai", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Dev-User-Id": "u-test" },
    body: JSON.stringify({ task: "ping" }),
  });
  const res1 = await handleRequest(req1, env, { fetchImpl: mockFetch });
  assert.equal(res1.status, 200);

  const req2 = new Request("http://127.0.0.1:8787/ai", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Dev-User-Id": "u-test" },
    body: JSON.stringify({ task: "ping" }),
  });
  const res2 = await handleRequest(req2, env, { fetchImpl: mockFetch });
  assert.equal(res2.status, 429);
});

test("handleScheduled skips when bridge URL or cron secret is missing, and posts with X-Cron-Secret when configured", async () => {
  const skipped = await handleScheduled({ scheduledTime: 1000 }, {});
  assert.equal(skipped.skipped, true);

  let calledUrl = "";
  let calledMethod = "";
  let calledSecret = "";
  const res = await handleScheduled(
    { scheduledTime: 1700000000000 },
    {
      WHATSAPP_BRIDGE_URL: "https://bridge.example.com/",
      BRIDGE_CRON_SECRET: "cron-secret-xyz",
    },
    {
      fetchImpl: async (url, init) => {
        calledUrl = url;
        calledMethod = init.method;
        calledSecret = init.headers["X-Cron-Secret"];
        return new Response(JSON.stringify({ ok: true, reaped: 1 }), { status: 200 });
      },
    }
  );
  assert.equal(res.skipped, false);
  assert.equal(res.ok, true);
  assert.equal(calledUrl, "https://bridge.example.com/internal/reap-stale");
  assert.equal(calledMethod, "POST");
  assert.equal(calledSecret, "cron-secret-xyz");
  assert.equal(res.payload.reaped, 1);
});

test("runOpenRouterChain fails over from exhausted OpenRouter to Gemini/Groq and reports configured providers on /health", async () => {
  clearAiHealthCacheForTest();
  const calls = [];
  const mockFetch = async (url, init) => {
    const parsed = JSON.parse(init.body);
    calls.push({ url, model: parsed.model });
    if (url.includes("openrouter.ai")) {
      return new Response(JSON.stringify({ error: { message: "Daily free-models-per-day quota exceeded" } }), {
        status: 402,
      });
    }
    if (url.includes("generativelanguage.googleapis.com")) {
      return new Response("Gemini rate limited", { status: 429 });
    }
    return new Response(
      JSON.stringify({
        choices: [{ message: { content: '{"replyText":"Salam from Groq!","orderConfirmed":false}' } }],
      }),
      { status: 200 }
    );
  };

  const env = {
    AI_PROVIDER_ORDER: "openrouter,gemini,groq",
    OPENROUTER_API_KEY: "or-test-key",
    OPENROUTER_TEXT_MODELS: "or/one:free,or/two:free",
    GEMINI_API_KEY: "gem-test-key",
    GEMINI_TEXT_MODELS: "gemini-3.5-flash-lite",
    GROQ_API_KEY: "groq-test-key",
    GROQ_TEXT_MODELS: "qwen/qwen3.8-27b",
  };

  const result = await runOpenRouterChain({
    env,
    messages: [{ role: "user", content: "price?" }],
    requireJson: true,
    fetchImpl: mockFetch,
  });

  assert.equal(result.ok, true);
  assert.equal(result.providerUsed, "groq");
  assert.equal(result.modelUsed, "qwen/qwen3.8-27b");
  assert.equal(result.parsedJson.replyText, "Salam from Groq!");

  const healthRes = await handleRequest(new Request("http://127.0.0.1:8787/health"), env);
  assert.equal(healthRes.status, 200);
  const healthJson = await healthRes.json();
  assert.equal(healthJson.hasAnyAiProvider, true);
  assert.deepEqual(
    healthJson.configuredProviders.map((p) => p.name),
    ["openrouter", "gemini", "groq"]
  );
});

test("default AI provider order prioritizes Groq Qwen first and fails over to OpenRouter/Gemini", async () => {
  clearAiHealthCacheForTest();
  const attempted = [];
  const mockFetch = async (_url, init) => {
    const body = JSON.parse(init.body);
    attempted.push(body.model);
    if (body.model === "qwen/qwen3.8-27b") {
      return new Response(
        JSON.stringify({
          choices: [{ message: { content: '{"replyText":"Salam from Groq Qwen!","orderConfirmed":false}' } }],
        }),
        { status: 200 }
      );
    }
    return new Response("unexpected model", { status: 500 });
  };

  const env = {
    OPENROUTER_API_KEY: "or-test-key",
    GEMINI_API_KEY: "gem-test-key",
    GROQ_API_KEY: "groq-test-key",
  };

  const result = await runOpenRouterChain({
    env,
    messages: [{ role: "user", content: "hi" }],
    requireJson: true,
    fetchImpl: mockFetch,
  });

  assert.equal(result.ok, true);
  assert.equal(result.providerUsed, "groq");
  assert.equal(result.modelUsed, "qwen/qwen3.8-27b");
  assert.deepEqual(attempted, ["qwen/qwen3.8-27b"]);

  const healthRes = await handleRequest(new Request("http://127.0.0.1:8787/health"), env);
  const healthJson = await healthRes.json();
  assert.deepEqual(
    healthJson.configuredProviders.map((p) => p.name),
    ["groq", "openrouter", "gemini"]
  );
  assert.equal(healthJson.configuredProviders[0].textModels[0], "qwen/qwen3.8-27b");
});

test("runOpenRouterChain rotates across multiple OpenRouter API keys when a key hits free-models-per-day", async () => {
  clearAiHealthCacheForTest();
  const attempted = [];
  const mockFetch = async (_url, init) => {
    const auth = init.headers.Authorization;
    const body = JSON.parse(init.body);
    attempted.push({ auth, model: body.model });
    if (auth === "Bearer sk-or-key-1") {
      return new Response(
        JSON.stringify({
          error: {
            message:
              "Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day",
          },
        }),
        { status: 429 }
      );
    }
    if (auth === "Bearer sk-or-key-2") {
      return new Response("Invalid API key", { status: 401 });
    }
    return new Response(
      JSON.stringify({
        choices: [{ message: { content: '{"replyText":"Salam from key 3!","orderConfirmed":false}' } }],
      }),
      { status: 200 }
    );
  };

  const env = {
    OPENROUTER_API_KEY: "sk-or-key-1, sk-or-key-2",
    OPENROUTER_API_KEYS: "sk-or-key-2, sk-or-key-3",
    OPENROUTER_API_KEY_4: "sk-or-key-1",
    OPENROUTER_TEXT_MODELS: "or/one:free,or/two:free,or/three:free",
  };

  const result = await runOpenRouterChain({
    env,
    messages: [{ role: "user", content: "hi" }],
    requireJson: true,
    fetchImpl: mockFetch,
  });

  assert.equal(result.ok, true);
  assert.equal(result.providerUsed, "openrouter");
  assert.equal(result.keySlot, 3);
  assert.equal(result.modelUsed, "or/one:free");
  assert.equal(result.parsedJson.replyText, "Salam from key 3!");
  // Exhausted/invalid keys skip remaining models immediately instead of retrying or/two:free and or/three:free
  assert.deepEqual(attempted, [
    { auth: "Bearer sk-or-key-1", model: "or/one:free" },
    { auth: "Bearer sk-or-key-2", model: "or/one:free" },
    { auth: "Bearer sk-or-key-3", model: "or/one:free" },
  ]);

  const healthRes = await handleRequest(
    new Request("http://127.0.0.1:8787/health"),
    { OPENROUTER_API_KEY_1: "k1", OPENROUTER_API_KEY2: "k2", OPENROUTER_API_KEY3: "k3" }
  );
  const healthJson = await healthRes.json();
  assert.equal(healthJson.hasOpenRouterKey, true);
  assert.equal(healthJson.configuredProviders[0].keyCount, 3);
});

