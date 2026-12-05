import { sanitizeOutput } from "./sanitizer.js";

const REF_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

/**
 * Generates an unambiguous 6-character order reference (`SK-XXXXXX`).
 */
export function generateOrderRef() {
  const bytes = new Uint8Array(6);
  globalThis.crypto.getRandomValues(bytes);
  let suffix = "";
  for (let i = 0; i < 6; i++) {
    suffix += REF_ALPHABET[bytes[i] % REF_ALPHABET.length];
  }
  return `SK-${suffix}`;
}

const NUMBER_WORDS = {
  one: 1,
  ek: 1,
  aik: 1,
  ik: 1,
  single: 1,
  two: 2,
  do: 2,
  doo: 2,
  double: 2,
  pair: 2,
  three: 3,
  teen: 3,
  tin: 3,
  four: 4,
  chaar: 4,
  char: 4,
  five: 5,
  paanch: 5,
  panch: 5,
  six: 6,
  che: 6,
  cheh: 6,
  chay: 6,
  seven: 7,
  saat: 7,
  sat: 7,
  eight: 8,
  aath: 8,
  ath: 8,
  nine: 9,
  nau: 9,
  ten: 10,
  das: 10,
  dus: 10,
  eleven: 11,
  gyarah: 11,
  gyara: 11,
  twelve: 12,
  barah: 12,
  bara: 12,
  dozen: 12,
  "ایک": 1,
  "دو": 2,
  "تین": 3,
  "چار": 4,
  "پانچ": 5,
  "چھ": 6,
  "سات": 7,
  "آٹھ": 8,
  "نو": 9,
  "دس": 10,
};

function normalizeUrduDigits(raw = "") {
  return String(raw || "").replace(/[\u06F0-\u06F9]/g, (ch) =>
    String(ch.charCodeAt(0) - 0x06f0)
  );
}

const QUERY_STOP_WORDS = new Set([
  "a",
  "an",
  "the",
  "is",
  "are",
  "am",
  "was",
  "do",
  "does",
  "did",
  "you",
  "u",
  "your",
  "we",
  "i",
  "me",
  "my",
  "mine",
  "this",
  "that",
  "these",
  "those",
  "it",
  "its",
  "of",
  "for",
  "to",
  "in",
  "on",
  "at",
  "with",
  "from",
  "and",
  "or",
  "aur",
  "bhi",
  "order",
  "book",
  "place",
  "confirm",
  "confirmed",
  "cancel",
  "change",
  "update",
  "modify",
  "replace",
  "edit",
  "make",
  "instead",
  "please",
  "pls",
  "plz",
  "hi",
  "hello",
  "hey",
  "salam",
  "aoa",
  "assalam",
  "alaikum",
  "want",
  "need",
  "buy",
  "get",
  "give",
  "send",
  "take",
  "have",
  "has",
  "price",
  "prices",
  "cost",
  "rate",
  "how",
  "much",
  "many",
  "what",
  "which",
  "can",
  "will",
  "would",
  "like",
  "wrong",
  "incorrect",
  "mistake",
  "error",
  "ordered",
  "rs",
  "pkr",
  "rupees",
  "only",
  "haan",
  "han",
  "ji",
  "yes",
  "ok",
  "okay",
  "nahi",
  "nhi",
  "mat",
  "mujhe",
  "mjhe",
  "hum",
  "chahiye",
  "chaheye",
  "dena",
  "dedo",
  "dein",
  "de",
  "bhej",
  "bhejo",
  "kar",
  "kr",
  "karna",
  "kya",
  "kia",
  "hai",
  "hain",
  "ho",
  "kitne",
  "kitna",
  "kitni",
  "wala",
  "wali",
  "wale",
  "galat",
  "ghalat",
  "galti",
  "mera",
  "meri",
  "mere",
  "yeh",
  "ye",
  "wo",
  "woh",
  "add",
  "plus",
  "more",
  "also",
  "one",
  "ek",
  "aik",
  "ik",
  "two",
  "three",
  "teen",
  "tin",
  "four",
  "chaar",
  "char",
  "five",
  "paanch",
  "panch",
  "six",
  "che",
  "cheh",
  "chay",
  "seven",
  "saat",
  "sat",
  "eight",
  "aath",
  "ath",
  "nine",
  "nau",
  "ten",
  "das",
  "dus",
  "eleven",
  "gyarah",
  "gyara",
  "twelve",
  "barah",
  "bara",
  "dozen",
]);

function getActiveCatalogueItems(catalogue = []) {
  return (Array.isArray(catalogue) ? catalogue : []).filter(
    (item) =>
      item &&
      item.available !== false &&
      Number(item.pricePkr) > 0 &&
      String(item.name || "").trim()
  );
}

/**
 * Deterministically sorts catalogue items by ascending price, then name, then id
 * so catalogue ordering never shuffles between replies.
 */
export function sortCatalogueDeterministically(catalogue = []) {
  return (Array.isArray(catalogue) ? catalogue : [])
    .slice()
    .sort((a, b) => {
      const priceDiff = (Number(a?.pricePkr) || 0) - (Number(b?.pricePkr) || 0);
      if (priceDiff !== 0) return priceDiff;
      const nameDiff = String(a?.name || "").localeCompare(String(b?.name || ""), "en", {
        sensitivity: "base",
      });
      if (nameDiff !== 0) return nameDiff;
      return String(a?.id || "").localeCompare(String(b?.id || ""));
    });
}

