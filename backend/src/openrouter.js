import { getAiConfig } from "./config.js";
import { parseTolerantJson, stripReasoningAndFences } from "./jsonParser.js";

const OPENROUTER_MODELS_URL = "https://openrouter.ai/api/v1/models";
const MODEL_COOLDOWN_MS = 120_000;
const MODEL_STICKY_MS = 300_000;
const PROVIDER_QUOTA_COOLDOWN_MS = 600_000;
const OPENROUTER_CATALOG_TTL_MS = 3_600_000;
const MAX_DISCOVERED_OPENROUTER_MODELS = 6;

const modelHealthCache = new Map();
const keyCooldownCache = new Map();
let openRouterCatalogCache = { fetchedAtMs: 0, textModels: [], visionModels: [] };

function shortKeyHash(apiKey = "") {
  const s = String(apiKey || "");
  let hash = 2166136261;
  for (let i = 0; i < s.length; i += 1) {
    hash ^= s.charCodeAt(i);
    hash = Math.imul(hash, 16777619);
  }
  return (hash >>> 0).toString(16).padStart(8, "0");
}

function healthKey(keyFp, model) {
  return `${keyFp}:${model}`;
}

function isKeyQuotaOrAuthExhausted(status, errSnippet) {
  const lowerErr = String(errSnippet || "").toLowerCase();
  return (
    status === 401 ||
    status === 402 ||
    status === 403 ||
    lowerErr.includes("free-models-per-day") ||
    lowerErr.includes("daily limit") ||
    lowerErr.includes("insufficient credits") ||
    lowerErr.includes("quota exceeded") ||
    lowerErr.includes("key limit") ||
    lowerErr.includes("invalid api key")
  );
}

function orderTargetsForAttempt(targets, nowMs) {
  const healthy = [];
  const cooledDown = [];

  for (const target of targets) {
    const keyUntil = keyCooldownCache.get(target.keyFp) || 0;
    const info = modelHealthCache.get(healthKey(target.keyFp, target.model));
    if (keyUntil > nowMs || (info && info.cooldownUntilMs > nowMs)) {
      cooledDown.push(target);
    } else {
      healthy.push(target);
    }
  }

  healthy.sort((a, b) => {
    const ia = modelHealthCache.get(healthKey(a.keyFp, a.model));
    const ib = modelHealthCache.get(healthKey(b.keyFp, b.model));
    const aFresh = ia && ia.lastOkAtMs > nowMs - MODEL_STICKY_MS ? 1 : 0;
    const bFresh = ib && ib.lastOkAtMs > nowMs - MODEL_STICKY_MS ? 1 : 0;
    if (aFresh !== bFresh) return bFresh - aFresh;
    if (aFresh && bFresh) {
      return (ia.avgLatencyMs || 9999) - (ib.avgLatencyMs || 9999);
    }
    return 0;
  });

  return healthy.length > 0 ? [...healthy, ...cooledDown] : targets;
}

function recordModelSuccess(keyFp, model, latencyMs, nowMs) {
  const key = healthKey(keyFp, model);
  const prev = modelHealthCache.get(key);
  const avgLatencyMs = prev?.avgLatencyMs
    ? Math.round(prev.avgLatencyMs * 0.6 + latencyMs * 0.4)
    : latencyMs;
  modelHealthCache.set(key, {
    lastOkAtMs: nowMs,
    cooldownUntilMs: 0,
    avgLatencyMs,
  });
  keyCooldownCache.delete(keyFp);
}

function recordModelFailure(keyFp, model, status, errSnippet, nowMs) {
  if (status === 429 || status >= 400) {
    const key = healthKey(keyFp, model);
    const prev = modelHealthCache.get(key) || {};
    modelHealthCache.set(key, {
      ...prev,
      lastOkAtMs: 0,
      cooldownUntilMs: nowMs + MODEL_COOLDOWN_MS,
    });
  }
  if (isKeyQuotaOrAuthExhausted(status, errSnippet)) {
    keyCooldownCache.set(keyFp, nowMs + PROVIDER_QUOTA_COOLDOWN_MS);
    return true;
  }
  return false;
}

