// Single configurable source of zero-cost AI model chains, multi-provider fallbacks & runtime limits.
// OpenRouter defaults mirror OpenRouter's live `:free` catalog (plus runtime auto-discovery).
// Additional free-tier providers (Gemini, Groq, Cerebras, Mistral, Custom OpenAI-compatible) are
// automatically activated whenever their respective API keys are set in env.

export const DEFAULT_TEXT_MODELS = [
  "nvidia/nemotron-3.5-lightning:free",
  "google/gemma-4-26b-a4b-it:free",
  "google/gemma-4-31b-it:free",
  "thinkingmachines/inkling-small:free",
  "thinkingmachines/inkling:free",
  "baidu/ernie-5.5-flash-preview:free",
  "cohere/north-mini-code:free",
  "nvidia/nemotron-3-ultra-550b-a55b:free",
  "openrouter/free",
];

export const DEFAULT_VISION_MODELS = [
  "google/gemma-4-26b-a4b-it:free",
  "google/gemma-4-31b-it:free",
  "nvidia/nemotron-3.5-super-vl:free",
  "thinkingmachines/inkling-small:free",
  "thinkingmachines/inkling:free",
  "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
  "particle-ai/particle-1:free",
  "openrouter/free",
];

export const DEFAULT_GEMINI_TEXT_MODELS = [
  "gemini-3.5-flash-lite",
  "gemini-flash-lite-latest",
  "gemini-3.8-flash",
  "gemini-flash-latest",
];

export const DEFAULT_GEMINI_VISION_MODELS = [
  "gemini-3.5-flash-lite",
  "gemini-3.8-flash",
  "gemini-flash-latest",
];

export const DEFAULT_GROQ_TEXT_MODELS = [
  "qwen/qwen3.8-27b",
  "openai/gpt-oss-120b",
  "openai/gpt-oss-20b",
];

export const DEFAULT_GROQ_VISION_MODELS = [];

export const DEFAULT_CEREBRAS_TEXT_MODELS = [
  "llama-3.3-70b",
  "llama3.1-8b",
];

export const DEFAULT_MISTRAL_TEXT_MODELS = [
  "mistral-small-latest",
];

export const DEFAULT_MISTRAL_VISION_MODELS = [
  "pixtral-12b-2409",
];

export const DEFAULT_AI_PROVIDER_ORDER = [
  "groq",
  "openrouter",
  "gemini",
  "cerebras",
  "mistral",
  "custom",
];

export function parseCsvModels(rawEnvValue, fallbackList = []) {
  const source = typeof rawEnvValue === "string" && rawEnvValue.trim().length > 0
    ? rawEnvValue.split(",").map((s) => s.trim()).filter(Boolean)
    : fallbackList;
  return Array.from(new Set(source));
}

export function parseModelChain(rawEnvValue, fallbackList) {
  const source = parseCsvModels(rawEnvValue, fallbackList);

  // Enforce zero-cost guarantee on OpenRouter: only permit `:free` suffix or `openrouter/free`
  const freeOnly = source.filter(
    (id) => id.endsWith(":free") || id === "openrouter/free"
  );
  return freeOnly.length > 0 ? freeOnly : fallbackList;
}

export function parseApiKeyPool(env = {}, baseKeyName, extraKeyNames = []) {
  const rawEntries = [];
  const addRaw = (raw) => {
    if (typeof raw !== "string" && typeof raw !== "number") return;
    const parts = String(raw)
      .split(/[\s,;]+/)
      .map((s) => s.trim())
      .filter(Boolean);
    rawEntries.push(...parts);
  };

  addRaw(env[baseKeyName]);
  for (const extraName of extraKeyNames) {
    addRaw(env[extraName]);
  }
  for (let i = 1; i <= 20; i += 1) {
    addRaw(env[`${baseKeyName}_${i}`]);
    addRaw(env[`${baseKeyName}${i}`]);
  }
  return Array.from(new Set(rawEntries));
}