const ROMAN_URDU_CUE_REGEX =
  /\b(mujhe|mjhe|chahiye|chaheye|dena|dedo|dein|bhej|bhejo|kitne|kitna|kitni|kya|kia|hai|hain|haan|han|nahi|nhi|galat|ghalat|galti|shukriya|meharbani|bhai|baji|aapi|kar\s*dein|kr\s*dein|karna|wala|wali|aur|bhi|theek|thik|mera|meri|apna|aap|abhi|baad|farmaiye|dastiyab|tadad|qeemat|tasdeeq|mansookh|fehrist|maazrat|adaiygi|tabdeel|kharid|pasand|dikha|dikhao|batao|bata|mangwana|lena|leni|mein|do\s+[a-z]|ek\s+[a-z]|teen\s+[a-z]|chaar\s+[a-z]|paanch\s+[a-z])\b/i;

const ENGLISH_CUE_REGEX =
  /\b(hi+|hello+|hey+|thanks|thank\s+you|please|pls|plz|how|much|what|which|show|price|cost|want|need|would|could|have|do\s+you|can\s+i|i\s+want|i\s+need|sorry|yes)\b/i;

const URDU_GREETING_CUE_REGEX = /\b(assalam[\s-]*o?[\s-]*alaikum|walaikum|salam|aoa)\b/i;

/**
 * Detects language directly from a single message ("ur", "roman_ur", "en"), or "" if neutral.
 */
export function detectDirectCustomerLanguage(text = "") {
  const raw = String(text || "");
  if (!raw.trim()) return "";
  if (/[\u0600-\u06FF]/.test(raw)) return "ur";
  if (ROMAN_URDU_CUE_REGEX.test(raw)) return "roman_ur";
  if (ENGLISH_CUE_REGEX.test(raw)) return "en";
  if (URDU_GREETING_CUE_REGEX.test(raw)) return "roman_ur";
  return "";
}

/**
 * Detects customer message language: "ur" (Arabic/Urdu script), "roman_ur", or "en".
 */
export function detectCustomerLanguage(text = "", history = []) {
  const direct = detectDirectCustomerLanguage(text);
  if (direct) return direct;

  if (Array.isArray(history)) {
    for (let i = history.length - 1; i >= 0; i -= 1) {
      if (!history[i]?.fromCustomer) continue;
      const prev = detectDirectCustomerLanguage(history[i]?.text || "");
      if (prev) return prev;
    }
  }
  return "en";
}

function levenshteinDistance(a, b) {
  const s = String(a || "");
  const t = String(b || "");
  if (s === t) return 0;
  if (!s.length) return t.length;
  if (!t.length) return s.length;
  const prev = new Array(t.length + 1);
  const curr = new Array(t.length + 1);
  for (let j = 0; j <= t.length; j += 1) prev[j] = j;
  for (let i = 1; i <= s.length; i += 1) {
    curr[0] = i;
    for (let j = 1; j <= t.length; j += 1) {
      const cost = s[i - 1] === t[j - 1] ? 0 : 1;
      curr[j] = Math.min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost);
    }
    for (let j = 0; j <= t.length; j += 1) prev[j] = curr[j];
  }
  return prev[t.length];
}

function scoreTokenPair(reqTok, itemTok) {
  if (!reqTok || !itemTok) return 0;
  if (reqTok === itemTok) return 1.0;
  if (
    reqTok.length >= 3 &&
    itemTok.length >= 3 &&
    (itemTok.startsWith(reqTok) || reqTok.startsWith(itemTok))
  ) {
    return 0.85;
  }
  const maxLen = Math.max(reqTok.length, itemTok.length);
  if (reqTok.length >= 3 && itemTok.length >= 3) {
    const dist = levenshteinDistance(reqTok, itemTok);
    if (dist === 1 && maxLen >= 4) return 0.78;
    if (dist === 2 && maxLen >= 5 && reqTok[0] === itemTok[0]) return 0.65;
  }
  return 0;
}

function tokenizeProductWords(str) {
  return String(str || "")
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, " ")
    .split(/\s+/)
    .filter((t) => t.length >= 2);
}

/**
 * Fuzzy-matches a requested product phrase against active catalogue items.
 * Returns { status: "matched", item } | { status: "ambiguous", candidates } | { status: "not_found", candidates: [] }.
 */
