/**
 * Phone normalization and privacy masking utilities.
 * Converts Pakistani local mobile numbers (03XXXXXXXXX) to 923XXXXXXXXX.
 */

function getJidDomain(raw) {
  const clean = String(raw || "").trim();
  const atIdx = clean.indexOf("@");
  return atIdx >= 0 ? clean.slice(atIdx + 1).toLowerCase() : "";
}

/**
 * Strips any ":device" suffix from a JID and lowercases its domain.
 */
export function stripJidDeviceSuffix(raw) {
  const clean = String(raw || "").trim();
  if (!clean) return "";
  const atIdx = clean.indexOf("@");
  if (atIdx < 0) return clean;
  const userPart = clean.slice(0, atIdx).split(":")[0];
  const domain = clean.slice(atIdx + 1).toLowerCase();
  return `${userPart}@${domain}`;
}

/**
 * Returns true only for 1-on-1 WhatsApp JIDs (@s.whatsapp.net or @lid).
 */
export function isIndividualWhatsappJid(raw) {
  const clean = stripJidDeviceSuffix(raw).toLowerCase();
  const atIdx = clean.indexOf("@");
  if (atIdx <= 0 || clean === "status@broadcast") return false;
  return clean.endsWith("@s.whatsapp.net") || clean.endsWith("@lid");
}

export function normalizePakistaniPhone(raw) {
  const rawStr = String(raw || "").trim();
  const domain = getJidDomain(rawStr);
  if (domain && domain !== "s.whatsapp.net" && domain !== "c.us") {
    return {
      ok: false,
      normalized: "",
      jid: "",
      error: "Non-phone JID cannot be normalized as a phone number.",
    };
  }
  const localSource = domain ? rawStr.slice(0, rawStr.indexOf("@")).split(":")[0] : rawStr;
  let digits = localSource.replace(/\D/g, "");
  if (!digits) {
    return {
      ok: false,
      normalized: "",
      jid: "",
      error: "Phone number is required.",
    };
  }

  if (digits.startsWith("00")) {
    digits = digits.slice(2);
  }

  if (digits.startsWith("03") && digits.length === 11) {
    digits = `92${digits.slice(1)}`;
  } else if (digits.startsWith("3") && digits.length === 10) {
    digits = `92${digits}`;
  } else if (digits.startsWith("9203") && digits.length === 13) {
    digits = `92${digits.slice(3)}`;
  }

  if (digits.length < 10 || digits.length > 15) {
    return {
      ok: false,
      normalized: "",
      jid: "",
      error: "Enter a valid WhatsApp phone number (e.g. 03001234567 or 923001234567).",
    };
  }

  if (digits.startsWith("92") && (!digits.startsWith("923") || digits.length !== 12)) {
    return {
      ok: false,
      normalized: "",
      jid: "",
      error: "Pakistani mobile numbers must look like 03001234567 or 923001234567.",
    };
  }

  return {
    ok: true,
    normalized: digits,
    jid: `${digits}@s.whatsapp.net`,
    error: null,
  };
}

export function extractDigitsFromJid(jid) {
  const userPart = String(jid || "").split("@")[0].split(":")[0];
  return userPart.replace(/\D/g, "");
}

export function maskPhone(rawOrJid) {
  const rawDigits = extractDigitsFromJid(rawOrJid);
  if (!rawDigits) return "";
  if (rawDigits.length <= 6) return rawDigits;
  const prefix = rawDigits.slice(0, Math.min(5, rawDigits.length - 4));
  const suffix = rawDigits.slice(-4);
  return `+${prefix}***${suffix}`;
}

/**
 * Normalizes a phone number or phone JID (e.g. key.senderPn) into a canonical "@s.whatsapp.net" JID.
 * Rejects @lid and non-phone JIDs by returning "".
 */