async function discoverOpenRouterFreeModels({ isVision, fetchImpl, nowMs }) {
  if (openRouterCatalogCache.fetchedAtMs > nowMs - OPENROUTER_CATALOG_TTL_MS) {
    return isVision ? openRouterCatalogCache.visionModels : openRouterCatalogCache.textModels;
  }
  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort("timeout"), 3500);
    let res;
    try {
      res = await fetchImpl(OPENROUTER_MODELS_URL, {
        method: "GET",
        signal: controller.signal,
        headers: { Accept: "application/json" },
      });
    } finally {
      clearTimeout(timer);
    }
    if (!res?.ok) return [];
    const payload = await res.json().catch(() => null);
    const rows = Array.isArray(payload?.data) ? payload.data : [];
    const textIds = [];
    const visionIds = [];
    for (const row of rows) {
      const id = String(row?.id || "").trim();
      if (!id || id === "openrouter/free") continue;
      const isZeroCost =
        id.endsWith(":free") &&
        String(row?.pricing?.prompt ?? "0") === "0" &&
        String(row?.pricing?.completion ?? "0") === "0";
      if (!isZeroCost) continue;

      const inputModalities = Array.isArray(row?.architecture?.input_modalities)
        ? row.architecture.input_modalities
        : [];
      const modStr = String(row?.architecture?.modality || "").toLowerCase();
      const supportsImage =
        inputModalities.includes("image") || modStr.includes("image") || modStr.includes("+image");

      if (supportsImage) {
        visionIds.push(id);
      }
      textIds.push(id);
    }
    openRouterCatalogCache = {
      fetchedAtMs: nowMs,
      textModels: textIds,
      visionModels: visionIds,
    };
    return isVision ? visionIds : textIds;
  } catch {
    return [];
  }
}

export function clearAiHealthCacheForTest() {
  modelHealthCache.clear();
  keyCooldownCache.clear();
  openRouterCatalogCache = { fetchedAtMs: 0, textModels: [], visionModels: [] };
}

/**
 * Calls OpenRouter `:free` models and additional configured free-tier AI providers (Gemini, Groq,
 * Cerebras, Mistral, Custom OpenAI-compatible) across an ordered chain, failing back automatically
 * on HTTP errors, 429 rate limits, daily quota exhaustion, timeouts, empty replies, or invalid JSON.
 */