export function fuzzyMatchCatalogProduct(requestedName, availableItems = []) {
  const norm = String(requestedName || "").trim().toLowerCase();
  if (!norm) return { status: "not_found", candidates: [] };

  const activeItems = sortCatalogueDeterministically(getActiveCatalogueItems(availableItems));
  if (activeItems.length === 0) return { status: "not_found", candidates: [] };

  const exact = activeItems.find((item) => String(item.name).trim().toLowerCase() === norm);
  if (exact) return { status: "matched", item: exact };

  const substringMatches = activeItems.filter((item) => {
    const itemNorm = String(item.name).trim().toLowerCase();
    return itemNorm === norm || itemNorm.includes(norm) || norm.includes(itemNorm);
  });
  if (substringMatches.length === 1) {
    return { status: "matched", item: substringMatches[0] };
  }
  if (substringMatches.length > 1) {
    // Check if the query tokens uniquely distinguish one of the substring matches
    const reqWords = tokenizeProductWords(norm).filter((t) => !QUERY_STOP_WORDS.has(t));
    const fullContained = substringMatches.filter((it) =>
      norm.includes(String(it.name).trim().toLowerCase())
    );
    if (fullContained.length === 1) {
      return { status: "matched", item: fullContained[0] };
    }
    if (reqWords.length === 0) {
      return { status: "ambiguous", candidates: substringMatches };
    }
    // Fall through to token scoring across substringMatches when multiple items contain norm
  }

  const reqTokens = tokenizeProductWords(norm).filter(
    (t) => !QUERY_STOP_WORDS.has(t) && !/^\d+$/.test(t)
  );
  if (reqTokens.length === 0) {
    return substringMatches.length > 1
      ? { status: "ambiguous", candidates: substringMatches }
      : { status: "not_found", candidates: [] };
  }

  const scored = [];
  for (const item of activeItems) {
    const itemTokens = tokenizeProductWords(item.name);
    if (itemTokens.length === 0) continue;
    let totalScore = 0;
    let hits = 0;
    for (const rTok of reqTokens) {
      let bestPair = 0;
      for (const iTok of itemTokens) {
        const s = scoreTokenPair(rTok, iTok);
        if (s > bestPair) bestPair = s;
      }
      if (bestPair > 0) {
        hits += 1;
        totalScore += bestPair;
      }
    }
    if (hits > 0) {
      // Bonus when all item tokens are covered (e.g. "small" -> "Small Noob" vs shorter/exact match)
      const coverage = hits / itemTokens.length;
      scored.push({ item, hits, totalScore, coverage });
    }
  }

  if (scored.length === 0) {
    return { status: "not_found", candidates: [] };
  }

  scored.sort(
    (a, b) =>
      b.hits - a.hits ||
      b.totalScore - a.totalScore ||
      b.coverage - a.coverage
  );

  const top = scored[0];
  const minRequiredHits = reqTokens.length >= 2 && top.hits >= 2 ? 2 : 1;
  if (top.hits < minRequiredHits) {
    return { status: "not_found", candidates: [] };
  }

  const tied = scored.filter(
    (s) =>
      s.hits === top.hits &&
      Math.abs(s.totalScore - top.totalScore) < 0.05 &&
      Math.abs(s.coverage - top.coverage) < 0.05
  );

  if (tied.length === 1) {
    return { status: "matched", item: tied[0].item };
  }
  return { status: "ambiguous", candidates: tied.map((s) => s.item) };
}

/**
 * Matches a requested product name against available catalogue items.
 * Returns null if not found or ambiguous.
 */
export function matchCatalogProduct(requestedName, availableItems = []) {
  const res = fuzzyMatchCatalogProduct(requestedName, availableItems);
  return res.status === "matched" ? res.item : null;
}

function stripPriceMentions(raw) {
  return String(raw || "")
    .replace(/\b(?:for\s+)?(?:rs\.?|pkr|rupees)\s*[\d,]+(?:\s*only)?\b/gi, " ")
    .replace(/\b[\d,]+\s*(?:rs\.?|pkr|rupees|\/-)\b/gi, " ");
}

function extractQuantityFromSegment(rawSegment) {
  const cleaned = stripPriceMentions(rawSegment)
    .toLowerCase()
    .replace(/\bdo\s+(?:you|u|we|they|i|not)\b/gi, " ");

  // Check explicit 0 or negative quantity first
  if (/(?:^|\s)(?:-?\d+|0)\s*(?:x|\*)?\s+[a-z]/i.test(cleaned) && /(?:^|\s)(?:-\d+|0)\b/.test(cleaned)) {
    return { qty: 0, qtySpecified: true, invalidQty: true };
  }

  // Trailing quantity after comma/dash/space or x: "Small noob, 2" or "Small noob x2" or "Small noob 2"
  const trailingDigit = cleaned.match(/[,:\-\s](?:x|\*)?\s*(\d{1,2})\s*$/);
  if (trailingDigit) {
    const n = Number.parseInt(trailingDigit[1], 10);
    if (n <= 0) return { qty: 0, qtySpecified: true, invalidQty: true };
    return { qty: Math.min(n, 50), qtySpecified: true, invalidQty: false };
  }

  // Leading/inline digit quantity: "2 small noob", "2x small", "order 2 small noob", "mujhe 3 big noob chahiye"
  const digitMatches = Array.from(cleaned.matchAll(/(?:^|\b)(\d{1,2})\s*(?:x|\*)?(?=\s|$|[a-z])/g));
  if (digitMatches.length > 0) {
    const n = Number.parseInt(digitMatches[0][1], 10);
    if (n <= 0) return { qty: 0, qtySpecified: true, invalidQty: true };
    return { qty: Math.min(n, 50), qtySpecified: true, invalidQty: false };
  }

  // Word numbers in English / Roman Urdu ("do small noob dena", "teen big noob")
  const tokens = cleaned.replace(/[^a-z0-9\s]/g, " ").split(/\s+/).filter(Boolean);
  for (let i = 0; i < tokens.length; i += 1) {
    const tok = tokens[i];
    if (Object.prototype.hasOwnProperty.call(NUMBER_WORDS, tok)) {
      const val = NUMBER_WORDS[tok];
      return { qty: Math.min(Math.max(val, 1), 50), qtySpecified: true, invalidQty: false };
    }
  }

  return { qty: 1, qtySpecified: false, invalidQty: false };
}

