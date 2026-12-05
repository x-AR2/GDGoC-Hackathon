const EMOJI_BASE_REGEX = /[\p{Extended_Pictographic}\p{Regional_Indicator}]/u;
const ZWJ = "\u200D";
const KEYCAP = "\u20E3";
const VS16 = "\uFE0F";
const VS15 = "\uFE0E";
const EMOJI_MODIFIER_REGEX = /\p{Emoji_Modifier}/u;
const graphemeSegmenter =
  typeof Intl !== "undefined" && typeof Intl.Segmenter === "function"
    ? new Intl.Segmenter("en", { granularity: "grapheme" })
    : null;

export function segmentGraphemes(text) {
  if (!text) return [];
  if (graphemeSegmenter) {
    return Array.from(graphemeSegmenter.segment(text), (s) => s.segment);
  }
  return Array.from(text);
}

export function isEmojiCluster(cluster) {
  if (!cluster) return false;
  if (cluster.includes(KEYCAP)) return true;
  if (cluster.includes(ZWJ)) return true;
  if (cluster.includes(VS16)) return true;
  if (EMOJI_MODIFIER_REGEX.test(cluster)) return true;
  if (EMOJI_BASE_REGEX.test(cluster)) return true;
  if (cluster === VS15 || cluster === ZWJ || cluster === KEYCAP) return true;
  return false;
}

function normalizeEmojiForMatch(cluster) {
  return cluster.replace(/[\uFE0E\uFE0F]/g, "");
}

export function parseAllowedEmojiSet(allowedEmojis = "") {
  const exact = new Set();
  const normalized = new Set();
  for (const cluster of segmentGraphemes(String(allowedEmojis || ""))) {
    if (!cluster.trim()) continue;
    if (isEmojiCluster(cluster)) {
      exact.add(cluster);
      normalized.add(normalizeEmojiForMatch(cluster));
    }
  }
  return { exact, normalized };
}

export function replaceDashes(text) {
  return String(text || "")
    .replace(/\s*[\u2014\u2015]\s*/g, ", ")
    .replace(/\s+\u2013\s+/g, ", ")
    .replace(/\u2013/g, "-");
}

export function sanitizeOutput(text, allowedEmojis = "") {
  if (text === null || text === undefined) return "";
  const withCleanDashes = replaceDashes(String(text))
    // Convert standard Markdown bold/headings to native WhatsApp *bold*
    .replace(/\*\*([^\n*]{1,160}?)\*\*/g, "*$1*")
    .replace(/^#{1,6}\s+(.+)$/gm, "*$1*");
  const allowed = parseAllowedEmojiSet(allowedEmojis);

  const kept = [];
  for (const cluster of segmentGraphemes(withCleanDashes)) {
    if (!isEmojiCluster(cluster)) {
      kept.push(cluster);
      continue;
    }
    if (
      allowed.exact.has(cluster) ||
      allowed.normalized.has(normalizeEmojiForMatch(cluster))
    ) {
      kept.push(cluster);
    }
  }

  return kept
    .join("")
    .split(/\r?\n/)
    .map((line) =>
      line
        .replace(/[ \t]{2,}/g, " ")
        .replace(/\s+([,.;!?])/g, "$1")
        .replace(/^,\s+/, "")
        .trim()
    )
    .join("\n")
    .replace(/\n{3,}/g, "\n\n")
    .trim();
}

export function sanitizeJsonStrings(obj, allowedEmojis = "") {
  if (!obj || typeof obj !== "object") return obj;
  if (Array.isArray(obj)) {
    return obj.map((item) =>
      typeof item === "string"
        ? sanitizeOutput(item, allowedEmojis)
        : sanitizeJsonStrings(item, allowedEmojis)
    );
  }
  const out = {};
  for (const [k, v] of Object.entries(obj)) {
    if (typeof v === "string") {
      // Preserve exact product names / currency / verdict enums while sanitizing natural-language strings
      if (k === "verdict" || k === "productName") {
        out[k] = replaceDashes(v).trim();
      } else {
        out[k] = sanitizeOutput(v, allowedEmojis);
      }
    } else if (Array.isArray(v) || (v && typeof v === "object")) {
      out[k] = sanitizeJsonStrings(v, allowedEmojis);
    } else {
      out[k] = v;
    }
  }
  return out;
}