export async function runOpenRouterChain({
  env,
  messages,
  isVision = false,
  requireJson = false,
  allowPlainTextFallback = false,
  temperature = 0.25,
  maxTokens = 700,
  timeoutMs = null,
  totalTimeoutMs = null,
  fetchImpl = fetch,
}) {
  const config = getAiConfig(env);
  const providers = config.providers || [];
  if (providers.length === 0) {
    return {
      ok: false,
      status: 500,
      error: "OPENROUTER_API_KEY secret is not configured on the Worker.",
      modelUsed: null,
      providerUsed: null,
      rawText: "",
      parsedJson: null,
      attempts: [],
      visionUnavailable: isVision,
    };
  }

  const useHealthCache = fetchImpl === fetch && !env.OPENROUTER_DISABLE_MODEL_CACHE;
  const targets = [];
  for (const provider of providers) {
    const modelsList = isVision ? provider.visionModels : provider.textModels;
    const keys =
      Array.isArray(provider.apiKeys) && provider.apiKeys.length > 0
        ? provider.apiKeys
        : provider.apiKey
        ? [provider.apiKey]
        : [];
    for (let keyIdx = 0; keyIdx < keys.length; keyIdx += 1) {
      const apiKey = keys[keyIdx];
      const keyFp = `${provider.name}:${shortKeyHash(apiKey)}`;
      for (const model of modelsList || []) {
        targets.push({ provider, apiKey, keySlot: keyIdx + 1, keyFp, model });
      }
    }
  }

  if (targets.length === 0) {
    return {
      ok: false,
      status: 503,
      error: isVision
        ? "No free vision models are configured right now."
        : "No free text models are configured right now.",
      modelUsed: null,
      providerUsed: null,
      rawText: "",
      parsedJson: null,
      attempts: [],
      visionUnavailable: isVision,
    };
  }

  let orderedTargets = useHealthCache
    ? orderTargetsForAttempt(targets, Date.now())
    : targets;
  const attemptTimeoutMs =
    Number.isFinite(Number(timeoutMs)) && Number(timeoutMs) >= 2000
      ? Math.min(Math.round(Number(timeoutMs)), config.timeoutMs)
      : config.timeoutMs;
  const overallBudgetMs =
    Number.isFinite(Number(totalTimeoutMs)) && Number(totalTimeoutMs) >= 2000
      ? Math.round(Number(totalTimeoutMs))
      : null;
  const overallDeadlineMs = overallBudgetMs ? Date.now() + overallBudgetMs : null;

  const attempts = [];
  const triedKeys = new Set();
  const skippedKeyFps = new Set();
  const keyTimeoutCounts = new Map();
  const keyTransientFailureCounts = new Map();
  const distinctKeyFps = new Set(targets.map((t) => t.keyFp));
  const deadProviderModels = new Set();
  let discoveryAttempted = false;
  let plainTextFallbackCandidate = null;

  for (let idx = 0; idx < orderedTargets.length; idx += 1) {
    const { provider, apiKey, keySlot, keyFp, model } = orderedTargets[idx];
    const targetKey = healthKey(keyFp, model);
    if (
      triedKeys.has(targetKey) ||
      skippedKeyFps.has(keyFp) ||
      deadProviderModels.has(`${provider.name}:${model}`)
    ) {
      continue;
    }
    triedKeys.add(targetKey);

    const remainingBudgetMs = overallDeadlineMs ? overallDeadlineMs - Date.now() : attemptTimeoutMs;
    if (overallDeadlineMs && remainingBudgetMs < 1200) {
      break;
    }
    const perAttemptMs = overallDeadlineMs
      ? Math.max(1200, Math.min(attemptTimeoutMs, remainingBudgetMs))
      : attemptTimeoutMs;
    const startedAt = Date.now();
    try {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort("timeout"), perAttemptMs);
      const headers = {
        Authorization: `Bearer ${apiKey}`,
        "Content-Type": "application/json",
      };
      if (provider.requiresOpenRouterHeaders) {
        headers["HTTP-Referer"] = "https://sakhisafe.app";
        headers["X-Title"] = "SakhiSafe";
      }

      let res;
      try {
        res = await fetchImpl(provider.baseUrl, {
          method: "POST",
          signal: controller.signal,
          headers,
          body: JSON.stringify({
            model,
            messages,
            temperature,
            max_tokens: maxTokens,
          }),
        });
      } finally {
        clearTimeout(timer);
      }

      const latencyMs = Date.now() - startedAt;
      const bodyText = await res.text();

      if (!res.ok) {
        const snippet = extractProviderErrorMessage(bodyText, res.status);
        const exhaustedKey = useHealthCache
          ? recordModelFailure(keyFp, model, res.status, snippet, Date.now())
          : isKeyQuotaOrAuthExhausted(res.status, snippet);
        if (exhaustedKey) {
          skippedKeyFps.add(keyFp);
        } else {
          if (res.status === 404) {
            deadProviderModels.add(`${provider.name}:${model}`);
          } else if (res.status === 429 || res.status >= 500) {
            const failCount = (keyTransientFailureCounts.get(keyFp) || 0) + 1;
            keyTransientFailureCounts.set(keyFp, failCount);
            if (distinctKeyFps.size > 1 && failCount >= 3) {
              skippedKeyFps.add(keyFp);
            }
          }
          if (
            provider.name === "openrouter" &&
            useHealthCache &&
            !discoveryAttempted &&
            !skippedKeyFps.has(keyFp) &&
            (!overallDeadlineMs || overallDeadlineMs - Date.now() > 6000)
          ) {
            discoveryAttempted = true;
            const discovered = await discoverOpenRouterFreeModels({
              isVision,
              fetchImpl,
              nowMs: Date.now(),
            });
            let added = 0;
            for (const extraModel of discovered) {
              if (added >= MAX_DISCOVERED_OPENROUTER_MODELS) break;
              if (!triedKeys.has(healthKey(keyFp, extraModel))) {
                orderedTargets.push({ provider, apiKey, keySlot, keyFp, model: extraModel });
                added += 1;
              }
            }
          }
        }
        attempts.push({
          provider: provider.name,
          keySlot,
          model,
          status: res.status,
          error: `HTTP ${res.status}: ${snippet}`,
          latencyMs,
        });
        continue;
      }

      let data;
      try {
        data = JSON.parse(bodyText);
      } catch {
        if (useHealthCache) recordModelFailure(keyFp, model, 502, "malformed json", Date.now());
        attempts.push({
          provider: provider.name,
          keySlot,
          model,
          status: res.status,
          error: "AI provider returned malformed JSON envelope",
          latencyMs,
        });
        continue;
      }

      if (data?.error) {
        const errMsg = data.error.message || JSON.stringify(data.error);
        const errStatus = Number(data.error.code || 502);
        const exhaustedKey = useHealthCache
          ? recordModelFailure(keyFp, model, errStatus, errMsg, Date.now())
          : isKeyQuotaOrAuthExhausted(errStatus, errMsg);
        if (exhaustedKey) skippedKeyFps.add(keyFp);
        attempts.push({
          provider: provider.name,
          keySlot,
          model,
          status: errStatus,
          error: `Provider error: ${String(errMsg).slice(0, 220)}`,
          latencyMs,
        });
        continue;
      }

      const rawContent = extractAssistantText(data);
      const cleanedText = stripReasoningAndFences(rawContent).trim();
      if (!cleanedText) {
        if (useHealthCache) recordModelFailure(keyFp, model, 502, "empty reply", Date.now());
        attempts.push({
          provider: provider.name,
          keySlot,
          model,
          status: res.status,
          error: "Empty assistant reply",
          latencyMs,
        });
        continue;
      }

      if (requireJson) {
        const jsonResult = parseTolerantJson(rawContent);
        if (jsonResult.ok && jsonResult.parsed) {
          if (useHealthCache) recordModelSuccess(keyFp, model, latencyMs, Date.now());
          attempts.push({ provider: provider.name, keySlot, model, status: 200, error: null, latencyMs });
          return {
            ok: true,
            status: 200,
            providerUsed: provider.name,
            keySlot,
            modelUsed: model,
            rawText: cleanedText,
            parsedJson: jsonResult.parsed,
            repairedJson: jsonResult.repaired,
            textFallback: false,
            attempts,
            visionUnavailable: false,
          };
        }

        if (allowPlainTextFallback && !plainTextFallbackCandidate) {
          plainTextFallbackCandidate = {
            provider: provider.name,
            keySlot,
            model,
            rawText: cleanedText,
            parseError: jsonResult.error,
          };
        }
        attempts.push({
          provider: provider.name,
          keySlot,
          model,
          status: res.status,
          error: `Invalid JSON output (${jsonResult.error})`,
          latencyMs,
        });
        continue;
      }

      if (useHealthCache) recordModelSuccess(keyFp, model, latencyMs, Date.now());
      attempts.push({ provider: provider.name, keySlot, model, status: 200, error: null, latencyMs });
      return {
        ok: true,
        status: 200,
        providerUsed: provider.name,
        keySlot,
        modelUsed: model,
        rawText: cleanedText,
        parsedJson: null,
        textFallback: false,
        attempts,
        visionUnavailable: false,
      };
    } catch (err) {
      const latencyMs = Date.now() - startedAt;
      const isTimeout =
        err?.name === "AbortError" ||
        String(err).toLowerCase().includes("timeout");
      const status = isTimeout ? 504 : 502;
      if (useHealthCache) recordModelFailure(keyFp, model, status, "timeout_or_net", Date.now());
      if (distinctKeyFps.size > 1) {
        const tCount = (keyTimeoutCounts.get(keyFp) || 0) + (isTimeout ? 1 : 0);
        keyTimeoutCounts.set(keyFp, tCount);
        const failCount = (keyTransientFailureCounts.get(keyFp) || 0) + 1;
        keyTransientFailureCounts.set(keyFp, failCount);
        if (tCount >= 2 || failCount >= 3) {
          skippedKeyFps.add(keyFp);
        }
      }
      attempts.push({
        provider: provider.name,
        keySlot,
        model,
        status,
        error: isTimeout
          ? `Timed out after ${perAttemptMs}ms`
          : (err instanceof Error ? err.message : String(err)).slice(0, 220),
        latencyMs,
      });
    }
  }

  // If a chat model produced a readable non-JSON reply and all models failed strict JSON,
  // fall back to treating the reply as plain text rather than failing silently.
  if (allowPlainTextFallback && plainTextFallbackCandidate) {
    return {
      ok: true,
      status: 200,
      providerUsed: plainTextFallbackCandidate.provider,
      modelUsed: plainTextFallbackCandidate.model,
      rawText: plainTextFallbackCandidate.rawText,
      parsedJson: null,
      textFallback: true,
      attempts,
      visionUnavailable: false,
    };
  }

  const lastAttempt = attempts[attempts.length - 1];
  const summary = attempts
    .map((a) => `${a.model} -> ${a.error}`)
    .join(" | ");

  return {
    ok: false,
    status: lastAttempt?.status || 503,
    error: isVision
      ? `No free vision model could process this image right now (${summary}). You can verify using SMS text instead.`
      : `All free AI models failed (${summary}).`,
    providerUsed: null,
    modelUsed: null,
    rawText: "",
    parsedJson: null,
    attempts,
    visionUnavailable: isVision,
  };
}

function extractAssistantText(data) {
  const msg = data?.choices?.[0]?.message;
  if (!msg) return "";
  if (typeof msg.content === "string") return msg.content;
  if (Array.isArray(msg.content)) {
    return msg.content
      .map((part) => (typeof part === "string" ? part : part?.text || ""))
      .join("\n");
  }
  return "";
}

function extractProviderErrorMessage(bodyText, status) {
  try {
    const parsed = JSON.parse(bodyText);
    const msg = parsed?.error?.message || parsed?.message || parsed?.error;
    if (msg) return String(msg).slice(0, 220);
  } catch {
    // Non-JSON error body
  }
  const clean = String(bodyText || "").replace(/\s+/g, " ").trim();
  return clean ? clean.slice(0, 180) : `Status ${status}`;
}