export function getConfiguredAiProviders(env = {}) {
  const order = parseCsvModels(env.AI_PROVIDER_ORDER, DEFAULT_AI_PROVIDER_ORDER)
    .map((p) => p.toLowerCase());

  const openrouterKeys = parseApiKeyPool(env, "OPENROUTER_API_KEY", ["OPENROUTER_API_KEYS"]);
  const geminiKeys = parseApiKeyPool(env, "GEMINI_API_KEY", ["GEMINI_API_KEYS", "GOOGLE_AI_API_KEY"]);
  const groqKeys = parseApiKeyPool(env, "GROQ_API_KEY", ["GROQ_API_KEYS"]);
  const cerebrasKeys = parseApiKeyPool(env, "CEREBRAS_API_KEY", ["CEREBRAS_API_KEYS"]);
  const mistralKeys = parseApiKeyPool(env, "MISTRAL_API_KEY", ["MISTRAL_API_KEYS"]);
  const customKeys = parseApiKeyPool(env, "AI_CUSTOM_API_KEY", ["AI_CUSTOM_API_KEYS"]);

  const defs = {
    openrouter: {
      name: "openrouter",
      apiKey: openrouterKeys[0] || "",
      apiKeys: openrouterKeys,
      baseUrl: "https://openrouter.ai/api/v1/chat/completions",
      textModels: parseModelChain(env.OPENROUTER_TEXT_MODELS, DEFAULT_TEXT_MODELS),
      visionModels: parseModelChain(env.OPENROUTER_VISION_MODELS, DEFAULT_VISION_MODELS),
      requiresOpenRouterHeaders: true,
    },
    gemini: {
      name: "gemini",
      apiKey: geminiKeys[0] || "",
      apiKeys: geminiKeys,
      baseUrl: "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
      textModels: parseCsvModels(env.GEMINI_TEXT_MODELS, DEFAULT_GEMINI_TEXT_MODELS),
      visionModels: parseCsvModels(env.GEMINI_VISION_MODELS, DEFAULT_GEMINI_VISION_MODELS),
      requiresOpenRouterHeaders: false,
    },
    groq: {
      name: "groq",
      apiKey: groqKeys[0] || "",
      apiKeys: groqKeys,
      baseUrl: "https://api.groq.com/openai/v1/chat/completions",
      textModels: parseCsvModels(env.GROQ_TEXT_MODELS, DEFAULT_GROQ_TEXT_MODELS),
      visionModels: parseCsvModels(env.GROQ_VISION_MODELS, DEFAULT_GROQ_VISION_MODELS),
      requiresOpenRouterHeaders: false,
    },
    cerebras: {
      name: "cerebras",
      apiKey: cerebrasKeys[0] || "",
      apiKeys: cerebrasKeys,
      baseUrl: "https://api.cerebras.ai/v1/chat/completions",
      textModels: parseCsvModels(env.CEREBRAS_TEXT_MODELS, DEFAULT_CEREBRAS_TEXT_MODELS),
      visionModels: [],
      requiresOpenRouterHeaders: false,
    },
    mistral: {
      name: "mistral",
      apiKey: mistralKeys[0] || "",
      apiKeys: mistralKeys,
      baseUrl: "https://api.mistral.ai/v1/chat/completions",
      textModels: parseCsvModels(env.MISTRAL_TEXT_MODELS, DEFAULT_MISTRAL_TEXT_MODELS),
      visionModels: parseCsvModels(env.MISTRAL_VISION_MODELS, DEFAULT_MISTRAL_VISION_MODELS),
      requiresOpenRouterHeaders: false,
    },
    custom: {
      name: "custom",
      apiKey: customKeys[0] || "",
      apiKeys: customKeys,
      baseUrl: String(env.AI_CUSTOM_BASE_URL || "").trim().replace(/\/+$/, ""),
      textModels: parseCsvModels(env.AI_CUSTOM_TEXT_MODELS || env.AI_CUSTOM_MODEL, []),
      visionModels: parseCsvModels(env.AI_CUSTOM_VISION_MODELS, []),
      requiresOpenRouterHeaders: false,
    },
  };

  const active = [];
  for (const key of order) {
    const def = defs[key];
    if (!def || !def.apiKey) continue;
    if (key === "custom" && (!def.baseUrl || def.textModels.length === 0)) continue;
    if (key === "custom" && !def.baseUrl.endsWith("/chat/completions")) {
      def.baseUrl = `${def.baseUrl}/chat/completions`;
    }
    active.push(def);
  }
  return active;
}

export function getAiConfig(env = {}) {
  const timeoutMs = clampInt(env.OPENROUTER_TIMEOUT_MS, 15000, 3000, 55000);
  const rateLimitMax = clampInt(env.RATE_LIMIT_MAX_PER_MIN, 18, 1, 120);
  const rateLimitWindowMs = clampInt(env.RATE_LIMIT_WINDOW_MS, 60000, 5000, 3600000);
  const providers = getConfiguredAiProviders(env);

  return {
    textModels: parseModelChain(env.OPENROUTER_TEXT_MODELS, DEFAULT_TEXT_MODELS),
    visionModels: parseModelChain(env.OPENROUTER_VISION_MODELS, DEFAULT_VISION_MODELS),
    providers,
    timeoutMs,
    rateLimitMax,
    rateLimitWindowMs,
  };
}

export function getWhatsAppConfig(env = {}) {
  const freeMonthlyLimit = clampInt(env.FREE_MONTHLY_LIMIT, 1000, 1, 100000);
  const rawWarn = clampInt(env.FREE_WARN_THRESHOLD, 800, 1, 100000);
  const freeWarnThreshold = Math.min(rawWarn, freeMonthlyLimit);
  const dailyReplyLimit = clampInt(env.WA_DAILY_REPLY_LIMIT, 45, 1, 500);
  const perSenderDailyLimit = clampInt(env.WA_SENDER_DAILY_LIMIT, 10, 1, 100);
  const senderCooldownMs = clampInt(env.WA_SENDER_COOLDOWN_MS, 4000, 0, 60000);

  return {
    freeMonthlyLimit,
    freeWarnThreshold,
    dailyReplyLimit,
    perSenderDailyLimit,
    senderCooldownMs,
    allowedEmojis: String(env.WA_ALLOWED_EMOJIS || "").slice(0, 40),
    shopName: String(env.WA_SHOP_NAME || "SakhiSafe Shop").trim() || "SakhiSafe Shop",
    catalogueSummary: String(env.WA_CATALOGUE_SUMMARY || "").trim(),
  };
}

function clampInt(val, fallback, min, max) {
  const parsed = Number.parseInt(String(val ?? ""), 10);
  if (Number.isNaN(parsed)) return fallback;
  return Math.min(Math.max(parsed, min), max);
}