function splitOrderClauses(rawText) {
  const withoutPrices = stripPriceMentions(rawText);
  // Protect ", <qty>" like "Small noob, 2" so we don't split the quantity away from its item
  const protectedText = withoutPrices.replace(
    /,\s*((?:x|\*)?\s*(?:\d{1,2}|ek|aik|do|teen|chaar|char|paanch|panch)\b\s*)$/i,
    " $1"
  );
  // Split on explicit separators: newlines, +, &, and, aur, or comma followed by non-bare-qty
  const parts = protectedText
    .split(/\r?\n|\s*(?:\+|&|\band\b|\baur\b)\s*|,\s*(?!\s*(?:x|\*)?\s*\d{1,2}\s*$)/i)
    .map((s) => s.trim())
    .filter(Boolean);

  // Also split "<qty1> <item1> <qty2> <item2>" when multiple digit-prefixed chunks exist in one clause
  const expanded = [];
  for (const part of parts) {
    const subParts = part
      .split(/(?<=[a-z])\s+(?=\d{1,2}\s*(?:x|\*)?\s+[a-z]{2,})/i)
      .map((s) => s.trim())
      .filter(Boolean);
    expanded.push(...subParts);
  }
  return expanded;
}

/**
 * Extracts matched items, ambiguous candidates, unmatched phrases, and quantities from a customer message.
 */
export function extractOrderItemsFromText(rawText, catalogue = []) {
  const activeItems = sortCatalogueDeterministically(getActiveCatalogueItems(catalogue));
  if (activeItems.length === 0 || !String(rawText || "").trim()) {
    return { items: [], ambiguous: [], unmatchedQueries: [], invalidQty: false };
  }

  const clauses = splitOrderClauses(rawText);
  const items = [];
  const ambiguous = [];
  const unmatchedQueries = [];
  let invalidQty = false;

  for (const clause of clauses) {
    const qtyInfo = extractQuantityFromSegment(clause);
    if (qtyInfo.invalidQty) {
      invalidQty = true;
    }

    const clauseWords = tokenizeProductWords(stripPriceMentions(clause)).filter(
      (t) => !QUERY_STOP_WORDS.has(t) && !/^\d+$/.test(t)
    );
    if (clauseWords.length === 0) continue;

    const queryPhrase = clauseWords.join(" ");
    const match = fuzzyMatchCatalogProduct(queryPhrase, activeItems);
    if (match.status === "matched") {
      items.push({
        item: match.item,
        productName: String(match.item.name).trim(),
        quantity: qtyInfo.qty,
        qtySpecified: qtyInfo.qtySpecified,
      });
    } else if (match.status === "ambiguous") {
      ambiguous.push({
        query: queryPhrase,
        candidates: match.candidates,
        quantity: qtyInfo.qty,
        qtySpecified: qtyInfo.qtySpecified,
      });
    } else {
      unmatchedQueries.push(queryPhrase);
    }
  }

  return { items, ambiguous, unmatchedQueries, invalidQty };
}

/**
 * Structured deterministic NLU parser for sales bot messages.
 * Extracts intent, catalogue items, quantities, and language without relying on the LLM.
 */