export function normalizePhoneJid(raw) {
  const clean = String(raw || "").trim();
  if (!clean) return "";
  const domain = getJidDomain(clean);
  if (domain) {
    if (domain !== "s.whatsapp.net" && domain !== "c.us") {
      return "";
    }
    const pk = normalizePakistaniPhone(clean);
    if (pk.ok) return pk.jid;
    const localPart = clean.slice(0, clean.indexOf("@")).split(":")[0];
    if (/^\+?[\d\s()-]{6,20}$/.test(localPart)) {
      const digits = localPart.replace(/\D/g, "");
      return digits ? `${digits}@s.whatsapp.net` : "";
    }
    return "";
  }
  const pk = normalizePakistaniPhone(clean);
  return pk.ok ? pk.jid : "";
}

/**
 * Produces one canonical customer key from either a phone/phone-JID or an @lid JID.
 */
export function normalizeCustomerKey(raw) {
  const clean = String(raw || "").trim();
  if (!clean) return "";
  const phoneJid = normalizePhoneJid(clean);
  if (phoneJid) return phoneJid;
  return stripJidDeviceSuffix(clean).toLowerCase();
}

/**
 * Resolves the value to store in order.customerPhone: real phone digits when present
 * (e.g. from key.senderPn), otherwise the @lid JID itself so LID digits are never
 * mistaken for a phone number.
 */
export function resolveOrderCustomerPhone({ senderPn = "", remoteJid = "" } = {}) {
  const pnJid = normalizePhoneJid(senderPn);
  if (pnJid) {
    return extractDigitsFromJid(pnJid).slice(0, 30);
  }
  const cleanRemote = stripJidDeviceSuffix(remoteJid);
  const remotePn = normalizePhoneJid(cleanRemote);
  if (remotePn) {
    return extractDigitsFromJid(remotePn).slice(0, 30);
  }
  if (cleanRemote.toLowerCase().endsWith("@lid")) {
    return cleanRemote.toLowerCase().slice(0, 30);
  }
  return extractDigitsFromJid(cleanRemote).slice(0, 30);
}

/**
 * Resolves the buyer reply/notification JID for an order: prefers the buyer's phone
 * (populated from key.senderPn when available) and falls back to the @lid JID.
 */
export function resolveOrderBuyerTargetJid(orderData = {}) {
  const rawPhone = String(orderData?.customerPhone || "").trim();
  const rawCustomerJid = String(orderData?.customerJid || "").trim();
  const phoneJid = normalizePhoneJid(rawPhone);
  if (phoneJid) {
    return phoneJid;
  }
  if (isIndividualWhatsappJid(rawPhone)) {
    return stripJidDeviceSuffix(rawPhone);
  }
  if (isIndividualWhatsappJid(rawCustomerJid)) {
    return stripJidDeviceSuffix(rawCustomerJid);
  }
  return "";
}

/**
 * Normalizes a single whitelisted phone or JID entry (e.g. 03001234567, +92300..., or ...@lid).
 * Returns "" if too short or invalid so non-phone junk is ignored.
 */
export function normalizeWhitelistEntry(raw) {
  const clean = String(raw || "").trim();
  if (!clean) return "";
  const pnJid = normalizePhoneJid(clean);
  if (pnJid) return pnJid;
  const normalized = normalizeCustomerKey(clean);
  if (isIndividualWhatsappJid(normalized) && extractDigitsFromJid(normalized).length >= 7) {
    return normalized;
  }
  return "";
}

/**
 * Normalizes and deduplicates an array or comma/newline-delimited list of whitelisted numbers.
 */
export function normalizeWhitelistedNumbers(rawList, maxEntries = 50) {
  const items = Array.isArray(rawList)
    ? rawList
    : String(rawList || "")
        .split(/[\r\n,;]+/)
        .map((s) => s.trim())
        .filter(Boolean);
  const seen = new Set();
  const out = [];
  for (const item of items) {
    const normalized = normalizeWhitelistEntry(item);
    if (!normalized || seen.has(normalized)) continue;
    seen.add(normalized);
    out.push(normalized);
    if (out.length >= maxEntries) break;
  }
  return out;
}
