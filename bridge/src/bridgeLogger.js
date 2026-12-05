/**
 * Writes structured WhatsApp bridge logs to Firestore at `bridge_logs/{uid}/events`
 * via Firebase Admin SDK so the Android Dev screen can stream live diagnostics.
 *
 * Quota & Privacy Rules:
 * - Max 200 entries retained per user (oldest deleted beyond cap).
 * - Never log secrets, API keys, auth tokens, or full message text.
 * - Message field capped at 200 chars; customer text previews capped at 30 chars.
 * - JID masked to last 4 digits only.
 */

export const MAX_BRIDGE_LOG_ENTRIES = 200;
export const MAX_BRIDGE_LOG_MESSAGE_LEN = 200;
export const MAX_CUSTOMER_PREVIEW_LEN = 30;

const ALLOWED_LEVELS = new Set(["info", "warn", "error"]);

export function maskJidLast4(rawJid) {
  const clean = String(rawJid || "").trim();
  if (!clean) return "";
  const localPart = clean.split("@")[0].split(":")[0];
  const digits = localPart.replace(/\D+/g, "");
  if (digits.length >= 4) {
    return `***${digits.slice(-4)}`;
  }
  if (digits.length > 0) {
    return `***${digits}`;
  }
  return "***";
}

export function redactLogMessage(rawMessage, maxLen = MAX_BRIDGE_LOG_MESSAGE_LEN) {
  let text = String(rawMessage || "")
    .replace(/[\r\n\t]+/g, " ")
    .replace(/[\u2014\u2013]/g, "-")
    .replace(/Bearer\s+[A-Za-z0-9._\-~+/]+=*/gi, "Bearer [REDACTED]")
    .replace(/\b(sk-or-v1-[A-Za-z0-9_\-]+|sk-[A-Za-z0-9_\-]{16,}|AIza[0-9A-Za-z_\-]{20,})\b/g, "[REDACTED]")
    .replace(/\b(api[_-]?key|token|secret|password|authorization)\s*[:=]\s*[^\s,;]+/gi, "$1=[REDACTED]")
    .replace(/\b[a-f0-9]{48,}\b/gi, "[REDACTED]")
    .replace(/\s{2,}/g, " ")
    .trim();

  if (text.length > maxLen) {
    text = text.slice(0, Math.max(0, maxLen - 3)).trimEnd() + "...";
  }
  return text;
}

export function previewCustomerText(rawText) {
  const clean = redactLogMessage(rawText, MAX_CUSTOMER_PREVIEW_LEN);
  return clean;
}

export class BridgeFirestoreLogger {
  constructor({
    db = null,
    logger = console,
    maxEntries = MAX_BRIDGE_LOG_ENTRIES,
    pruneEveryWrites = 10,
  } = {}) {
    this.db = db;
    this.logger = logger || console;
    this.maxEntries = Math.max(1, Number(maxEntries) || MAX_BRIDGE_LOG_ENTRIES);
    this.pruneEveryWrites = Math.max(1, Number(pruneEveryWrites) || 10);
    this._writeCounts = new Map();
    this._queues = new Map();
  }

  _eventsCollection(uid) {
    if (!this.db || !uid || typeof this.db.collection !== "function") return null;
    return this.db.collection("bridge_logs").doc(uid).collection("events");
  }