export function parseCustomerOrderMessage(rawText, catalogue = [], session = {}) {
  const text = normalizeUrduDigits(String(rawText || "")).trim();
  const language = detectCustomerLanguage(text, session?.history || []);
  if (!text) {
    return {
      intent: "other",
      items: [],
      ambiguous: [],
      unmatchedQueries: [],
      rawQtyOnly: null,
      invalidQty: false,
      isAdditive: false,
      isExplicitConfirm: false,
      isSoftAffirmative: false,
      isComplaint: false,
      isCancel: false,
      isMenuRequest: false,
      isQuestion: false,
      isGreetingOnly: false,
      language,
    };
  }

  const lower = text.toLowerCase();
  const isComplaint =
    /\b(wrong|incorrect|mistake|galat|ghalat|galti|maazrat|not\s+what\s+i\s+ordered|didn'?t\s+order|did\s+not\s+order|ordered\s+wrong|mix[\s-]*up|issue\s+with\s+(?:my\s+)?order)\b/i.test(
      text
    ) || /(?:غلط|غلطی|شکایت)/.test(text);
  const isCancel =
    /\b(cancel|mansookh|nahi\s+chahiye|nhi\s+chahiye|mat\s+book|mat\s+karo|don'?t\s+want|dont\s+want|never\s*mind|rehne\s+dein|chhor\s+dein)\b/i.test(
      text
    ) || /(?:منسوخ|کینسل|نہیں\s*چاہیے)/.test(text);
  const isExplicitConfirm =
    !isCancel &&
    !isComplaint &&
    (/\b(confirm|confirmed|confirm\s+kar|tasdeeq|pakka\s+kar|book\s*(?:it|my|this|order)?|place\s*(?:my|the)?\s*order|finalize|haan\s*,?\s*(?:confirm|book|tasdeeq)|yes\s*,?\s*(?:confirm|book)|kar\s+dein|bhej\s+dein)\b/i.test(
      text
    ) ||
      /(?:تصدیق|آرڈر\s*پکا|پکا\s*کر\s*دیں|بک\s*کر\s*دیں)/.test(text));
  const isSoftAffirmative =
    !isCancel &&
    !isComplaint &&
    !isExplicitConfirm &&
    (/^(?:yes|yeah|yep|yup|ok|okay|haan|han|ji|g|theek|thik|done|sure)(?:\s+(?:please|pls|bhai|ji|ok))?[.!]*$/i.test(
      lower
    ) ||
      /^(?:جی\s*ہاں|ہاں|جی|ٹھیک\s*ہے|درست)[.!۔]*$/.test(text));

  const isMenuPattern =
    /\b(menu|catalogue|catalog|fehrist|price\s*list|rate\s*list|what\s+do\s+you\s+(?:have|sell|offer)|show\s+(?:me\s+)?(?:all|items|products|menu|catalogue)|kya\s+kya\s+hai|kia\s+kia\s+hai|all\s+items|all\s+products|items\s+list)\b/i.test(
      text
    ) || /(?:فہرست|مینو|اشیاء|کیا\s*کیا\s*دستیاب)/.test(text);
  const hasPricesWordOnly = /\b(?:prices|qeemat|qeematein)\b/i.test(text);

  const isAdditive = /\b(add|also|plus|more|extra|aur|bhi|mazeed)\b/i.test(text) || /(?:مزید|اور)/.test(text);
  const hasChangeCue =
    /\b(change|update|modify|replace|edit|make\s+it|instead|kar\s+dein|kr\s+dein|badal|tabdeel)\b/i.test(
      text
    ) || /(?:تبدیل|بدل)/.test(text);
  const hasOrderVerb =
    /\b(order|want|need|buy|get\s+me|give\s+me|i'?ll\s+take|i\s+will\s+take|chahiye|chaheye|darkar|mangwana|kharidna|dena|dedo|de\s+do|dein|bhej|bhejo|pack|laga\s+dein)\b/i.test(
      text
    ) || /(?:چاہیے|درکار|منگوانا|خریدنا|بھیج\s*دیں)/.test(text);
  const isQuestionCue =
    /\?|؟/.test(text) ||
    /^(?:do\s+you|can\s+i|is\s+there|are\s+there|how\s+much|what\s+is|what'?s|tell\s+me|kya|kia|kitne|kitna|kitni)\b/i.test(
      lower
    ) ||
    /\b(price|cost|rate|qeemat|available|availability|dastiyab|in\s+stock|hai\s+kya|mil\s+jayega|details|tafseel|delivery)\b/i.test(
      text
    ) ||
    /(?:قیمت|دستیاب|کتنے|تفصیل)/.test(text);
  const isGreetingCue =
    /^(?:hi+|hello+|hey+|salam|assalam[\s-]*o?[\s-]*alaikum|aoa|slam|good\s*(?:morning|afternoon|evening)|kya\s+haal|how\s+are\s+you)[\s!.,?]*$/i.test(
      lower
    ) || /^(?:السلام\s*علیکم|سلام|ہیلو|آداب)[\s!.,؟]*$/.test(text);

  const extracted = extractOrderItemsFromText(text, catalogue);
  const isMenuRequest =
    isMenuPattern || (hasPricesWordOnly && extracted.items.length === 0 && extracted.ambiguous.length === 0);

  // Extract bare quantity update like "2", "make it 3", "3 kar dein" when no item is named
  let rawQtyOnly = null;
  let invalidQty = extracted.invalidQty;
  if (extracted.items.length === 0 && extracted.ambiguous.length === 0) {
    const cleanQtyText = stripPriceMentions(text).trim().toLowerCase();
    const zeroCheck = cleanQtyText.match(/^(?:make\s+it\s+)?(-?\d+)\s*(?:kar\s*dein|only)?[.!]*$/i);
    if (zeroCheck && Number.parseInt(zeroCheck[1], 10) <= 0) {
      invalidQty = true;
    } else {
      const bareMatch = cleanQtyText.match(
        /^(?:make\s+it\s+|change\s+to\s+)?(\d{1,2})\s*(?:x|pcs|pieces|kar\s*dein|kr\s*dein|only)?[.!]*$/i
      );
      if (bareMatch) {
        const parsed = Number.parseInt(bareMatch[1], 10);
        if (parsed > 0) rawQtyOnly = Math.min(parsed, 50);
      } else {
        const cleanedWord = cleanQtyText
          .replace(/^(?:make\s+it|change\s+to)\s+/i, "")
          .replace(/\s+(?:kar\s*dein|kr\s*dein|only)[.!]*$/i, "")
          .trim();
        if (Object.prototype.hasOwnProperty.call(NUMBER_WORDS, cleanedWord)) {
          rawQtyOnly = NUMBER_WORDS[cleanedWord];
        }
      }
    }
  }

  let intent = "other";
  if (isComplaint) {
    intent = "complaint";
  } else if (isCancel) {
    intent = "cancel";
  } else if (isExplicitConfirm) {
    intent = "confirm";
  } else if (isMenuRequest) {
    intent = "menu";
  } else if (
    isSoftAffirmative &&
    session?.state === "awaiting_confirmation" &&
    Array.isArray(session?.pendingCart) &&
    session.pendingCart.length > 0
  ) {
    intent = "confirm";
  } else if (hasChangeCue && (extracted.items.length > 0 || rawQtyOnly !== null)) {
    intent = "change";
  } else if (
    extracted.items.length > 0 &&
    (hasOrderVerb ||
      extracted.items.some((i) => i.qtySpecified) ||
      !isQuestionCue)
  ) {
    // Question with no order verb and no qty (e.g. "Do you have big noob?") stays "question"
    if (isQuestionCue && !hasOrderVerb && !extracted.items.some((i) => i.qtySpecified)) {
      intent = "question";
    } else {
      intent = "order";
    }
  } else if (extracted.ambiguous.length > 0) {
    intent = isQuestionCue && !hasOrderVerb && !extracted.ambiguous.some((a) => a.qtySpecified)
      ? "question"
      : "order";
  } else if (rawQtyOnly !== null && (session?.awaitingQtyForItem || session?.pendingCart?.length === 1)) {
    intent = hasChangeCue ? "change" : "order";
  } else if (isQuestionCue) {
    intent = "question";
  } else if (isGreetingCue) {
    intent = "greeting";
  } else if (hasChangeCue) {
    intent = "change";
  } else if (hasOrderVerb && extracted.unmatchedQueries.length > 0) {
    intent = "order";
  }

  return {
    intent,
    items: extracted.items,
    ambiguous: extracted.ambiguous,
    unmatchedQueries: extracted.unmatchedQueries,
    rawQtyOnly,
    invalidQty,
    isAdditive,
    isExplicitConfirm,
    isSoftAffirmative,
    isComplaint,
    isCancel,
    isMenuRequest,
    isQuestion: intent === "question",
    isGreetingOnly: intent === "greeting",
    language,
  };
}

