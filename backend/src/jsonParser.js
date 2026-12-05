/**
 * Tolerant JSON parser for free LLM models that may wrap JSON in markdown fences,
 * include <think>...</think> blocks, emit trailing commas, or prepend prose.
 */

export function stripReasoningAndFences(rawText) {
  if (typeof rawText !== "string") return "";
  let cleaned = rawText.trim();

  // Remove <think>...</think> reasoning blocks emitted by some reasoning models
  cleaned = cleaned.replace(/<think>[\s\S]*?<\/think>/gi, "").trim();

  // Strip ```json ... ``` or ``` ... ``` fences
  const fenceMatch = cleaned.match(/```(?:json)?\s*([\s\S]*?)```/i);
  if (fenceMatch && fenceMatch[1]) {
    cleaned = fenceMatch[1].trim();
  }
  return cleaned;
}

/**
 * Extracts the first balanced top-level JSON object {...} respecting strings and escapes.
 */
export function extractFirstJsonObject(text) {
  if (typeof text !== "string") return null;
  const start = text.indexOf("{");
  if (start === -1) return null;

  let depth = 0;
  let inString = false;
  let escaped = false;

  for (let i = start; i < text.length; i++) {
    const ch = text[i];
    if (inString) {
      if (escaped) {
        escaped = false;
      } else if (ch === "\\") {
        escaped = true;
      } else if (ch === '"') {
        inString = false;
      }
      continue;
    }

    if (ch === '"') {
      inString = true;
    } else if (ch === "{") {
      depth++;
    } else if (ch === "}") {
      depth--;
      if (depth === 0) {
        return text.slice(start, i + 1);
      }
    }
  }
  return null;
}

/**
 * Repairs common LLM JSON formatting glitches (trailing commas, raw control newlines inside strings, smart quotes).
 */
export function repairCommonJsonErrors(jsonSlice) {
  if (typeof jsonSlice !== "string") return "";
  let s = jsonSlice
    .replace(/^\uFEFF/, "")
    .replace(/[\u201C\u201D]/g, '"')
    .replace(/[\u2018\u2019]/g, "'");

  // Escape literal newlines/tabs inside JSON strings
  let out = "";
  let inString = false;
  let escaped = false;
  for (let i = 0; i < s.length; i++) {
    const ch = s[i];
    if (inString) {
      if (escaped) {
        out += ch;
        escaped = false;
      } else if (ch === "\\") {
        out += ch;
        escaped = true;
      } else if (ch === '"') {
        out += ch;
        inString = false;
      } else if (ch === "\n") {
        out += "\\n";
      } else if (ch === "\r") {
        out += "\\r";
      } else if (ch === "\t") {
        out += "\\t";
      } else {
        out += ch;
      }
    } else {
      if (ch === '"') inString = true;
      out += ch;
    }
  }

  // Remove trailing commas before } or ]
  out = out.replace(/,\s*([}\]])/g, "$1");
  return out;
}

export function parseTolerantJson(rawText) {
  const cleaned = stripReasoningAndFences(rawText);
  if (!cleaned) {
    return { ok: false, parsed: null, error: "Empty reply" };
  }

  // Direct parse attempt
  try {
    const direct = JSON.parse(cleaned);
    if (direct && typeof direct === "object" && !Array.isArray(direct)) {
      return { ok: true, parsed: direct, repaired: false };
    }
  } catch {
    // Continue to extraction & repair
  }

  const candidate = extractFirstJsonObject(cleaned) || cleaned;
  try {
    const extracted = JSON.parse(candidate);
    if (extracted && typeof extracted === "object" && !Array.isArray(extracted)) {
      return { ok: true, parsed: extracted, repaired: false };
    }
  } catch {
    // Continue to repair
  }

  const repaired = repairCommonJsonErrors(candidate);
  try {
    const parsed = JSON.parse(repaired);
    if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
      return { ok: true, parsed, repaired: true };
    }
    return { ok: false, parsed: null, error: "Parsed JSON was not an object" };
  } catch (err) {
    return {
      ok: false,
      parsed: null,
      error: err instanceof Error ? err.message : "Invalid JSON",
    };
  }
}