  log(uid, { level = "info", step = "bridge", message = "", jid = "", ts = Date.now() } = {}) {
    const cleanUid = String(uid || "").trim();
    const safeLevel = ALLOWED_LEVELS.has(String(level || "").toLowerCase())
      ? String(level).toLowerCase()
      : "info";
    const safeStep = String(step || "bridge")
      .replace(/[^a-zA-Z0-9_.\-:]/g, "_")
      .slice(0, 40) || "bridge";
    const safeMessage = redactLogMessage(message, MAX_BRIDGE_LOG_MESSAGE_LEN) || safeStep;
    const maskedJid = maskJidLast4(jid);
    const safeTs = Number.isFinite(Number(ts)) && Number(ts) > 0 ? Math.floor(Number(ts)) : Date.now();

    const uidTag = cleanUid ? cleanUid.slice(0, 8) : "bridge";
    const consoleLine = `[session:${uidTag}] [${safeStep}] ${safeMessage}${maskedJid ? ` (jid=${maskedJid})` : ""}`;
    if (safeLevel === "error") {
      this.logger.error?.(consoleLine);
    } else if (safeLevel === "warn") {
      this.logger.warn?.(consoleLine);
    } else {
      this.logger.info?.(consoleLine);
    }

    const col = this._eventsCollection(cleanUid);
    if (!col) {
      return Promise.resolve({
        ts: safeTs,
        level: safeLevel,
        step: safeStep,
        message: safeMessage,
        jid: maskedJid,
      });
    }

    const entryDoc = {
      ts: safeTs,
      level: safeLevel,
      step: safeStep,
      message: safeMessage,
      jid: maskedJid,
    };

    const prev = this._queues.get(cleanUid) || Promise.resolve();
    const next = prev
      .catch(() => {})
      .then(async () => {
        await col.add(entryDoc);
        const count = (this._writeCounts.get(cleanUid) || 0) + 1;
        this._writeCounts.set(cleanUid, count);
        if (count >= this.maxEntries || count % this.pruneEveryWrites === 0) {
          await this._pruneExcess(cleanUid, col);
        }
        return entryDoc;
      })
      .catch((err) => {
        this.logger.warn?.(
          `[bridgeLogger:${uidTag}] Failed to write Firestore log (${safeStep}): ${err?.message || err}`
        );
        return entryDoc;
      });

    this._queues.set(cleanUid, next);
    return next;
  }

  async _pruneExcess(uid, col) {
    try {
      let toDelete = [];
      if (typeof col.orderBy === "function") {
        const ordered = col.orderBy("ts", "desc");
        if (typeof ordered.offset === "function") {
          const excessSnap = await ordered.offset(this.maxEntries).limit(50).get();
          toDelete = excessSnap?.docs || [];
        } else {
          const allSnap = await ordered.get();
          const docs = allSnap?.docs || [];
          toDelete = docs.slice(this.maxEntries);
        }
      } else {
        const allSnap = await col.get();
        const docs = [...(allSnap?.docs || [])].sort((a, b) => {
          const tsA = Number(a.data?.()?.ts || 0);
          const tsB = Number(b.data?.()?.ts || 0);
          return tsB - tsA;
        });
        toDelete = docs.slice(this.maxEntries);
      }

      if (toDelete.length === 0) return 0;

      if (typeof this.db?.batch === "function") {
        const batch = this.db.batch();
        for (const doc of toDelete) {
          if (doc?.ref) batch.delete(doc.ref);
        }
        await batch.commit();
      } else {
        await Promise.all(
          toDelete.map((doc) =>
            doc?.ref?.delete ? doc.ref.delete().catch(() => {}) : col.doc(doc.id).delete().catch(() => {})
          )
        );
      }
      return toDelete.length;
    } catch {
      return 0;
    }
  }

  async flush(uid) {
    const cleanUid = String(uid || "").trim();
    if (!cleanUid) return;
    const pending = this._queues.get(cleanUid);
    if (pending) {
      await pending.catch(() => {});
    }
  }

  async clearLogs(uid) {
    const cleanUid = String(uid || "").trim();
    const col = this._eventsCollection(cleanUid);
    if (!col) return 0;
    await this.flush(cleanUid);
    let deletedTotal = 0;
    try {
      for (let round = 0; round < 5; round++) {
        const snap = typeof col.limit === "function" ? await col.limit(200).get() : await col.get();
        const docs = snap?.docs || [];
        if (docs.length === 0) break;
        if (typeof this.db?.batch === "function") {
          const batch = this.db.batch();
          for (const doc of docs) {
            if (doc?.ref) batch.delete(doc.ref);
          }
          await batch.commit();
        } else {
          await Promise.all(
            docs.map((doc) =>
              doc?.ref?.delete ? doc.ref.delete().catch(() => {}) : col.doc(doc.id).delete().catch(() => {})
            )
          );
        }
        deletedTotal += docs.length;
        if (docs.length < 200) break;
      }
      this._writeCounts.set(cleanUid, 0);
    } catch (err) {
      this.logger.warn?.(`[bridgeLogger:${cleanUid.slice(0, 8)}] clearLogs failed: ${err?.message || err}`);
    }
    return deletedTotal;
  }
}