function extractCatalogueItemsFromText(rawText, activeItems = []) {
  const { items } = extractOrderItemsFromText(rawText, activeItems);
  return items.map((entry) => ({
    productName: entry.productName,
    quantity: entry.quantity,
  }));
}

function looksLikeCatalogueDump(text = "") {
  const raw = String(text || "");
  if (/here\s+(?:are\s+the\s+matching\s+items|is\s+what\s+is\s+currently\s+available|is\s+our\s+menu)/i.test(raw)) {
    return true;
  }
  const bulletLines = raw.split(/\r?\n/).filter((line) => /^\s*[-*•]\s+.*rs\.?\s*\d+/i.test(line));
  return bulletLines.length >= 2;
}

/**
 * Deterministic fallback when AI models fail or omit structured JSON:
 * detects clear buyer order confirmations against the live Firestore catalogue and recent customer turns.
 * Never treats assistant catalogue listings as a customer order.
 */
export function detectDeterministicCatalogueOrder({ text = "", history = [], catalogue = [] } = {}) {
  const activeItems = getActiveCatalogueItems(catalogue);
  if (activeItems.length === 0) return null;

  const cleanText = String(text || "").trim();
  if (!cleanText) return null;

  const hasCancelIntent = /\b(cancel|nahi|don'?t|do\s+not|mat|stop|never\s*mind)\b/i.test(cleanText);
  const hasConfirmIntent =
    /\b(confirm|confirmed|confirm\s+kar|book\s*(?:it|my|this|order)?|place\s*(?:my|the)?\s*order|haan\s*,?\s*(?:confirm|book|ok|yes)|yes\s*,?\s*(?:confirm|book|please)|kar\s+dein|bhej\s+dein)\b/i.test(
      cleanText
    );
  if (!hasConfirmIntent || hasCancelIntent) {
    return null;
  }

  let items = extractCatalogueItemsFromText(cleanText, activeItems);
  if (items.length === 0 && Array.isArray(history) && history.length > 0) {
    // Only inspect customer turns (or non-catalogue assistant cart echoes as secondary fallback)
    for (let i = history.length - 1; i >= 0; i -= 1) {
      const turn = history[i];
      if (!turn?.fromCustomer) continue;
      const turnText = String(turn?.text || "").trim();
      if (!turnText) continue;
      items = extractCatalogueItemsFromText(turnText, activeItems);
      if (items.length > 0) break;
    }
    if (items.length === 0) {
      for (let i = history.length - 1; i >= 0; i -= 1) {
        const turn = history[i];
        const turnText = String(turn?.text || "").trim();
        if (!turnText || looksLikeCatalogueDump(turnText)) continue;
        items = extractCatalogueItemsFromText(turnText, activeItems);
        if (items.length > 0) break;
      }
    }
  }
  if (items.length === 0) return null;

  return reconcileOrderAgainstCatalogue({
    orderedItems: items,
    catalogue: activeItems,
  });
}

/**
 * Reconciles LLM/customer-proposed order items strictly against the seller's Firestore catalogue.
 * Prices and totals are ALWAYS computed in code from the authoritative catalogue prices.
 */
export function reconcileOrderAgainstCatalogue({
  orderedItems = [],
  rawSummary = "",
  catalogue = [],
}) {
  const activeItems = (Array.isArray(catalogue) ? catalogue : []).filter(
    (item) => item && item.available !== false && Number(item.pricePkr) > 0 && String(item.name || "").trim()
  );
  if (activeItems.length === 0) return null;

  const summaryParts = [];
  const verifiedItems = [];
  let verifiedTotal = 0;

  if (Array.isArray(orderedItems)) {
    for (const entry of orderedItems.slice(0, 15)) {
      const requestedName = String(entry?.productName || entry?.name || "").trim();
      const rawQty = Number.parseInt(String(entry?.quantity ?? 1), 10);
      const qty = Number.isFinite(rawQty) ? Math.min(Math.max(rawQty, 1), 50) : 1;
      const matched = matchCatalogProduct(requestedName, activeItems);
      if (!matched) continue;
      const unitPrice = Math.round(Number(matched.pricePkr));
      if (!Number.isFinite(unitPrice) || unitPrice <= 0) continue;

      const lineTotal = unitPrice * qty;
      summaryParts.push(`${qty}x ${String(matched.name).trim()}`);
      verifiedItems.push({
        id: String(matched.id || ""),
        name: String(matched.name).trim(),
        unitPricePkr: unitPrice,
        quantity: qty,
        lineTotalPkr: lineTotal,
      });
      verifiedTotal += lineTotal;
    }
  }

  if (verifiedTotal > 0 && summaryParts.length > 0) {
    return {
      itemsSummary: sanitizeOutput(summaryParts.join(", "), "").slice(0, 180),
      totalAmountPkr: Math.min(Math.max(Math.round(verifiedTotal), 1), 100_000_000),
      verifiedItems,
    };
  }

  const cleanSummary = String(rawSummary || "").trim();
  if (cleanSummary) {
    const lowerSummary = cleanSummary.toLowerCase();
    for (const item of activeItems) {
      const itemName = String(item.name).trim();
      const itemLower = itemName.toLowerCase();
      if (!itemLower || !lowerSummary.includes(itemLower)) continue;
      const escaped = itemLower.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
      const qtyRegex = new RegExp(`(\\d+)\\s*x?\\s*${escaped}`);
      const qtyMatch = lowerSummary.match(qtyRegex);
      const parsedQty = qtyMatch ? Number.parseInt(qtyMatch[1], 10) : 1;
      const qty = Number.isFinite(parsedQty) ? Math.min(Math.max(parsedQty, 1), 50) : 1;
      const unitPrice = Math.round(Number(item.pricePkr));
      if (!Number.isFinite(unitPrice) || unitPrice <= 0) continue;

      const lineTotal = unitPrice * qty;
      summaryParts.push(`${qty}x ${itemName}`);
      verifiedItems.push({
        id: String(item.id || ""),
        name: itemName,
        unitPricePkr: unitPrice,
        quantity: qty,
        lineTotalPkr: lineTotal,
      });
      verifiedTotal += lineTotal;
    }
    if (verifiedTotal > 0 && summaryParts.length > 0) {
      return {
        itemsSummary: sanitizeOutput(summaryParts.join(", "), "").slice(0, 180),
        totalAmountPkr: Math.min(Math.max(Math.round(verifiedTotal), 1), 100_000_000),
        verifiedItems,
      };
    }
  }

  return null;
}

/**
 * Computes the 4-hex SHA-256 tamper-evident check code matching Android's PaymentQrGenerator.computeCheckCode.
 */
export async function computeCheckCode(orderRef, amountPkr, accountNumber = "") {
  const normalizedAcc = String(accountNumber || "")
    .replace(/[^a-zA-Z0-9]/g, "")
    .toUpperCase();
  const safeAmount = Math.max(0, Math.round(Number(amountPkr) || 0));
  const input = `${String(orderRef || "").trim().toUpperCase()}|${safeAmount}|${normalizedAcc}`;
  const bytes = new TextEncoder().encode(input);
  const digest = await globalThis.crypto.subtle.digest("SHA-256", bytes);
  const view = new Uint8Array(digest);
  const hex0 = view[0].toString(16).padStart(2, "0").toUpperCase();
  const hex1 = view[1].toString(16).padStart(2, "0").toUpperCase();
  return `${hex0}${hex1}`;
}

export function normalizePakistaniPhoneForWa(raw) {
  const digits = String(raw || "").replace(/\D/g, "");
  if (digits.startsWith("03") && digits.length === 11) return `92${digits.slice(1)}`;
  if (digits.startsWith("923") && digits.length === 12) return digits;
  if (digits.startsWith("3") && digits.length === 10) return `92${digits}`;
  return "";
}

export function formatPaymentMethodDisplay(methodRaw) {
  const norm = String(methodRaw || "").trim().toUpperCase();
  switch (norm) {
    case "EASYPAISA":
      return "EasyPaisa";
    case "JAZZCASH":
      return "JazzCash";
    case "SADAPAY":
      return "SadaPay";
    case "NAYAPAY":
      return "NayaPay";
    case "RAAST_BANK":
      return "Raast / Bank";
    default:
      return "EasyPaisa";
  }
}

export function buildPaymentLink({
  shopProfile = {},
  orderRef,
  amountPkr,
  itemSummary = "",
  checkCode = "",
}) {
  const safeAmount = Math.max(1, Math.round(Number(amountPkr) || 0));
  const sellerWa = normalizePakistaniPhoneForWa(
    shopProfile.whatsappNumber || shopProfile.accountNumber || ""
  );
  const method = formatPaymentMethodDisplay(shopProfile.paymentMethod);
  const acc = String(shopProfile.accountNumber || "Seller").trim().slice(0, 22) || "Seller";
  const shortItem = String(itemSummary || "").trim().slice(0, 28);
  const codeSuffix = checkCode ? `${orderRef}/${checkCode}` : orderRef;
  const text =
    `Paid Rs.${safeAmount} (${codeSuffix})` +
    (shortItem ? ` for ${shortItem}` : "") +
    ` via ${method} ${acc}`;
  const encoded = encodeURIComponent(text);
  const base = sellerWa ? `https://wa.me/${sellerWa}?text=` : "https://wa.me/?text=";
  const maxEncodedLen = Math.max(24, 295 - base.length);
  if (encoded.length <= maxEncodedLen) {
    return `${base}${encoded}`;
  }
  const compact = encodeURIComponent(`Paid Rs.${safeAmount} ${codeSuffix}`);
  return `${base}${compact.slice(0, maxEncodedLen)}`;
}

export function buildConfirmedOrderInvoiceText({
  introReply = "",
  shopProfile = {},
  orderRef,
  checkCode,
  itemsSummary,
  totalAmountPkr,
  paymentLink = "",
  language = "en",
}) {
  const allowedEmojis = String(shopProfile.allowedEmojis || "").slice(0, 40);
  const shopName = sanitizeOutput(shopProfile.shopName || "our shop", "") || "our shop";
  const method = formatPaymentMethodDisplay(shopProfile.paymentMethod);
  const accNumber = String(shopProfile.accountNumber || "").trim();
  const accTitle = String(shopProfile.accountTitle || "").trim();
  const formattedTotal = `Rs. ${Math.round(Number(totalAmountPkr) || 0).toLocaleString("en-US")}`;
  const isOnlineCheckout = String(paymentLink || "").includes("/pay/");

  const lines = [];
  if (introReply && introReply.trim()) {
    lines.push(introReply.trim().slice(0, 280));
    lines.push("");
  } else if (language === "ur") {
    lines.push(`*${shopName}* سے خریداری کا بہت شکریہ!`);
    lines.push("");
  } else if (language === "roman_ur") {
    lines.push(`*${shopName}* se kharidari ka shukriya!`);
    lines.push("");
  } else {
    lines.push(`Thanks for ordering from *${shopName}*!`);
    lines.push("");
  }

  if (language === "ur") {
    lines.push(`*Order Ref:* ${orderRef}`);
    lines.push(`*اشیاء:* ${itemsSummary}`);
    lines.push(`*کل رقم:* ${formattedTotal}`);
    lines.push(`*Check Code:* ${checkCode}`);
    lines.push("");
    if (isOnlineCheckout) {
      lines.push(`آن لائن ادائیگی کے لیے لنک کھولیں یا کیو آر کوڈ اسکین کریں:\n${paymentLink}`);
      lines.push("ادائیگی مکمل ہوتے ہی آپ کے آرڈر کی تصدیق خودکار طور پر ہو جائے گی۔");
    } else {
      lines.push(
        `*${method}:* ${accNumber || "دکاندار سے اکاؤنٹ نمبر دریافت کریں"}${
          accTitle ? ` (${accTitle})` : ""
        }`
      );
      if (paymentLink) {
        lines.push(`*رسید لنک:* ${paymentLink}`);
      }
      lines.push("ادائیگی کے بعد براہ کرم یہاں اسکرین شاٹ ارسال کر دیں تاکہ ہم آپ کا پارسل روانہ کر سکیں۔");
    }
  } else if (language === "roman_ur") {
    lines.push(`*Order Ref:* ${orderRef}`);
    lines.push(`*Ashiya:* ${itemsSummary}`);
    lines.push(`*Kul Raqam:* ${formattedTotal}`);
    lines.push(`*Check Code:* ${checkCode}`);
    lines.push("");
    if (isOnlineCheckout) {
      lines.push(`Online adaiygi ke liye is link par jayein ya QR scan karein:\n${paymentLink}`);
      lines.push("Adaiygi mukammal hote hi aap ke order ki tasdeeq khudkar ho jaye gi.");
    } else {
      lines.push(
        `*${method}:* ${accNumber || "Dukandar se account number maloom karein"}${
          accTitle ? ` (${accTitle})` : ""
        }`
      );
      if (paymentLink) {
        lines.push(`*Raseed Link:* ${paymentLink}`);
      }
      lines.push("Adaiygi ke baad raseed ka screenshot yahan irsal kar dein taake hum parcel rawana kar sakein.");
    }
  } else {
    lines.push(`*Order Ref:* ${orderRef}`);
    lines.push(`*Items:* ${itemsSummary}`);
    lines.push(`*Total:* ${formattedTotal}`);
    lines.push(`*Check Code:* ${checkCode}`);
    lines.push("");
    if (isOnlineCheckout) {
      lines.push(`Pay online or scan the QR:\n${paymentLink}`);
      lines.push("Your order auto-verifies right after payment.");
    } else {
      lines.push(
        `*Pay via ${method}:* ${accNumber || "Ask seller for account number"}${
          accTitle ? ` (${accTitle})` : ""
        }`
      );
      if (paymentLink) {
        lines.push(`*Receipt Link:* ${paymentLink}`);
      }
      lines.push("Just share your screenshot here once paid and we'll pack it right up!");
    }
  }

  return sanitizeOutput(lines.join("\n"), allowedEmojis).slice(0, 1500);
}
