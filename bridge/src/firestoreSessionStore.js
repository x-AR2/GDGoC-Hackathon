import crypto from "node:crypto";

const COLLECTION_NAME = "bridge_sessions";

export function hashPhoneForSession(rawPhone) {
  const digits = String(rawPhone || "")
    .split("@")[0]
    .split(":")[0]
    .replace(/\D+/g, "");
  if (!digits) return "";
  return crypto.createHash("sha256").update(digits).digest("hex");
}

function toEpochMs(value) {
  if (!value) return 0;
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (value instanceof Date) return value.getTime();
  if (typeof value?.toMillis === "function") return value.toMillis();
  if (typeof value?.seconds === "number") return value.seconds * 1000;
  const parsed = Date.parse(String(value));
  return Number.isFinite(parsed) ? parsed : 0;
}

/**
 * Stores ONLY non-sensitive bridge session metadata in Firestore (`bridge_sessions/{uid}`).
 * WhatsApp credentials and Signal keys live exclusively on local disk via Baileys'
 * useMultiFileAuthState in `bridge/auth/<uid>/` and are never written to Firestore.
 */
export async function loadSessionMetadata(db, uid) {
  if (!db || !uid) return null;
  const snap = await db.collection(COLLECTION_NAME).doc(uid).get();
  if (!snap.exists) return null;
  const data = snap.data?.() || {};
  return {
    uid,
    status: String(data.status || data.statusHint || "disconnected"),
    statusHint: String(data.statusHint || data.status || "disconnected"),
    phoneMasked: String(data.phoneMasked || ""),
    installId: String(data.installId || ""),
    sessionId: String(data.sessionId || ""),
    lastHeartbeatAtMs: Number(data.lastHeartbeatAtMs || 0),
    lastSeenAtMs: Number(data.lastSeenAtMs || data.lastHeartbeatAtMs || toEpochMs(data.updatedAt) || 0),
    fcmToken: String(data.fcmToken || ""),
    phoneHash: String(data.phoneHash || ""),
    pairedAtMs: Number(data.pairedAtMs || 0),
    ownerInstanceId: String(data.ownerInstanceId || ""),
    updatedAtMs: toEpochMs(data.updatedAt),
  };
}

export async function saveSessionMetadata(db, uid, meta = {}) {
  if (!db || !uid) return;
  const nowMs = Date.now();
  const payload = {
    uid,
    updatedAt: new Date(nowMs),
    lastSeenAtMs: Number.isFinite(Number(meta.lastSeenAtMs)) && Number(meta.lastSeenAtMs) > 0
      ? Number(meta.lastSeenAtMs)
      : nowMs,
  };
  if (typeof meta.status === "string" && meta.status) {
    payload.status = meta.status;
    payload.statusHint = meta.status;
  } else if (typeof meta.statusHint === "string" && meta.statusHint) {
    payload.status = meta.statusHint;
    payload.statusHint = meta.statusHint;
  }
  if (typeof meta.phoneMasked === "string") payload.phoneMasked = meta.phoneMasked;
  if (typeof meta.installId === "string") payload.installId = meta.installId;
  if (typeof meta.sessionId === "string") payload.sessionId = meta.sessionId;
  if (typeof meta.lastHeartbeatAtMs === "number" && Number.isFinite(meta.lastHeartbeatAtMs)) {
    payload.lastHeartbeatAtMs = meta.lastHeartbeatAtMs;
  }
  if (typeof meta.fcmToken === "string") payload.fcmToken = meta.fcmToken;
  if (typeof meta.phoneHash === "string") payload.phoneHash = meta.phoneHash;
  if (typeof meta.pairedAtMs === "number" && Number.isFinite(meta.pairedAtMs)) {
    payload.pairedAtMs = meta.pairedAtMs;
  }
  if (typeof meta.ownerInstanceId === "string") payload.ownerInstanceId = meta.ownerInstanceId;

  await db.collection(COLLECTION_NAME).doc(uid).set(payload, { merge: true });
}

export async function updateHeartbeatMetadata(
  db,
  uid,
  { installId, lastHeartbeatAtMs = Date.now(), fcmToken } = {}
) {
  if (!db || !uid) return;
  const payload = {
    uid,
    lastHeartbeatAtMs,
    lastSeenAtMs: lastHeartbeatAtMs,
    updatedAt: new Date(lastHeartbeatAtMs),
  };
  if (typeof installId === "string" && installId) payload.installId = installId;
  if (typeof fcmToken === "string" && fcmToken) payload.fcmToken = fcmToken;
  await db.collection(COLLECTION_NAME).doc(uid).set(payload, { merge: true });
}

export async function deleteSessionMetadata(db, uid) {
  if (!db || !uid) return;
  await db.collection(COLLECTION_NAME).doc(uid).delete().catch(() => {});
}

export async function deleteDuplicatePhoneSessions(db, activeUid, phoneHash) {
  if (!db || !activeUid || !phoneHash) return 0;
  const snap = await db.collection(COLLECTION_NAME).get();
  let removed = 0;
  const deletions = [];
  snap.forEach((doc) => {
    const data = doc.data?.() || {};
    if (doc.id && doc.id !== activeUid && data.phoneHash && data.phoneHash === phoneHash) {
      removed += 1;
      const targetRef = doc.ref || db.collection(COLLECTION_NAME).doc(doc.id);
      deletions.push(targetRef.delete().catch(() => {}));
    }
  });
  await Promise.all(deletions);
  return removed;
}

export async function listStoredBridgeSessionUids(db) {
  if (!db) return [];
  const snap = await db.collection(COLLECTION_NAME).get();
  const uids = [];
  snap.forEach((doc) => {
    if (doc.id) uids.push(doc.id);
  });
  return uids;
}

export async function listStoredBridgeSessionDocs(db) {
  if (!db) return [];
  const snap = await db.collection(COLLECTION_NAME).get();
  const docs = [];
  snap.forEach((doc) => {
    if (!doc.id) return;
    const data = doc.data?.() || {};
    docs.push({
      uid: doc.id,
      status: String(data.status || data.statusHint || "disconnected"),
      statusHint: String(data.statusHint || data.status || "disconnected"),
      phoneMasked: String(data.phoneMasked || ""),
      installId: String(data.installId || ""),
      sessionId: String(data.sessionId || ""),
      lastHeartbeatAtMs: Number(data.lastHeartbeatAtMs || 0),
      lastSeenAtMs: Number(data.lastSeenAtMs || data.lastHeartbeatAtMs || toEpochMs(data.updatedAt) || 0),
      fcmToken: String(data.fcmToken || ""),
      phoneHash: String(data.phoneHash || ""),
      pairedAtMs: Number(data.pairedAtMs || 0),
      ownerInstanceId: String(data.ownerInstanceId || ""),
      updatedAtMs: toEpochMs(data.updatedAt),
    });
  });
  return docs;
}
