import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import makeWASocket, {
  Browsers,
  DisconnectReason,
  fetchLatestBaileysVersion,
  makeCacheableSignalKeyStore,
  useMultiFileAuthState,
} from "@whiskeysockets/baileys";
import pino from "pino";
import QRCode from "qrcode";
import { runOpenRouterChain } from "../../backend/src/openrouter.js";
import { sanitizeOutput } from "../../backend/src/sanitizer.js";
import { SellerAiResponder } from "./aiResponder.js";
import {
  BridgeFirestoreLogger,
  maskJidLast4,
  previewCustomerText,
} from "./bridgeLogger.js";
import { startBuyerNotificationListener } from "./buyerNotifier.js";
import {
  deleteDuplicatePhoneSessions,
  deleteSessionMetadata,
  hashPhoneForSession,
  listStoredBridgeSessionDocs,
  loadSessionMetadata,
  saveSessionMetadata,
  updateHeartbeatMetadata,
} from "./firestoreSessionStore.js";
import { classifyIncomingMessage, isIgnoredRemoteJid } from "./messageFilters.js";
import {
  extractOrderRefHint,
  findOpenOrderForCustomer,
  looksLikePaymentProofText,
  verifyPaymentProof,
} from "./payments/receiptVerifier.js";
import {
  extractDigitsFromJid,
  maskPhone,
  normalizeCustomerKey,
  normalizePakistaniPhone,
  normalizePhoneJid,
  normalizeWhitelistedNumbers,
  resolveOrderBuyerTargetJid,
  stripJidDeviceSuffix,
} from "./phoneUtils.js";
import { SellerRateGuard } from "./rateGuards.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
export const DEFAULT_AUTH_ROOT_DIR = path.resolve(__dirname, "..", "auth");

const PAIRING_CODE_TTL_MS = 160_000;
const QR_TTL_MS = 55_000;
const QR_ROTATED_TTL_MS = 18_000;
const VERSION_CACHE_TTL_MS = 30 * 60 * 1000;
const VERSION_FETCH_TIMEOUT_MS = 5_000;
const MAX_HANDSHAKE_405_ATTEMPTS = 3;
const STARTUP_RESTORE_STAGGER_MS = 5_000;
const WHATSAPP_SW_URL = "https://web.whatsapp.com/sw.js";
export const WHATSAPP_SW_USER_AGENT = "Mozilla/5.0";
export const FALLBACK_BAILEYS_VERSION = [2, 3000, 1056633114];
export const HANDSHAKE_405_ERROR_MESSAGE =
  "WhatsApp rejected the client handshake (405). The bridge's WhatsApp version is probably outdated.";
const BACKOFF_BASE_MS = 2000;
const BACKOFF_MAX_MS = 60_000;
const CAP_NOTICE_COOLDOWN_MS = 60 * 60 * 1000;

const SAFE_UID_PATTERN = /^[A-Za-z0-9_.-]{1,128}$/;

const baileysLogger = pino({ level: process.env.BAILEYS_LOG_LEVEL || "warn" });

function delay(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function isValidVersionTuple(candidate) {
  return (
    Array.isArray(candidate) &&
    candidate.length >= 3 &&
    candidate.slice(0, 3).every((part) => Number.isSafeInteger(Number(part)) && Number(part) >= 0)
  );
}

function isVersionStrictlyHigher(candidate, baseline) {
  if (!isValidVersionTuple(candidate)) return false;
  if (!isValidVersionTuple(baseline)) return true;
  for (let i = 0; i < 3; i++) {
    const a = Number(candidate[i]);
    const b = Number(baseline[i]);
    if (a > b) return true;
    if (a < b) return false;
  }
  return false;
}

function formatErrorWithCause(err) {
  const message = err?.message || String(err || "unknown error");
  const code = err?.cause?.code || err?.code || "";
  const causeMsg = err?.cause?.message && err.cause.message !== message ? err.cause.message : "";
  const parts = [message];
  if (code) parts.push(`code=${code}`);
  if (causeMsg) parts.push(`cause=${causeMsg}`);
  return parts.join(" ");
}

function serializeDisconnectPayload(lastDisconnect) {
  if (!lastDisconnect || typeof lastDisconnect !== "object") {
    return String(lastDisconnect ?? "");
  }
  const err = lastDisconnect.error;
  const snapshot = {
    date: lastDisconnect.date instanceof Date ? lastDisconnect.date.toISOString() : lastDisconnect.date ?? null,
    error: err
      ? {
          name: err.name || undefined,
          message: err.message || undefined,
          statusCode: err.statusCode ?? undefined,
          isBoom: err.isBoom ?? undefined,
          output: err.output ?? undefined,
          data: err.data ?? undefined,
        }
      : null,
  };
  try {
    return JSON.stringify(snapshot);
  } catch {
    return String(err?.message || err || "unknown disconnect payload");
  }
}

export function classifyDisconnectOutcome(lastDisconnect) {
  const err = lastDisconnect?.error;
  const statusCode = Number(
    err?.output?.statusCode ?? err?.data?.statusCode ?? err?.statusCode ?? 0
  );
  const message = String(err?.message || err || "").toLowerCase();
  const dataText =
    err?.data && typeof err.data === "object"
      ? JSON.stringify(err.data).toLowerCase()
      : String(err?.data || "").toLowerCase();
  const combinedText = `${message} ${dataText}`;

  const isDeviceRemoved = combinedText.includes("device_removed");
  const isLoggedOut =
    statusCode === DisconnectReason.loggedOut ||
    statusCode === 401 ||
    isDeviceRemoved ||
    combinedText.includes("logged out");

  if (isLoggedOut) {
    return {
      statusCode: statusCode || 401,
      isLoggedOut: true,
      fatal: true,
      shouldReconnect: false,
      clearStoredSession: true,
      deleteReason: isDeviceRemoved ? "device_removed" : "logged_out_401",
      reason: "WhatsApp session was logged out or device was removed (401). Link again from Dev screen.",
    };
  }
  if (statusCode === DisconnectReason.restartRequired || statusCode === 515) {
    return {
      statusCode: 515,
      isRestartRequired: true,
      fatal: false,
      shouldReconnect: true,
      immediateReconnect: true,
      clearStoredSession: false,
      reason: "WhatsApp requested restart after pairing (515). Reconnecting immediately.",
    };
  }
  if (statusCode === DisconnectReason.connectionReplaced || statusCode === 440 || message.includes("replaced")) {
    return {
      statusCode: 440,
      isReplaced: true,
      fatal: true,
      shouldReconnect: false,
      clearStoredSession: false,
      reason: "another instance is using this session",
    };
  }
  if (statusCode === 405) {
    return {
      statusCode: 405,
      isHandshake405: true,
      fatal: false,
      shouldReconnect: true,
      clearStoredSession: false,
      invalidateVersion: true,
      reason: HANDSHAKE_405_ERROR_MESSAGE,
    };
  }
  const explicitBanSignal =
    message.includes("banned") ||
    message.includes("restrict") ||
    message.includes("blocked") ||
    message.includes("spam") ||
    message.includes("violation");

  if (
    statusCode === 403 ||
    statusCode === DisconnectReason.forbidden ||
    explicitBanSignal
  ) {
    return {
      statusCode: statusCode || 403,
      fatal: true,
      shouldReconnect: false,
      clearStoredSession: false,
      reason:
        "WhatsApp temporarily restricted or blocked this connection. Stop replying immediately and switch to a spare WhatsApp number.",
    };
  }
  return {
    statusCode,
    fatal: false,
    shouldReconnect: true,
    clearStoredSession: false,
    reason: err?.message ? `Reconnecting after disconnect (${err.message}).` : "Reconnecting to WhatsApp...",
  };
}

export class SessionManager {
  constructor({
    db,
    encryptionKey = null,
    config,
    env = process.env,
    logger = console,
    socketFactory = null,
    responderFactory = null,
    sendFcmFn = null,
    bridgeLogger = null,
    fetchImpl = globalThis.fetch,
    aiRunner = runOpenRouterChain,
    downloadMediaFn = null,
    fetchLatestBaileysVersionFn = fetchLatestBaileysVersion,
    useMultiFileAuthStateFn = useMultiFileAuthState,
    authRootDir = DEFAULT_AUTH_ROOT_DIR,
    startupStaggerMs = STARTUP_RESTORE_STAGGER_MS,
  }) {
    this.db = db;
    this.encryptionKey = encryptionKey;
    this.config = config;
    this.env = env;
    this.logger = logger;
    this.socketFactory = socketFactory;
    this.responderFactory = responderFactory;
    this.sendFcmFn = sendFcmFn;
    this.fetchImpl = fetchImpl;
    this.aiRunner = aiRunner;
    this.downloadMediaFn = downloadMediaFn;
    this.fetchLatestBaileysVersionFn = fetchLatestBaileysVersionFn;
    this.useMultiFileAuthStateFn = useMultiFileAuthStateFn;
    this.authRootDir = path.resolve(authRootDir || DEFAULT_AUTH_ROOT_DIR);
    this.startupStaggerMs = Math.max(0, Number(startupStaggerMs ?? STARTUP_RESTORE_STAGGER_MS));
    this.instanceId = crypto.randomUUID().slice(0, 12);
    this.bridgeLogger = bridgeLogger || new BridgeFirestoreLogger({ db, logger });

    this.sessions = new Map();
    this.shuttingDown = false;
    this._cachedVersion = null;
    this._cachedVersionAtMs = 0;
    this._versionFetchPromise = null;
  }

  _logEvent(uid, fields) {
    return this.bridgeLogger.log(uid, fields);
  }

  _getAuthDir(uid) {
    const cleanUid = String(uid || "").trim();
    if (!cleanUid || cleanUid === "." || cleanUid === ".." || !SAFE_UID_PATTERN.test(cleanUid)) {
      throw new Error("Invalid seller uid for auth directory.");
    }
    const resolvedRoot = path.resolve(this.authRootDir);
    const resolvedDir = path.resolve(resolvedRoot, cleanUid);
    if (!resolvedDir.startsWith(`${resolvedRoot}${path.sep}`)) {
      throw new Error("Resolved auth directory escapes auth root.");
    }
    return resolvedDir;
  }

  _ensureAuthDir(uid) {
    const resolvedRoot = path.resolve(this.authRootDir);
    fs.mkdirSync(resolvedRoot, { recursive: true, mode: 0o700 });
    try {
      fs.chmodSync(resolvedRoot, 0o700);
    } catch {
      // Ignore chmod errors on non-POSIX filesystems
    }
    const authDir = this._getAuthDir(uid);
    fs.mkdirSync(authDir, { recursive: true, mode: 0o700 });
    try {
      fs.chmodSync(authDir, 0o700);
    } catch {
      // Ignore chmod errors on non-POSIX filesystems
    }
    return authDir;
  }

  async _deleteAuthFolder(uid, reason) {
    const entry = this.sessions.get(uid);
    if (entry?.credsSaveQueue) {
      await entry.credsSaveQueue.catch(() => {});
    }
    const authDir = this._getAuthDir(uid);
    fs.rmSync(authDir, { recursive: true, force: true });
    if (entry) {
      entry.authState = null;
      entry.saveCreds = null;
    }
    this._logEvent(uid, {
      level: "warn",
      step: "creds_deleted",
      message: `creds_deleted (reason=${reason})`,
      jid: entry?.phoneMasked || "",
    });
  }

  async _fetchSwJsVersion() {
    if (typeof this.fetchImpl !== "function") {
      return { version: null, error: "global fetch is unavailable" };
    }
    try {
      const response = await this.fetchImpl(WHATSAPP_SW_URL, {
        method: "GET",
        headers: {
          "User-Agent": WHATSAPP_SW_USER_AGENT,
        },
        signal: AbortSignal.timeout(VERSION_FETCH_TIMEOUT_MS),
      });
      if (!response?.ok) {
        const statusErr = `HTTP ${response?.status ?? "unknown"} ${response?.statusText || ""}`.trim();
        return { version: null, error: statusErr };
      }
      const body = await response.text();
      const match = String(body || "").match(/client_revision[^0-9]*([0-9]+)/);
      if (!match) {
        return {
          version: null,
          error: `client_revision not found in sw.js body (length=${String(body || "").length})`,
        };
      }
      const revision = Number.parseInt(match[1], 10);
      if (
        !Number.isSafeInteger(revision) ||
        revision <= 1_000_000_000 ||
        revision < FALLBACK_BAILEYS_VERSION[2]
      ) {
        return {
          version: null,
          error: `rejected revision=${revision} (min=${FALLBACK_BAILEYS_VERSION[2]})`,
        };
      }
      return { version: [2, 3000, revision], error: "" };
    } catch (err) {
      return { version: null, error: formatErrorWithCause(err) };
    }
  }

  async _fetchBaileysFallbackVersion() {
    if (typeof this.fetchLatestBaileysVersionFn !== "function") {
      return { version: null, error: "fetchLatestBaileysVersion unavailable" };
    }
    try {
      const res = await Promise.race([
        Promise.resolve().then(() => this.fetchLatestBaileysVersionFn()),
        delay(VERSION_FETCH_TIMEOUT_MS).then(() => {
          throw new Error(`timeout after ${VERSION_FETCH_TIMEOUT_MS}ms`);
        }),
      ]);
      const candidate = res?.version;
      if (!isValidVersionTuple(candidate)) {
        return { version: null, error: "invalid version tuple returned" };
      }
      return { version: candidate.slice(0, 3).map(Number), error: "" };
    } catch (err) {
      return { version: null, error: formatErrorWithCause(err) };
    }
  }

  async _resolveWhatsAppVersion({ forceRefresh = false } = {}) {
    const now = Date.now();
    if (!forceRefresh && this._cachedVersion && now - this._cachedVersionAtMs < VERSION_CACHE_TTL_MS) {
      return { version: [...this._cachedVersion], source: "cache" };
    }

    const runLookup = async () => {
      const [swRes, baileysRes] = await Promise.all([
        this._fetchSwJsVersion(),
        this._fetchBaileysFallbackVersion(),
      ]);
      const swVersion = swRes?.version || null;
      const baileysVersion = baileysRes?.version || null;

      if (!swVersion && swRes?.error) {
        this.logger.warn?.(`[version] sw.js lookup failed: ${swRes.error}`);
      }

      const baseline = swVersion || FALLBACK_BAILEYS_VERSION;
      if (baileysVersion && isVersionStrictlyHigher(baileysVersion, baseline)) {
        this._cachedVersion = [...baileysVersion];
        this._cachedVersionAtMs = Date.now();
        return { version: [...baileysVersion], source: "baileys" };
      }
      if (swVersion) {
        this._cachedVersion = [...swVersion];
        this._cachedVersionAtMs = Date.now();
        return { version: [...swVersion], source: "sw.js" };
      }
      if (!baileysVersion && baileysRes?.error) {
        this.logger.warn?.(`[version] Baileys version lookup failed: ${baileysRes.error}`);
      }
      if (this._cachedVersion) {
        this.logger.warn?.(
          `WhatsApp version lookup failed (sw.js: ${swRes?.error || "unknown"}; baileys: ${baileysRes?.error || "stale"}); using cached version ${this._cachedVersion.join(".")}.`
        );
        return { version: [...this._cachedVersion], source: "cache" };
      }
      this.logger.warn?.(
        `WhatsApp version lookup failed (sw.js: ${swRes?.error || "unknown"}; baileys: ${baileysRes?.error || "stale"}); using fallback version ${FALLBACK_BAILEYS_VERSION.join(".")}.`
      );
      return { version: [...FALLBACK_BAILEYS_VERSION], source: "fallback" };
    };

    if (forceRefresh) {
      const lookupPromise = runLookup();
      this._versionFetchPromise = lookupPromise.finally(() => {
        if (this._versionFetchPromise === lookupPromise) {
          this._versionFetchPromise = null;
        }
      });
      return this._versionFetchPromise;
    }

    if (!this._versionFetchPromise) {
      const lookupPromise = runLookup();
      this._versionFetchPromise = lookupPromise.finally(() => {
        if (this._versionFetchPromise === lookupPromise) {
          this._versionFetchPromise = null;
        }
      });
    }
    return this._versionFetchPromise;
  }

  async _getBaileysVersionFast(options = {}) {
    return this._resolveWhatsAppVersion(options);
  }

  prewarmBaileysVersion() {
    return this._resolveWhatsAppVersion().catch(() => ({
      version: [...FALLBACK_BAILEYS_VERSION],
      source: "fallback",
    }));
  }

  _getOrCreateEntry(uid) {
    let entry = this.sessions.get(uid);
    if (!entry) {
      entry = {
        uid,
        state: "disconnected",
        connectionState: "closed",
        lastStatusCode: 0,
        lastIncomingAtMs: 0,
        lastReplyAtMs: 0,
        lastBotActive: null,
        lastBotActiveSource: "",
        botInstructions: "",
        phoneMasked: "",
        lastError: "",
        currentQr: "",
        qrExpiresAtMs: 0,
        qrRotateCount: 0,
        pairingCode: "",
        pairingCodeExpiresAtMs: 0,
        installId: "",
        sessionId: "",
        lastHeartbeatAtMs: 0,
        fcmToken: "",
        phoneHash: "",
        pairedAtMs: 0,
        socket: null,
        authState: null,
        saveCreds: null,
        credsSaveQueue: Promise.resolve(),
        stopNotifier: null,
        reconnectTimer: null,
        reconnectAttempts: 0,
        handshake405Attempts: 0,
        socketReady: false,
        startQueue: Promise.resolve(),
        startPromise: null,
        readyWaiters: [],
        qrWaiters: [],
        rateGuard: new SellerRateGuard({
          dailyCap: this.config.dailyCap,
          repliesPerMinCap: this.config.repliesPerMinCap,
          customerHourlyCap: this.config.customerHourlyCap,
          delayMinMs: this.config.delayMinMs,
          delayMaxMs: this.config.delayMaxMs,
          memoryTtlMs: this.config.customerMemoryTtlMs,
        }),
        responder: this.responderFactory
          ? this.responderFactory(uid)
          : new SellerAiResponder({
              db: this.db,
              uid,
              env: this.env,
              profileRefreshMs: this.config.profileRefreshMs,
              onProfileUpdated: (profile) => {
                this._applyProfileBehaviorSettings(entry, profile);
              },
            }),
        sendLock: Promise.resolve(),
        chatQueues: new Map(),
        recentMessages: new Map(),
        processedMsgIds: new Set(),
        capNoticeSentAtMap: new Map(),
        lidToPnMap: new Map(),
        msgRetryCache: this._createRetryCache(),
      };
      this.sessions.set(uid, entry);
    }
    return entry;
  }

  _applyProfileBehaviorSettings(entry, profile) {
    if (!entry || !profile) return;
    if (typeof profile.botInstructions === "string") {
      entry.botInstructions = profile.botInstructions;
    }
    if (Array.isArray(profile.whitelistedNumbers)) {
      entry.rateGuard.setWhitelistedNumbers(profile.whitelistedNumbers);
    }
    const hasCustomLimits =
      profile.botDailyCap != null ||
      profile.botRepliesPerMin != null ||
      profile.botCustomerHourlyCap != null ||
      profile.botDelayMinMs != null ||
      profile.botDelayMaxMs != null;
    if (hasCustomLimits) {
      entry.rateGuard.setBehaviorLimits({
        dailyCap: profile.botDailyCap,
        repliesPerMinCap: profile.botRepliesPerMin,
        customerHourlyCap: profile.botCustomerHourlyCap,
        delayMinMs: profile.botDelayMinMs,
        delayMaxMs: profile.botDelayMaxMs,
      });
    }
  }

  _createRetryCache() {
    const store = new Map();
    return {
      get: (k) => store.get(k),
      set: (k, v) => {
        if (store.size > 500) {
          const oldestKey = store.keys().next().value;
          if (oldestKey !== undefined) store.delete(oldestKey);
        }
        store.set(k, v);
      },
      del: (k) => store.delete(k),
      flushAll: () => store.clear(),
    };
  }

  _rememberMessage(entry, msg) {
    const id = msg?.key?.id;
    const jid = msg?.key?.remoteJid;
    if (!id || !jid || !msg?.message) return;
    const cacheKey = `${jid}:${id}`;
    if (entry.recentMessages.size >= 250) {
      const oldestKey = entry.recentMessages.keys().next().value;
      if (oldestKey !== undefined) entry.recentMessages.delete(oldestKey);
    }
    entry.recentMessages.set(cacheKey, msg.message);
  }

  _migrateCapNoticeKey(entry, aliasKey, canonicalKey) {
    const source = normalizeCustomerKey(aliasKey);
    const target = normalizeCustomerKey(canonicalKey);
    if (!source || !target || source === target) return;
    const aliasTs = entry.capNoticeSentAtMap.get(source);
    if (!aliasTs) return;
    const targetTs = entry.capNoticeSentAtMap.get(target) || 0;
    entry.capNoticeSentAtMap.set(target, Math.max(targetTs, aliasTs));
    entry.capNoticeSentAtMap.delete(source);
  }

  _resolveIncomingCustomerContext(entry, key = {}) {
    const remoteJid = String(key?.remoteJid || "").trim();
    const senderPn = normalizePhoneJid(key?.senderPn);
    const cleanLid = remoteJid.toLowerCase().endsWith("@lid")
      ? stripJidDeviceSuffix(remoteJid).toLowerCase()
      : "";

    let knownPn = senderPn;
    if (cleanLid && knownPn) {
      if (entry.lidToPnMap.size >= 1000 && !entry.lidToPnMap.has(cleanLid)) {
        const oldest = entry.lidToPnMap.keys().next().value;
        if (oldest !== undefined) entry.lidToPnMap.delete(oldest);
      }
      entry.lidToPnMap.set(cleanLid, knownPn);
    } else if (cleanLid && !knownPn) {
      knownPn = entry.lidToPnMap.get(cleanLid) || "";
    }

    let customerKey = "";
    if (knownPn && remoteJid) {
      this._migrateCapNoticeKey(entry, remoteJid, knownPn);
      customerKey = entry.rateGuard.linkCustomerAlias(remoteJid, knownPn);
    } else {
      customerKey = entry.rateGuard.resolveCustomerKey(knownPn || remoteJid);
    }

    return {
      remoteJid,
      senderPn: knownPn,
      customerKey: customerKey || remoteJid || "_unknown",
    };
  }

  _enqueueChatTask(entry, remoteJid, fn) {
    const prev = entry.chatQueues.get(remoteJid) || Promise.resolve();
    const next = prev
      .catch(() => {})
      .then(fn)
      .finally(() => {
        if (entry.chatQueues.get(remoteJid) === next) {
          entry.chatQueues.delete(remoteJid);
        }
      });
    entry.chatQueues.set(remoteJid, next);
    return next;
  }

  getActiveSessionCount() {
    let count = 0;
    for (const entry of this.sessions.values()) {
      if (entry.state === "connected" || entry.state === "waiting_for_link") {
        count += 1;
      }
    }
    return count;
  }

  _deriveConnectionState(entry) {
    if (!entry) return "closed";
    if (entry.connectionState === "connected" || entry.connectionState === "connecting" || entry.connectionState === "closed") {
      if (entry.state === "connected") return "connected";
      if (entry.state === "disconnected" || entry.state === "error") return "closed";
      return entry.connectionState;
    }
    if (entry.state === "connected") return "connected";
    if (entry.state === "waiting_for_link") return "connecting";
    return "closed";
  }

  getStatus(uid, { installId = "" } = {}) {
    const cleanInstallId = String(installId || "").trim();
    const activeSessions = this.getActiveSessionCount();
    const entry = this.sessions.get(uid);
    if (!entry) {
      return {
        state: "disconnected",
        connectionState: "closed",
        lastStatusCode: 0,
        activeSessions,
        lastIncomingAtMs: 0,
        lastReplyAtMs: 0,
        botActive: null,
        phoneMasked: "",
        repliesToday: 0,
        dailyCap: this.config.dailyCap,
        lastError: "",
        qr: "",
        qrExpiresAtMs: 0,
        installMatched: true,
        sessionId: "",
      };
    }
    if (cleanInstallId && entry.installId && cleanInstallId !== entry.installId) {
      return {
        state: "disconnected",
        connectionState: "closed",
        lastStatusCode: entry.lastStatusCode || 0,
        activeSessions,
        lastIncomingAtMs: 0,
        lastReplyAtMs: 0,
        botActive: null,
        phoneMasked: "",
        repliesToday: 0,
        dailyCap: this.config.dailyCap,
        lastError: "",
        qr: "",
        qrExpiresAtMs: 0,
        installMatched: false,
        sessionId: "",
      };
    }
    const stats = entry.rateGuard.getStats();
    const hasFreshQr =
      entry.state !== "connected" &&
      Boolean(entry.currentQr) &&
      Date.now() < entry.qrExpiresAtMs - 2_000;
    const resolvedBotActive =
      entry.responder?.shopProfile != null
        ? Boolean(entry.responder.shopProfile.botActive)
        : entry.lastBotActive;
    return {
      state: entry.state,
      connectionState: this._deriveConnectionState(entry),
      lastStatusCode: Number(entry.lastStatusCode || 0),
      activeSessions,
      lastIncomingAtMs: Number(entry.lastIncomingAtMs || 0),
      lastReplyAtMs: Number(entry.lastReplyAtMs || 0),
      botActive: resolvedBotActive,
      phoneMasked: entry.phoneMasked,
      repliesToday: stats.repliesToday,
      dailyCap: stats.dailyCap,
      lastError: entry.lastError,
      qr: hasFreshQr ? entry.currentQr : "",
      qrExpiresAtMs: hasFreshQr ? entry.qrExpiresAtMs : 0,
      installMatched: true,
      sessionId: entry.sessionId || "",
      whitelistedNumbers: entry.rateGuard.getWhitelistedNumbers(),
      botInstructions: String(entry.responder?.shopProfile?.botInstructions ?? entry.botInstructions ?? ""),
      repliesPerMinCap: stats.repliesPerMinCap,
      customerHourlyCap: stats.customerHourlyCap,
      delayMinMs: stats.delayMinMs,
      delayMaxMs: stats.delayMaxMs,
    };
  }

  getHealthSnapshot(uid = null, { installId = "" } = {}) {
    if (uid) {
      const status = this.getStatus(uid, { installId });
      return {
        ok: true,
        service: "sakhisafe-whatsapp-bridge",
        ...status,
      };
    }

    const activeSessions = this.getActiveSessionCount();
    let connectionState = "closed";
    let lastStatusCode = 0;
    let lastIncomingAtMs = 0;
    let lastReplyAtMs = 0;
    let lastError = "";
    let botActive = null;

    for (const entry of this.sessions.values()) {
      const cs = this._deriveConnectionState(entry);
      if (cs === "connected") {
        connectionState = "connected";
      } else if (cs === "connecting" && connectionState !== "connected") {
        connectionState = "connecting";
      }
      if (Number(entry.lastIncomingAtMs || 0) > lastIncomingAtMs) {
        lastIncomingAtMs = Number(entry.lastIncomingAtMs);
      }
      if (Number(entry.lastReplyAtMs || 0) > lastReplyAtMs) {
        lastReplyAtMs = Number(entry.lastReplyAtMs);
      }
      if (entry.lastStatusCode && (!lastStatusCode || cs === "connected" || entry.state === "error")) {
        lastStatusCode = Number(entry.lastStatusCode);
      }
      if (entry.lastError && !lastError) {
        lastError = entry.lastError;
      }
      if (botActive === null) {
        if (entry.responder?.shopProfile != null) {
          botActive = Boolean(entry.responder.shopProfile.botActive);
        } else if (entry.lastBotActive !== null) {
          botActive = Boolean(entry.lastBotActive);
        }
      }
    }

    return {
      ok: true,
      service: "sakhisafe-whatsapp-bridge",
      activeSessions,
      connectionState,
      lastStatusCode,
      lastIncomingAtMs,
      lastReplyAtMs,
      lastError,
      botActive,
    };
  }

  _resolveReadyWaiters(entry, readyOk, err = null) {
    entry.socketReady = readyOk;
    const waiters = entry.readyWaiters.splice(0, entry.readyWaiters.length);
    for (const w of waiters) {
      if (err) w.reject(err);
      else w.resolve(readyOk);
    }
  }

  _resolveQrWaiters(entry, qrValue, err = null) {
    const waiters = entry.qrWaiters.splice(0, entry.qrWaiters.length);
    for (const w of waiters) {
      if (err) w.reject(err);
      else w.resolve(qrValue);
    }
  }

  _waitForSocketReady(entry, timeoutMs = 15_000) {
    if (entry.socketReady) return Promise.resolve(true);
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        const idx = entry.readyWaiters.indexOf(waiter);
        if (idx >= 0) entry.readyWaiters.splice(idx, 1);
        const err = new Error("WhatsApp socket did not become ready in time. Please try again.");
        err.statusCode = 502;
        reject(err);
      }, timeoutMs);

      const waiter = {
        resolve: (val) => {
          clearTimeout(timer);
          resolve(val);
        },
        reject: (err) => {
          clearTimeout(timer);
          reject(err);
        },
      };
      entry.readyWaiters.push(waiter);
    });
  }

  _waitForQr(entry, timeoutMs = 15_000) {
    if (entry.currentQr && Date.now() < entry.qrExpiresAtMs) {
      return Promise.resolve(entry.currentQr);
    }
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        const idx = entry.qrWaiters.indexOf(waiter);
        if (idx >= 0) entry.qrWaiters.splice(idx, 1);
        const err = new Error("Timed out waiting for WhatsApp QR. Please retry.");
        err.statusCode = 504;
        reject(err);
      }, timeoutMs);

      const waiter = {
        resolve: (qr) => {
          clearTimeout(timer);
          resolve(qr);
        },
        reject: (err) => {
          clearTimeout(timer);
          reject(err);
        },
      };
      entry.qrWaiters.push(waiter);
    });
  }

  _cleanupSocket(entry, rejectErr = null) {
    if (entry.reconnectTimer) {
      clearTimeout(entry.reconnectTimer);
      entry.reconnectTimer = null;
    }
    if (entry.stopNotifier) {
      entry.stopNotifier();
      entry.stopNotifier = null;
    }
    if (entry.socket) {
      try {
        entry.socket.ev.removeAllListeners();
        entry.socket.ws?.close?.();
        entry.socket.end?.(undefined);
      } catch {
        // Ignore teardown errors
      }
      entry.socket = null;
    }
    entry.responder?.stopListeners?.();
    entry.socketReady = false;
    entry.currentQr = "";
    entry.qrExpiresAtMs = 0;
    entry.qrRotateCount = 0;
    if (rejectErr) {
      this._resolveReadyWaiters(entry, false, rejectErr);
      this._resolveQrWaiters(entry, "", rejectErr);
    }
  }

  async _startSocket(uid, { forceVersionRefresh = false } = {}) {
    if (this.shuttingDown) return null;
    const entry = this._getOrCreateEntry(uid);
    const run = async () => {
      if (this.shuttingDown) return null;
      return this._startSocketInternal(uid, entry, { forceVersionRefresh });
    };
    const next = entry.startQueue.catch(() => {}).then(run);
    entry.startQueue = next;
    entry.startPromise = next;
    try {
      return await next;
    } finally {
      if (entry.startPromise === next) {
        entry.startPromise = null;
      }
    }
  }

  async _startSocketInternal(uid, entry, { forceVersionRefresh = false } = {}) {
    if (this.shuttingDown) return null;
    this._cleanupSocket(entry, new Error("WhatsApp session restarted."));
    await entry.credsSaveQueue.catch(() => {});

    const authDir = this._ensureAuthDir(uid);
    const credsPresent = fs.existsSync(path.join(authDir, "creds.json"));

    const shouldForceVersion = Boolean(forceVersionRefresh || entry.lastStatusCode === 405);
    const [authBundle, meta, versionInfo] = await Promise.all([
      Promise.resolve()
        .then(() => this.useMultiFileAuthStateFn(authDir))
        .catch((err) => {
          const errMsg = formatErrorWithCause(err);
          entry.state = "error";
          entry.connectionState = "closed";
          entry.lastError = `Failed to load auth state from disk: ${errMsg}`;
          this._logEvent(uid, {
            level: "error",
            step: "auth_load_error",
            message: `Failed to load auth state from disk: ${errMsg}`,
            jid: entry.phoneMasked,
          });
          throw err;
        }),
      loadSessionMetadata(this.db, uid).catch(() => null),
      this._resolveWhatsAppVersion({ forceRefresh: shouldForceVersion }),
    ]);

    const { state, saveCreds } = authBundle;
    entry.authState = state;
    entry.saveCreds = saveCreds;

    if (meta) {
      if (!entry.installId && meta.installId) entry.installId = meta.installId;
      if (!entry.sessionId && meta.sessionId) entry.sessionId = meta.sessionId;
      if (!entry.lastHeartbeatAtMs && meta.lastHeartbeatAtMs) entry.lastHeartbeatAtMs = meta.lastHeartbeatAtMs;
      if (!entry.fcmToken && meta.fcmToken) entry.fcmToken = meta.fcmToken;
      if (!entry.phoneHash && meta.phoneHash) entry.phoneHash = meta.phoneHash;
      if (!entry.pairedAtMs && meta.pairedAtMs) entry.pairedAtMs = meta.pairedAtMs;
    }

    let hadMe = Boolean(state?.creds?.me?.id);
    if (state?.creds?.me?.id) {
      entry.phoneMasked = maskPhone(state.creds.me.id);
    } else if (meta?.phoneMasked) {
      entry.phoneMasked = meta.phoneMasked;
    } else {
      entry.phoneMasked = "";
    }

    this._logEvent(uid, {
      level: "info",
      step: "auth_state",
      message: `auth_state: creds_present=${credsPresent ? "yes" : "no"} me=${hadMe ? "yes" : "no"} source=disk`,
      jid: state?.creds?.me?.id || entry.phoneMasked,
    });

    entry.state = "waiting_for_link";
    entry.connectionState = "connecting";
    entry.lastError = "";
    entry.currentQr = "";
    entry.qrExpiresAtMs = 0;
    entry.qrRotateCount = 0;

    const versionLabel = Array.isArray(versionInfo?.version)
      ? versionInfo.version.join(".")
      : FALLBACK_BAILEYS_VERSION.join(".");
    const versionSource = versionInfo?.source || "fallback";
    this._logEvent(uid, {
      level: versionSource === "fallback" ? "warn" : "info",
      step: "version_resolved",
      message: `Connecting with WhatsApp version ${versionLabel} (source=${versionSource})`,
      jid: entry.phoneMasked,
    });

    const auth = {
      creds: state.creds,
      keys: makeCacheableSignalKeyStore(state.keys, baileysLogger),
    };

    const sock = this.socketFactory
      ? await this.socketFactory({
          auth,
          version: versionInfo.version,
          browser: Browsers.macOS("Desktop"),
          authDir,
        })
      : makeWASocket({
          version: versionInfo.version,
          logger: baileysLogger,
          printQRInTerminal: false,
          browser: Browsers.macOS("Desktop"),
          syncFullHistory: false,
          markOnlineOnConnect: false,
          generateHighQualityLinkPreview: false,
          keepAliveIntervalMs: 25_000,
          connectTimeoutMs: 30_000,
          defaultQueryTimeoutMs: 20_000,
          retryRequestDelayMs: 350,
          msgRetryCounterCache: entry.msgRetryCache,
          getMessage: async (key) => {
            const cacheKey = `${key?.remoteJid || ""}:${key?.id || ""}`;
            return entry.recentMessages.get(cacheKey);
          },
          auth,
        });

    entry.socket = sock;

    sock.ev.on("creds.update", () => {
      if (entry.socket !== sock) return;
      const currentMeId = state?.creds?.me?.id || "";
      if (currentMeId) {
        entry.phoneMasked = maskPhone(currentMeId);
        if (!hadMe) {
          hadMe = true;
          this._logEvent(uid, {
            level: "info",
            step: "pairing_success",
            message: `pairing_success: WhatsApp paired as ${maskJidLast4(currentMeId)}`,
            jid: currentMeId,
          });
        }
      }
      entry.credsSaveQueue = entry.credsSaveQueue
        .catch(() => {})
        .then(() => saveCreds())
        .catch((err) => {
          const errMsg = formatErrorWithCause(err);
          entry.lastError = `Failed to save WhatsApp credentials: ${errMsg}`;
          this._logEvent(uid, {
            level: "error",
            step: "creds_save_error",
            message: `saveCreds failed: ${errMsg}`,
            jid: entry.phoneMasked,
          });
        });
    });

    sock.ev.on("connection.update", async (update) => {
      if (entry.socket !== sock) return;
      const { connection, lastDisconnect, qr } = update || {};

      if (qr) {
        if (state?.creds?.me?.id) {
          entry.currentQr = "";
          entry.qrExpiresAtMs = 0;
          entry.lastError = "qr_with_paired_creds: WhatsApp emitted a QR while paired credentials exist.";
          this._logEvent(uid, {
            level: "error",
            step: "qr_with_paired_creds",
            message: "qr_with_paired_creds: QR emitted while creds.me is set; refusing to display QR",
            jid: state.creds.me.id,
          });
          this._resolveQrWaiters(entry, "", new Error("qr_with_paired_creds"));
        } else {
          const ttlMs = entry.qrRotateCount === 0 ? QR_TTL_MS : QR_ROTATED_TTL_MS;
          entry.qrRotateCount += 1;
          entry.currentQr = qr;
          entry.qrExpiresAtMs = Date.now() + ttlMs;
          entry.state = "waiting_for_link";
          entry.connectionState = "connecting";
          saveSessionMetadata(this.db, uid, {
            status: "waiting_for_link",
            ownerInstanceId: this.instanceId,
            installId: entry.installId,
            sessionId: entry.sessionId,
          }).catch(() => {});
          this._logEvent(uid, {
            level: "info",
            step: "connection_update",
            message: `WhatsApp QR generated (rotation #${entry.qrRotateCount})`,
          });
          this._resolveReadyWaiters(entry, true);
          this._resolveQrWaiters(entry, qr);
        }
      }

      if (connection === "connecting") {
        entry.connectionState = "connecting";
        if (entry.state !== "connected") {
          entry.state = "waiting_for_link";
        }
        this._logEvent(uid, {
          level: "info",
          step: "connection_update",
          message: "WhatsApp connection update: connecting",
          jid: entry.phoneMasked,
        });
        // Delay slightly for noise handshake readiness when connecting unauthenticated
        setTimeout(() => {
          if (entry.socket === sock && !entry.socketReady) {
            this._resolveReadyWaiters(entry, true);
          }
        }, 600);
      }

      if (connection === "open") {
        const nowMs = Date.now();
        entry.state = "connected";
        entry.connectionState = "connected";
        entry.lastStatusCode = 200;
        entry.lastError = "";
        entry.currentQr = "";
        entry.qrExpiresAtMs = 0;
        entry.pairingCode = "";
        entry.pairingCodeExpiresAtMs = 0;
        entry.reconnectAttempts = 0;
        entry.handshake405Attempts = 0;
        if (!entry.sessionId) {
          entry.sessionId = crypto.randomUUID();
        }
        if (!entry.pairedAtMs) {
          entry.pairedAtMs = nowMs;
        }
        entry.lastHeartbeatAtMs = nowMs;
        const connectedJid = sock.user?.id || state?.creds?.me?.id || "";
        if (connectedJid) {
          entry.phoneMasked = maskPhone(connectedJid);
          entry.phoneHash = hashPhoneForSession(connectedJid);
        }
        await saveSessionMetadata(this.db, uid, {
          status: "connected",
          phoneMasked: entry.phoneMasked,
          installId: entry.installId,
          sessionId: entry.sessionId,
          lastHeartbeatAtMs: entry.lastHeartbeatAtMs,
          lastSeenAtMs: nowMs,
          fcmToken: entry.fcmToken,
          phoneHash: entry.phoneHash,
          pairedAtMs: entry.pairedAtMs,
          ownerInstanceId: this.instanceId,
        }).catch(() => {});
        if (entry.phoneHash) {
          await deleteDuplicatePhoneSessions(this.db, uid, entry.phoneHash).catch(() => {});
        }
        this._resolveReadyWaiters(entry, true);

        const maskedConnected = maskJidLast4(connectedJid || entry.phoneMasked) || "***";
        this._logEvent(uid, {
          level: "info",
          step: "connection_update",
          message: `WhatsApp connected as ${maskedConnected}`,
          jid: connectedJid || entry.phoneMasked,
        });

        if (!entry.stopNotifier) {
          entry.stopNotifier = startBuyerNotificationListener({
            db: this.db,
            uid,
            getAllowedEmojis: () => entry.responder.shopProfile?.allowedEmojis || "",
            sendMessageFn: (jid, text) =>
              this._sendWithLidFallback(entry, jid, "", (target) => this._enqueueSend(entry, target, text)),
            rateGuard: entry.rateGuard,
            logger: this.logger,
          });
        }
        entry.responder
          .loadSellerData(true)
          .then((loadedSeller) => {
            entry.lastBotActive = Boolean(loadedSeller?.shopProfile?.botActive);
            entry.lastBotActiveSource = loadedSeller?.source || "firestore";
            this._logEvent(uid, {
              level: "info",
              step: "owner_resolved",
              message: `Profile loaded: botActive=${entry.lastBotActive} (source=${entry.lastBotActiveSource}, catalogue=${loadedSeller?.catalogue?.length || 0})`,
              jid: connectedJid || entry.phoneMasked,
            });
          })
          .catch((err) => {
            this._logEvent(uid, {
              level: "warn",
              step: "owner_resolved",
              message: `Initial seller profile load failed: ${err?.message || err}`,
              jid: connectedJid || entry.phoneMasked,
            });
          });
      }

      if (connection === "close") {
        if (entry.stopNotifier) {
          entry.stopNotifier();
          entry.stopNotifier = null;
        }
        try {
          sock.ev.removeAllListeners();
          sock.ws?.close?.();
          sock.end?.(undefined);
        } catch {
          // Ignore teardown errors
        }
        entry.socket = null;
        entry.socketReady = false;
        entry.currentQr = "";
        entry.qrExpiresAtMs = 0;
        entry.qrRotateCount = 0;
        entry.connectionState = "closed";

        await entry.credsSaveQueue.catch(() => {});

        if (this.shuttingDown) {
          entry.state = "disconnected";
          this._resolveReadyWaiters(entry, false, new Error("Bridge shutting down."));
          this._resolveQrWaiters(entry, "", new Error("Bridge shutting down."));
          return;
        }

        const outcome = classifyDisconnectOutcome(lastDisconnect);
        entry.lastStatusCode = Number(outcome.statusCode || 0);

        if (outcome.isRestartRequired) {
          entry.state = "waiting_for_link";
          entry.connectionState = "connecting";
          entry.lastError = "";
          this._logEvent(uid, {
            level: "info",
            step: "restart_after_pairing",
            message: "restart_after_pairing: Connection closed (status=515); reloading auth state from disk and reconnecting immediately",
            jid: state?.creds?.me?.id || entry.phoneMasked,
          });
          this._startSocket(uid, { forceVersionRefresh: false }).catch((err) => {
            entry.state = "error";
            entry.connectionState = "closed";
            entry.lastError = err?.message || "Restart after 515 failed";
            this._logEvent(uid, {
              level: "error",
              step: "connection_update",
              message: `Restart after 515 failed: ${entry.lastError}`,
              jid: entry.phoneMasked,
            });
          });
          return;
        }

        if (outcome.invalidateVersion) {
          this._cachedVersionAtMs = 0;
        }
        if (outcome.isHandshake405) {
          entry.handshake405Attempts = Number(entry.handshake405Attempts || 0) + 1;
          const payloadJson = serializeDisconnectPayload(lastDisconnect);
          this.logger.warn?.(
            `[session:${uid}] WhatsApp status 405 handshake rejected (attempt ${entry.handshake405Attempts}/${MAX_HANDSHAKE_405_ATTEMPTS}) payload=${payloadJson}`
          );
          this._logEvent(uid, {
            level: "error",
            step: "handshake_405",
            message: `405 attempt ${entry.handshake405Attempts}/${MAX_HANDSHAKE_405_ATTEMPTS}: ${payloadJson}`,
            jid: entry.phoneMasked,
          });
          if (entry.handshake405Attempts >= MAX_HANDSHAKE_405_ATTEMPTS) {
            entry.state = "error";
            entry.connectionState = "closed";
            entry.lastError = HANDSHAKE_405_ERROR_MESSAGE;
            entry.currentQr = "";
            entry.pairingCode = "";
            this._resolveReadyWaiters(entry, false, new Error(HANDSHAKE_405_ERROR_MESSAGE));
            this._resolveQrWaiters(entry, "", new Error(HANDSHAKE_405_ERROR_MESSAGE));
            this._logEvent(uid, {
              level: "error",
              step: "connection_update",
              message: `${HANDSHAKE_405_ERROR_MESSAGE} Stopped after ${MAX_HANDSHAKE_405_ATTEMPTS} attempts.`,
              jid: entry.phoneMasked,
            });
            return;
          }
        }

        if (outcome.clearStoredSession && outcome.isLoggedOut) {
          await this._deleteAuthFolder(uid, outcome.deleteReason || "logged_out_401").catch(() => {});
          await deleteSessionMetadata(this.db, uid).catch(() => {});
        }

        if (outcome.fatal || !outcome.shouldReconnect) {
          entry.state = "error";
          entry.connectionState = "closed";
          entry.lastError = outcome.reason;
          entry.currentQr = "";
          entry.pairingCode = "";
          if (!outcome.clearStoredSession) {
            await saveSessionMetadata(this.db, uid, {
              status: "error",
              ownerInstanceId: this.instanceId,
            }).catch(() => {});
          }
          this._resolveReadyWaiters(entry, false, new Error(outcome.reason));
          this._resolveQrWaiters(entry, "", new Error(outcome.reason));
          this._logEvent(uid, {
            level: "error",
            step: "connection_update",
            message: outcome.isReplaced
              ? "Connection closed (status=440): another instance is using this session. Stopped reconnecting."
              : `Connection closed (status=${entry.lastStatusCode}): ${outcome.reason}`,
            jid: entry.phoneMasked,
          });
          return;
        }

        const hadQrWaiters = entry.qrWaiters.length > 0;
        if (hadQrWaiters) {
          this._resolveReadyWaiters(entry, false, new Error(outcome.reason));
          this._resolveQrWaiters(entry, "", new Error(outcome.reason));
        }

        const expStep = Math.min(entry.reconnectAttempts, 5);
        const jitterMs = Math.floor(Math.random() * 500);
        const waitMs = hadQrWaiters
          ? 500
          : Math.min(BACKOFF_MAX_MS, BACKOFF_BASE_MS * Math.pow(2, expStep) + jitterMs);
        entry.reconnectAttempts += 1;
        entry.lastError = outcome.reason;
        entry.state = "waiting_for_link";
        entry.connectionState = "connecting";
        this._logEvent(uid, {
          level: "warn",
          step: "connection_update",
          message: `Connection closed (status=${entry.lastStatusCode}). Reconnect #${entry.reconnectAttempts} in ${waitMs}ms`,
          jid: entry.phoneMasked,
        });
        const forceVersionOnRetry = Boolean(outcome.isHandshake405 || entry.lastStatusCode === 405);
        entry.reconnectTimer = setTimeout(() => {
          entry.reconnectTimer = null;
          this._startSocket(uid, {
            forceVersionRefresh: forceVersionOnRetry,
          }).catch((err) => {
            entry.state = "error";
            entry.connectionState = "closed";
            entry.lastError = err?.message || "Reconnect failed";
            this._logEvent(uid, {
              level: "error",
              step: "connection_update",
              message: `Reconnect failed: ${entry.lastError}`,
              jid: entry.phoneMasked,
            });
          });
        }, waitMs);
      }
    });

    sock.ev.on("messages.upsert", async (event) => {
      if (entry.socket !== sock) return;
      const msgs = Array.isArray(event?.messages) ? event.messages : [];
      for (const msg of msgs) {
        this._rememberMessage(entry, msg);
        const chatJid = this._resolveIncomingCustomerContext(entry, msg?.key).customerKey;
        this._enqueueChatTask(entry, chatJid, () =>
          this._handleIncomingMessage(entry, msg, event?.type || "notify")
        ).catch((err) => {
          this.logger.error?.(`[session:${uid}] Message handler error: ${err?.message || err}`);
        });
      }
    });

    sock.ev.on("messages.update", async (updates) => {
      if (entry.socket !== sock) return;
      if (!Array.isArray(updates)) return;
      for (const item of updates) {
        const key = item?.key;
        const message = item?.update?.message;
        if (!key || !message) continue;
        const syntheticMsg = {
          key,
          message,
          pushName: item?.update?.pushName || "",
          messageTimestamp: Math.floor(Date.now() / 1000),
        };
        this._rememberMessage(entry, syntheticMsg);
        const chatJid = this._resolveIncomingCustomerContext(entry, key).customerKey;
        this._enqueueChatTask(entry, chatJid, () =>
          this._handleIncomingMessage(entry, syntheticMsg, "notify")
        ).catch((err) => {
          this.logger.error?.(`[session:${uid}] Message update handler error: ${err?.message || err}`);
        });
      }
    });

    return entry;
  }

  async _enqueueSocketMessage(entry, jid, payload) {
    entry.sendLock = entry.sendLock
      .catch(() => {})
      .then(async () => {
        if (entry.state === "waiting_for_link") {
          await this._waitUntilConnected(entry, 8_000);
        }
        const sock = entry.socket;
        if (!sock || entry.state !== "connected") {
          throw new Error("WhatsApp session is not connected.");
        }
        const sentMsg = await sock.sendMessage(jid, payload);
        if (sentMsg) {
          this._rememberMessage(entry, sentMsg);
        }
        sock.sendPresenceUpdate?.("paused", jid)?.catch?.(() => {});
      });
    return entry.sendLock;
  }

  async _enqueueSend(entry, jid, text) {
    const clean = sanitizeOutput(text, entry.responder.shopProfile?.allowedEmojis || "");
    if (!clean) return;
    return this._enqueueSocketMessage(entry, jid, { text: clean });
  }

  async _enqueueSendImage(entry, jid, imageBuffer, caption = "") {
    if (!Buffer.isBuffer(imageBuffer) || imageBuffer.length === 0) return;
    const cleanCaption = sanitizeOutput(caption, entry.responder.shopProfile?.allowedEmojis || "");
    return this._enqueueSocketMessage(entry, jid, {
      image: imageBuffer,
      caption: cleanCaption,
    });
  }

  async _resolveCustomerFallbackJid(sock, remoteJid, senderPn = "", entry = null) {
    const cleanRemote = String(remoteJid || "").trim();
    const normalizedPn = normalizePhoneJid(senderPn);
    if (normalizedPn && normalizedPn !== cleanRemote && !isIgnoredRemoteJid(normalizedPn)) {
      return normalizedPn;
    }
    if (cleanRemote.toLowerCase().endsWith("@lid")) {
      const mappedPn = entry?.lidToPnMap?.get(stripJidDeviceSuffix(cleanRemote).toLowerCase());
      if (mappedPn && mappedPn !== cleanRemote && !isIgnoredRemoteJid(mappedPn)) {
        return mappedPn;
      }
      const pn = await sock?.signalRepository?.lidMapping?.getPNForLID?.(cleanRemote).catch?.(() => null);
      const cleanPn = normalizePhoneJid(pn);
      if (cleanPn && cleanPn !== cleanRemote && !isIgnoredRemoteJid(cleanPn)) {
        return cleanPn;
      }
    }
    return "";
  }

  async _sendWithLidFallback(entry, primaryJid, fallbackJid, sendFn) {
    try {
      await sendFn(primaryJid);
      return primaryJid;
    } catch (primaryErr) {
      if (!entry.socket || entry.state !== "connected") {
        throw primaryErr;
      }
      const resolvedFallback = await this._resolveCustomerFallbackJid(
        entry.socket,
        primaryJid,
        fallbackJid,
        entry
      );
      const canFallback =
        Boolean(resolvedFallback) &&
        resolvedFallback !== primaryJid &&
        primaryJid.toLowerCase().endsWith("@lid");
      if (!canFallback) throw primaryErr;
      this._logEvent(entry.uid, {
        level: "warn",
        step: "lid_fallback",
        message: `lid_fallback primary=${maskJidLast4(primaryJid)} fallback=${maskJidLast4(resolvedFallback)} err=${primaryErr?.message || primaryErr}`,
        jid: resolvedFallback,
      });
      await sendFn(resolvedFallback);
      return resolvedFallback;
    }
  }

  _resolveSellerNotificationJid(entry) {
    const sellerPhoneCheck = normalizePakistaniPhone(entry?.responder?.shopProfile?.whatsappNumber || "");
    const ownDigits = extractDigitsFromJid(entry?.socket?.user?.id || "");
    if (sellerPhoneCheck.ok) return sellerPhoneCheck.jid;
    return ownDigits ? `${ownDigits}@s.whatsapp.net` : "";
  }

  async notifyOwnerEscalation(uid, escalation = {}) {
    const entry = this.sessions.get(uid);
    if (!entry || !entry.socket || entry.state !== "connected") {
      return { sent: false, reason: "session_not_connected" };
    }
    const sellerJid = this._resolveSellerNotificationJid(entry);
    if (!sellerJid) {
      return { sent: false, reason: "missing_seller_jid" };
    }
    const allowedEmojis = entry.responder?.shopProfile?.allowedEmojis || "";
    const orderRef = String(escalation.orderRef || escalation.orderId || "").trim();
    const customerName = String(escalation.customerName || "Customer").trim().slice(0, 60);
    const customerPhone = String(escalation.customerPhone || "").trim().slice(0, 30);
    const issueText = String(escalation.issueText || "").trim().slice(0, 200);
    const sellerMsg = sanitizeOutput(
      `SakhiSafe Customer Issue Alert: ${customerName}${customerPhone ? ` (${customerPhone})` : ""} reported an issue with PAID order ${orderRef}: "${issueText}". Please follow up directly.`,
      allowedEmojis
    );
    try {
      await this._enqueueSend(entry, sellerJid, sellerMsg);
      return { sent: true, sellerJid };
    } catch (err) {
      this.logger.error?.(`[session:${uid}] Owner escalation send failed: ${err?.message || err}`);
      return { sent: false, reason: err?.message || "send_failed" };
    }
  }

  async notifyOrderPaid(uid, orderId, orderData = {}) {
    const entry = this.sessions.get(uid);
    if (!entry || !entry.socket || entry.state !== "connected") {
      return { buyerSent: false, sellerSent: false, reason: "session_not_connected" };
    }

    const allowedEmojis = entry.responder?.shopProfile?.allowedEmojis || "";
    const shopName = sanitizeOutput(entry.responder?.shopProfile?.shopName || "our shop", "") || "our shop";
    const orderRef = String(orderData.orderRef || orderId).trim();
    const amount = Math.round(Number(orderData.amount ?? orderData.totalAmount ?? 0));
    const formattedAmount = amount.toLocaleString("en-US");
    const customerName = String(orderData.customerName || "Customer").trim().slice(0, 60);
    const itemNote = String(orderData.itemNote || "Order items").trim().slice(0, 120);
    const refPart = orderData.paymentRef ? ` (Ref: ${orderData.paymentRef})` : "";

    let buyerSent = false;
    let sellerSent = false;

    const buyerTargetJid = resolveOrderBuyerTargetJid(orderData);

    if (buyerTargetJid) {
      if (orderData.customerJid && orderData.customerJid !== buyerTargetJid) {
        entry.rateGuard.linkCustomerAlias(orderData.customerJid, buyerTargetJid);
      }
      const buyerMsg = sanitizeOutput(
        `Assalam-o-Alaikum ${customerName}! Payment of Rs. ${formattedAmount} PKR for order ${orderRef} at ${shopName} is confirmed PAID${refPart}. Thank you! We are preparing your order.`,
        allowedEmojis
      );
      try {
        await this._sendWithLidFallback(entry, buyerTargetJid, "", (jid) =>
          this._enqueueSend(entry, jid, buyerMsg)
        );
        buyerSent = true;
      } catch (err) {
        this.logger.error?.(`[session:${uid}] Buyer confirmation send failed: ${err?.message || err}`);
      }
    }

    const sellerJid = this._resolveSellerNotificationJid(entry);

    if (sellerJid) {
      const sellerMsg = sanitizeOutput(
        `SakhiSafe Payment Confirmed: Order ${orderRef} (${itemNote}) from ${customerName} for Rs. ${formattedAmount} PKR is now PAID${refPart}.`,
        allowedEmojis
      );
      try {
        await this._enqueueSend(entry, sellerJid, sellerMsg);
        sellerSent = true;
      } catch (err) {
        this.logger.error?.(`[session:${uid}] Seller notification send failed: ${err?.message || err}`);
      }
    }

    return { buyerSent, sellerSent };
  }

  async _waitRemainingHumanDelay(entry, startedAtMs) {
    const targetMs = entry.rateGuard.computeHumanDelayMs();
    const elapsedMs = Math.max(0, Date.now() - startedAtMs);
    const remainingMs = targetMs - elapsedMs;
    if (remainingMs > 0) {
      await entry.rateGuard.delayFn(remainingMs);
    }
  }

  async _waitUntilConnected(entry, maxWaitMs = 25_000) {
    if (entry.state === "connected") return true;
    if (entry.state !== "waiting_for_link") return false;
    const deadline = Date.now() + maxWaitMs;
    while (Date.now() < deadline && !this.shuttingDown) {
      if (entry.state === "connected") return true;
      if (entry.state !== "waiting_for_link") return false;
      await delay(150);
    }
    return entry.state === "connected";
  }

  async _tryHandlePaymentSmsText({
    entry,
    classified,
    sellerState,
    customerKey,
    remoteJid,
    fallbackPhoneJid,
    senderPn,
    nowMs,
    startedAtMs,
    dedupeKey,
  }) {
    if (!looksLikePaymentProofText(classified.text)) {
      return { handled: false };
    }
    const phoneDigits = extractDigitsFromJid(fallbackPhoneJid || senderPn || remoteJid);
    const openOrder = await findOpenOrderForCustomer({
      db: this.db,
      uid: entry.uid,
      customerJids: [remoteJid, fallbackPhoneJid, customerKey].filter(Boolean),
      phoneDigits,
      orderRefHint: extractOrderRefHint(classified.text),
      nowMs,
    });
    if (!openOrder) {
      return { handled: false };
    }

    const result = await verifyPaymentProof({
      db: this.db,
      uid: entry.uid,
      shopProfile: sellerState.shopProfile,
      order: { id: openOrder.orderId, ...openOrder.orderData },
      smsText: classified.text,
      senderHint: phoneDigits,
      source: "WHATSAPP_CHAT",
      env: this.env,
      fetchImpl: this.fetchImpl,
      aiRunner: this.aiRunner,
      sessionManager: this,
      logger: this.logger,
    });

    if (result.outcome === "ai_unavailable") {
      return { handled: false };
    }

    const allowedEmojis = sellerState.shopProfile?.allowedEmojis || "";
    if (result.outcome === "paid") {
      if (result.buyerNotified) {
        return { handled: true, replySent: true, targetJid: remoteJid, replyText: result.summaryEn };
      }
      const confirmText = sanitizeOutput(
        `Assalam-o-Alaikum! ${result.summaryEn} Order ${result.orderRef} is now confirmed PAID.`,
        allowedEmojis
      );
      const target = await this._sendWithLidFallback(entry, remoteJid, fallbackPhoneJid, (jid) =>
        this._enqueueSend(entry, jid, confirmText)
      );
      return { handled: true, replySent: true, targetJid: target, replyText: confirmText };
    }

    const linkLine = openOrder.orderData?.paymentLink
      ? `\n\nCheckout & on-site verification link: ${openOrder.orderData.paymentLink}`
      : "";
    const cleanReply = sanitizeOutput(`${result.summaryEn}${linkLine}`, allowedEmojis);
    await this._waitRemainingHumanDelay(entry, startedAtMs);
    if (entry.state !== "connected") {
      if (dedupeKey) entry.processedMsgIds.delete(dedupeKey);
      return { handled: true, replySent: false };
    }
    const target = await this._sendWithLidFallback(entry, remoteJid, fallbackPhoneJid, (jid) =>
      this._enqueueSend(entry, jid, cleanReply)
    );
    return { handled: true, replySent: true, targetJid: target, replyText: cleanReply };
  }

  async _handleIncomingMessage(entry, msg, upsertType) {
    const rawKey = msg?.key || {};
    const rawJid = String(rawKey.remoteJid || "").trim();
    const rawFromMe = Boolean(rawKey.fromMe);
    const safeType = String(upsertType || "notify");

    const classified = classifyIncomingMessage(msg, safeType);
    if (classified.action === "ignore") {
      const isNoisySystemEvent =
        classified.reason === "protocol_or_reaction" ||
        classified.reason === "stub_event" ||
        rawJid.toLowerCase() === "status@broadcast";
      if (!isNoisySystemEvent) {
        const jidDomain = rawJid.includes("@") ? rawJid.split("@")[1] : "unknown";
        this._logEvent(entry.uid, {
          level: "info",
          step: "upsert_received",
          message: `messages.upsert type=${safeType} fromMe=${rawFromMe} domain=${jidDomain} ignored=${classified.reason}`,
          jid: rawJid,
        });
      }
      return;
    }

    const { remoteJid, senderPn, pushName, key } = classified;
    const msgId = String(key?.id || "").trim();
    const dedupeKey = msgId ? `${remoteJid}:${msgId}` : "";
    if (dedupeKey && entry.processedMsgIds.has(dedupeKey)) {
      this._logEvent(entry.uid, {
        level: "info",
        step: "upsert_received",
        message: `Duplicate message skipped (type=${safeType})`,
        jid: remoteJid,
      });
      return;
    }

    const nowMs = Date.now();
    entry.lastIncomingAtMs = nowMs;
    const jidKind = remoteJid.toLowerCase().endsWith("@lid") ? "@lid" : "@s.whatsapp.net";
    const textPreview = classified.action === "text" ? previewCustomerText(classified.text) : "[media]";
    this._logEvent(entry.uid, {
      level: "info",
      step: "upsert_received",
      message: `messages.upsert type=${safeType} fromMe=false kind=${classified.action} (${jidKind}) preview="${textPreview}"`,
      jid: remoteJid,
    });

    if (entry.state !== "connected") {
      const opened = await this._waitUntilConnected(entry, 25_000);
      if (!opened) {
        this._logEvent(entry.uid, {
          level: "warn",
          step: "session_not_connected",
          message: `Dropped incoming ${classified.action}: session state=${entry.state}`,
          jid: remoteJid,
        });
        return;
      }
    }

    const sellerState = await entry.responder.loadSellerData(false, nowMs);
    const botActive = Boolean(sellerState.shopProfile?.botActive);
    const botSource = sellerState.source || "firestore";
    entry.lastBotActive = botActive;
    entry.lastBotActiveSource = botSource;

    this._logEvent(entry.uid, {
      level: botActive ? "info" : "warn",
      step: "owner_resolved",
      message: `Owner=${entry.uid.slice(0, 8)} botActive=${botActive} source=${botSource}${botActive ? "" : " (reply skipped: bot is OFF)"}`,
      jid: remoteJid,
    });

    if (!botActive) {
      return;
    }

    const customerCtx = this._resolveIncomingCustomerContext(entry, key);
    const fallbackPhoneJid = await this._resolveCustomerFallbackJid(
      entry.socket,
      remoteJid,
      senderPn || customerCtx.senderPn,
      entry
    );
    if (fallbackPhoneJid) {
      if (remoteJid.toLowerCase().endsWith("@lid")) {
        entry.lidToPnMap.set(stripJidDeviceSuffix(remoteJid).toLowerCase(), fallbackPhoneJid);
      }
      this._migrateCapNoticeKey(entry, remoteJid, fallbackPhoneJid);
    }
    const customerKey = fallbackPhoneJid
      ? entry.rateGuard.linkCustomerAlias(remoteJid, fallbackPhoneJid)
      : customerCtx.customerKey;

    this._applyProfileBehaviorSettings(entry, sellerState.shopProfile);

    const cap = entry.rateGuard.canSendReply(customerKey, nowMs);
    if (!cap.allowed) {
      this._logEvent(entry.uid, {
        level: "warn",
        step: "rate_guard",
        message: `Reply skipped due to ${cap.reason}`,
        jid: remoteJid,
      });
      if (cap.reason === "customer_hourly_cap_reached" || cap.reason === "daily_cap_reached") {
        const lastNoticeMs = entry.capNoticeSentAtMap.get(customerKey) || 0;
        if (nowMs - lastNoticeMs >= CAP_NOTICE_COOLDOWN_MS && entry.state === "connected") {
          if (entry.capNoticeSentAtMap.size >= 500 && !entry.capNoticeSentAtMap.has(customerKey)) {
            const oldestJid = entry.capNoticeSentAtMap.keys().next().value;
            if (oldestJid !== undefined) entry.capNoticeSentAtMap.delete(oldestJid);
          }
          entry.capNoticeSentAtMap.set(customerKey, nowMs);
          if (dedupeKey) entry.processedMsgIds.add(dedupeKey);
          const ownerNum = String(sellerState.shopProfile?.whatsappNumber || "").trim();
          const noticeText = ownerNum
            ? `Assalam-o-Alaikum! I've hit my quick-reply limit for a bit, please message the owner at ${ownerNum} or check back shortly!`
            : "Assalam-o-Alaikum! I've hit my quick-reply limit for a bit, the shop owner will reply to you shortly!";
          await this._sendWithLidFallback(entry, remoteJid, fallbackPhoneJid, (jid) =>
            this._enqueueSend(entry, jid, noticeText)
          ).catch(() => {});
        }
      }
      return;
    }

    if (dedupeKey) {
      if (entry.processedMsgIds.size >= 500) {
        const oldestKey = entry.processedMsgIds.keys().next().value;
        if (oldestKey !== undefined) entry.processedMsgIds.delete(oldestKey);
      }
      entry.processedMsgIds.add(dedupeKey);
    }

    const startedAtMs = Date.now();
    let replySent = false;
    let activeTargetJid = remoteJid;

    try {
      let customerTextInput = String(classified.text || classified.caption || "").trim();

      // WhatsApp chat picture receipt detection is disabled: buyers complete and verify payments on the checkout portal.
      if (classified.action === "media" || (classified.hasImage && !customerTextInput)) {
        if (!entry.rateGuard.shouldReplyToMediaOnce(customerKey, nowMs)) {
          this._logEvent(entry.uid, {
            level: "info",
            step: "rate_guard",
            message: "Skipped repeat media prompt within cooldown window",
            jid: remoteJid,
          });
          return;
        }

        const phoneDigits = extractDigitsFromJid(fallbackPhoneJid || senderPn || remoteJid);
        const openOrder = await findOpenOrderForCustomer({
          db: this.db,
          uid: entry.uid,
          customerJids: [remoteJid, fallbackPhoneJid, customerKey].filter(Boolean),
          phoneDigits,
          orderRefHint: "",
          nowMs,
        }).catch(() => null);

        const rawMediaReply = openOrder?.orderData?.paymentLink
          ? `Assalam-o-Alaikum! You can pay for order ${openOrder.orderData.orderRef || openOrder.orderId} securely right here (auto-verified): ${openOrder.orderData.paymentLink}`
          : "Assalam-o-Alaikum! Could you send your question or item name as text? I'd be happy to help!";
        const askText = sanitizeOutput(rawMediaReply, sellerState.shopProfile.allowedEmojis || "");
        entry.socket?.readMessages?.([key])?.catch?.(() => {});
        entry.socket?.sendPresenceUpdate?.("composing", remoteJid)?.catch?.(() => {});
        await this._waitRemainingHumanDelay(entry, startedAtMs);
        if (entry.state !== "connected") {
          if (dedupeKey) entry.processedMsgIds.delete(dedupeKey);
          this._logEvent(entry.uid, {
            level: "warn",
            step: "send_error",
            message: `Media reply aborted: socket state=${entry.state}`,
            jid: remoteJid,
          });
          return;
        }
        activeTargetJid = await this._sendWithLidFallback(entry, remoteJid, fallbackPhoneJid, (jid) =>
          this._enqueueSend(entry, jid, askText)
        );
        replySent = true;
        const sentAtMs = Date.now();
        entry.lastReplyAtMs = sentAtMs;
        entry.rateGuard.recordReplySent(customerKey, sentAtMs);
        this._logEvent(entry.uid, {
          level: "info",
          step: "reply_sent",
          message: `Media prompt reply sent to ${maskJidLast4(activeTargetJid)}`,
          jid: activeTargetJid,
        });
        return;
      }

      if (customerTextInput) {
        const smsOutcome = await this._tryHandlePaymentSmsText({
          entry,
          classified: { ...classified, text: customerTextInput },
          sellerState,
          customerKey,
          remoteJid,
          fallbackPhoneJid,
          senderPn,
          nowMs,
          startedAtMs,
          dedupeKey,
        });
        if (smsOutcome.handled) {
          if (smsOutcome.replySent) {
            replySent = true;
            activeTargetJid = smsOutcome.targetJid || remoteJid;
            const sentAtMs = Date.now();
            entry.lastReplyAtMs = sentAtMs;
            entry.rateGuard.recordReplySent(customerKey, sentAtMs);
            entry.rateGuard.appendCustomerTurn(customerKey, true, customerTextInput, sentAtMs);
            entry.rateGuard.appendCustomerTurn(
              customerKey,
              false,
              smsOutcome.replyText || "Payment SMS checked.",
              sentAtMs
            );
          }
          return;
        }
      }

      // Acknowledge receipt & show typing immediately while AI generates the reply.
      entry.socket?.readMessages?.([key])?.catch?.(() => {});
      entry.socket?.sendPresenceUpdate?.("composing", remoteJid)?.catch?.(() => {});

      const history = entry.rateGuard.getCustomerHistory(customerKey, nowMs);
      const aiReply = await entry.responder.handleCustomerText({
        remoteJid,
        senderPhoneJid: fallbackPhoneJid || senderPn || "",
        customerName: pushName,
        text: customerTextInput,
        history,
        nowMs,
        onLog: ({ level, step, message }) => {
          this._logEvent(entry.uid, {
            level,
            step,
            message,
            jid: remoteJid,
          });
        },
      });

      if (!aiReply.shouldReply || !aiReply.replyText) {
        this._logEvent(entry.uid, {
          level: "warn",
          step: "ai_result",
          message: `Responder declined reply (reason=${aiReply.reason || "empty_reply"})`,
          jid: remoteJid,
        });
        entry.socket?.sendPresenceUpdate?.("paused", remoteJid)?.catch?.(() => {});
        return;
      }

      await this._waitRemainingHumanDelay(entry, startedAtMs);

      if (entry.state !== "connected") {
        const reconnected = await this._waitUntilConnected(entry, 8_000);
        if (!reconnected) {
          if (dedupeKey) entry.processedMsgIds.delete(dedupeKey);
          this._logEvent(entry.uid, {
            level: "warn",
            step: "send_error",
            message: `Reply aborted after AI: session not connected (state=${entry.state})`,
            jid: remoteJid,
          });
          return;
        }
      }

      const dispatchReply = async () => {
        if (aiReply.orderCreated?.paymentLink) {
          const createdOrder = aiReply.orderCreated;
          try {
            const qrPng = await QRCode.toBuffer(createdOrder.paymentLink, {
              type: "png",
              width: 512,
              margin: 2,
              errorCorrectionLevel: "M",
            });
            return await this._sendWithLidFallback(entry, remoteJid, fallbackPhoneJid, (jid) =>
              this._enqueueSendImage(entry, jid, qrPng, aiReply.replyText)
            );
          } catch (qrErr) {
            if (!entry.socket || entry.state !== "connected") {
              throw qrErr;
            }
            this.logger.warn?.(
              `[session:${entry.uid}] Payment QR image failed for ${createdOrder.orderRef}; sending order summary + link as text instead (${qrErr?.message || qrErr})`
            );
          }
        }
        return await this._sendWithLidFallback(entry, remoteJid, fallbackPhoneJid, (jid) =>
          this._enqueueSend(entry, jid, aiReply.replyText)
        );
      };

      try {
        activeTargetJid = await dispatchReply();
      } catch (sendErr) {
        const recovered = await this._waitUntilConnected(entry, 6_000);
        if (!recovered) throw sendErr;
        activeTargetJid = await dispatchReply();
      }
      replySent = true;
      const sentAtMs = Date.now();
      entry.lastReplyAtMs = sentAtMs;
      this._logEvent(entry.uid, {
        level: "info",
        step: "reply_sent",
        message: `Reply sent (${aiReply.modelUsed || "bot"}) to ${maskJidLast4(activeTargetJid)}`,
        jid: activeTargetJid,
      });

      entry.rateGuard.recordReplySent(customerKey, sentAtMs);
      entry.rateGuard.appendCustomerTurn(customerKey, true, customerTextInput || classified.text, sentAtMs);
      entry.rateGuard.appendCustomerTurn(customerKey, false, aiReply.replyText, sentAtMs);

      if (aiReply.escalateToOwner) {
        await this.notifyOwnerEscalation(entry.uid, aiReply.escalateToOwner).catch(() => {});
      }
    } catch (err) {
      entry.socket?.sendPresenceUpdate?.("paused", remoteJid)?.catch?.(() => {});
      entry.lastError = err?.message || String(err);
      this._logEvent(entry.uid, {
        level: "error",
        step: "send_error",
        message: `Message reply error: ${err?.message || err}`,
        jid: remoteJid,
      });
      if (!replySent && classified.action === "text" && entry.state === "connected") {
        const fallbackText = sanitizeOutput(
          "Assalam-o-Alaikum! Thank you for messaging us. The shop owner will reply to you shortly.",
          sellerState.shopProfile?.allowedEmojis || ""
        );
        if (fallbackText) {
          try {
            activeTargetJid = await this._sendWithLidFallback(entry, remoteJid, fallbackPhoneJid, (jid) =>
              this._enqueueSend(entry, jid, fallbackText)
            );
            replySent = true;
            const fbSentAtMs = Date.now();
            entry.lastReplyAtMs = fbSentAtMs;
            entry.rateGuard.recordReplySent(customerKey, fbSentAtMs);
            this._logEvent(entry.uid, {
              level: "warn",
              step: "reply_sent",
              message: `Delivered fallback reply to ${maskJidLast4(activeTargetJid)} after error`,
              jid: activeTargetJid,
            });
          } catch (fallbackErr) {
            this._logEvent(entry.uid, {
              level: "error",
              step: "send_error",
              message: `Fallback reply also failed: ${fallbackErr?.message || fallbackErr}`,
              jid: remoteJid,
            });
          }
        }
      }
      if (!replySent) {
        if (dedupeKey) entry.processedMsgIds.delete(dedupeKey);
        throw err;
      }
    }
  }

  _listPairedAuthUidsOnDisk() {
    if (!fs.existsSync(this.authRootDir)) {
      return [];
    }
    const entries = fs.readdirSync(this.authRootDir, { withFileTypes: true });
    const pairedUids = [];
    for (const dirent of entries) {
      if (!dirent.isDirectory()) continue;
      const uid = dirent.name;
      if (!SAFE_UID_PATTERN.test(uid) || uid === "." || uid === "..") continue;
      const credsPath = path.join(this.authRootDir, uid, "creds.json");
      if (!fs.existsSync(credsPath)) {
        this.logger.info?.(`[startup] Skipping unpaired auth folder (no creds.json): ${uid}`);
        continue;
      }
      try {
        const parsed = JSON.parse(fs.readFileSync(credsPath, "utf8"));
        if (parsed?.me?.id) {
          pairedUids.push(uid);
        } else {
          this.logger.info?.(`[startup] Skipping unpaired auth folder (no creds.me): ${uid}`);
        }
      } catch (err) {
        this.logger.error?.(
          `[startup] Unreadable creds.json for ${uid}; skipping without deleting: ${formatErrorWithCause(err)}`
        );
      }
    }
    return pairedUids.sort();
  }

  async startAllStoredSessions() {
    const uids = this._listPairedAuthUidsOnDisk();
    for (let i = 0; i < uids.length; i++) {
      if (this.shuttingDown) break;
      const uid = uids[i];
      if (i > 0 && this.startupStaggerMs > 0) {
        await delay(this.startupStaggerMs);
      }
      try {
        await this._startSocket(uid);
      } catch (err) {
        const entry = this._getOrCreateEntry(uid);
        entry.state = "error";
        entry.lastError = err?.message || "Failed to restore session";
        this.logger.error?.(`[session:${uid}] Startup restore failed: ${entry.lastError}`);
      }
    }
    return uids.length;
  }

  _bindInstallMetadata(entry, installId) {
    const cleanInstallId = String(installId || "").trim();
    if (cleanInstallId) {
      entry.installId = cleanInstallId;
    }
    if (!entry.sessionId) {
      entry.sessionId = crypto.randomUUID();
    }
  }

  async _setBotActiveFalse(uid) {
    if (!this.db || !uid) return;
    await this.db
      .collection("users")
      .doc(uid)
      .collection("shop_profile")
      .doc("config")
      .set(
        {
          botActive: false,
          updatedAt: new Date(),
        },
        { merge: true }
      )
      .catch(() => {});
  }

  async requestPairingCode(uid, rawPhone, { installId = "" } = {}) {
    const phoneCheck = normalizePakistaniPhone(rawPhone);
    if (!phoneCheck.ok) {
      const err = new Error(phoneCheck.error);
      err.statusCode = 400;
      throw err;
    }

    const entry = this._getOrCreateEntry(uid);
    entry.handshake405Attempts = 0;
    this._bindInstallMetadata(entry, installId);

    if (entry.state === "connected") {
      const err = new Error("WhatsApp is already connected for this account. Disconnect first to re-link.");
      err.statusCode = 409;
      throw err;
    }

    if (!entry.socket || Boolean(entry.reconnectTimer) || entry.state === "error" || entry.state === "disconnected") {
      await this._startSocket(uid, {
        forceVersionRefresh: entry.lastStatusCode === 405,
      });
    }

    await this._waitForSocketReady(entry, 15_000);

    let code = "";
    let lastErr = null;
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        if (!entry.socket) {
          await this._startSocket(uid);
          await this._waitForSocketReady(entry, 15_000);
        }
        const rawCode = await entry.socket.requestPairingCode(phoneCheck.normalized);
        code = String(rawCode || "").trim();
        if (code) break;
      } catch (err) {
        lastErr = err;
        if (attempt === 0) {
          await delay(900);
          await this._startSocket(uid).catch(() => {});
          await this._waitForSocketReady(entry, 15_000).catch(() => {});
        }
      }
    }

    if (!code) {
      const err = new Error(
        lastErr?.message || "WhatsApp did not return an 8-character pairing code. Please try again."
      );
      err.statusCode = 502;
      throw err;
    }

    const expiresAtMs = Date.now() + PAIRING_CODE_TTL_MS;
    entry.pairingCode = code;
    entry.pairingCodeExpiresAtMs = expiresAtMs;
    entry.phoneMasked = maskPhone(phoneCheck.normalized);
    entry.lastHeartbeatAtMs = Date.now();
    saveSessionMetadata(this.db, uid, {
      status: "waiting_for_link",
      phoneMasked: entry.phoneMasked,
      installId: entry.installId,
      sessionId: entry.sessionId,
      lastHeartbeatAtMs: entry.lastHeartbeatAtMs,
      ownerInstanceId: this.instanceId,
    }).catch(() => {});
    return { code, expiresAtMs, sessionId: entry.sessionId };
  }

  async requestPairingQr(uid, { forceRefresh = false, installId = "" } = {}) {
    const entry = this._getOrCreateEntry(uid);
    entry.handshake405Attempts = 0;
    this._bindInstallMetadata(entry, installId);

    if (entry.state === "connected") {
      return { qr: "", expiresAtMs: 0, state: "connected", pending: false, sessionId: entry.sessionId || "" };
    }

    const now = Date.now();
    const hasFreshQr = Boolean(entry.socket) && Boolean(entry.currentQr) && now < entry.qrExpiresAtMs - 5_000;
    if (!forceRefresh && hasFreshQr) {
      return {
        qr: entry.currentQr,
        expiresAtMs: entry.qrExpiresAtMs,
        state: entry.state,
        pending: false,
        sessionId: entry.sessionId || "",
      };
    }

    if (entry.startPromise && !forceRefresh) {
      await Promise.race([entry.startPromise.catch(() => {}), delay(4_000)]);
      if (entry.state === "connected") {
        return { qr: "", expiresAtMs: 0, state: "connected", pending: false, sessionId: entry.sessionId || "" };
      }
      if (entry.currentQr && Date.now() < entry.qrExpiresAtMs - 5_000) {
        return {
          qr: entry.currentQr,
          expiresAtMs: entry.qrExpiresAtMs,
          state: entry.state,
          pending: false,
          sessionId: entry.sessionId || "",
        };
      }
    }

    const qrExpired = entry.qrExpiresAtMs > 0 && now >= entry.qrExpiresAtMs - 5_000;
    const shouldStart =
      forceRefresh ||
      (!entry.startPromise &&
        (!entry.socket ||
          Boolean(entry.reconnectTimer) ||
          entry.state === "error" ||
          entry.state === "disconnected" ||
          qrExpired));

    if (shouldStart) {
      await this._startSocket(uid, {
        forceVersionRefresh: entry.lastStatusCode === 405,
      });
    }

    try {
      const qr = await this._waitForQr(entry, 10_000);
      return {
        qr,
        expiresAtMs: entry.qrExpiresAtMs || Date.now() + QR_TTL_MS,
        state: entry.state,
        pending: false,
        sessionId: entry.sessionId || "",
      };
    } catch {
      if (entry.state === "connected") {
        return { qr: "", expiresAtMs: 0, state: "connected", pending: false, sessionId: entry.sessionId || "" };
      }
      if (entry.state === "error") {
        const err = new Error(entry.lastError || "WhatsApp could not start a QR session.");
        err.statusCode = 502;
        throw err;
      }
      if (!entry.startPromise && !entry.socket && !entry.reconnectTimer) {
        this._startSocket(uid).catch((err) => {
          entry.state = "error";
          entry.lastError = err?.message || "Failed to start QR session";
        });
      }
      return {
        qr: "",
        expiresAtMs: 0,
        state: entry.state || "waiting_for_link",
        pending: true,
        sessionId: entry.sessionId || "",
      };
    }
  }

  async recordHeartbeat(uid, { installId = "", fcmToken = "", nowMs = Date.now() } = {}) {
    const cleanInstallId = String(installId || "").trim();
    const cleanFcmToken = String(fcmToken || "").trim();
    const entry = this.sessions.get(uid);
    let storedInstallId = entry?.installId || "";

    if (!entry && this.db) {
      const meta = await loadSessionMetadata(this.db, uid).catch(() => null);
      if (meta) {
        storedInstallId = String(meta.installId || "");
      }
    }

    if (cleanInstallId && storedInstallId && cleanInstallId !== storedInstallId) {
      return {
        ok: false,
        installMatched: false,
        state: "disconnected",
        sessionId: "",
      };
    }

    if (entry) {
      if (cleanInstallId && !entry.installId) entry.installId = cleanInstallId;
      if (cleanFcmToken) entry.fcmToken = cleanFcmToken;
      entry.lastHeartbeatAtMs = nowMs;
      await updateHeartbeatMetadata(this.db, uid, {
        installId: entry.installId,
        lastHeartbeatAtMs: nowMs,
        fcmToken: entry.fcmToken,
      }).catch(() => {});
    } else if (this.db) {
      const docRef = this.db.collection("bridge_sessions").doc(uid);
      const snap = await docRef.get().catch(() => null);
      if (snap?.exists) {
        await updateHeartbeatMetadata(this.db, uid, {
          installId: cleanInstallId && !storedInstallId ? cleanInstallId : undefined,
          lastHeartbeatAtMs: nowMs,
          fcmToken: cleanFcmToken || undefined,
        }).catch(() => {});
      }
    }

    return {
      ok: true,
      installMatched: true,
      state: entry?.state || "disconnected",
      sessionId: entry?.sessionId || "",
      lastHeartbeatAtMs: nowMs,
    };
  }

  async connectSeller(uid, { installId = "" } = {}) {
    const entry = this._getOrCreateEntry(uid);
    this._bindInstallMetadata(entry, installId);
    entry.handshake405Attempts = 0;

    if (entry.state === "connected" && entry.socket) {
      this._logEvent(uid, {
        level: "info",
        step: "connect_requested",
        message: "Connect requested: WhatsApp session is already connected",
        jid: entry.phoneMasked,
      });
      return this.getStatus(uid, { installId });
    }

    const hasLivePendingSocket =
      Boolean(entry.socket) &&
      entry.state === "waiting_for_link" &&
      !entry.reconnectTimer &&
      (!entry.qrExpiresAtMs || Date.now() < entry.qrExpiresAtMs - 2_000);
    if (hasLivePendingSocket) {
      this._logEvent(uid, {
        level: "info",
        step: "connect_requested",
        message: entry.currentQr
          ? "Connect requested while QR is active; reusing current socket and QR"
          : "Connect requested while socket is already connecting; reusing current socket",
        jid: entry.phoneMasked,
      });
      return this.getStatus(uid, { installId });
    }

    if (entry.startPromise) {
      await entry.startPromise.catch(() => {});
      const nowLive =
        Boolean(entry.socket) &&
        (entry.state === "connected" ||
          (entry.state === "waiting_for_link" &&
            !entry.reconnectTimer &&
            (!entry.qrExpiresAtMs || Date.now() < entry.qrExpiresAtMs - 2_000)));
      if (nowLive) {
        return this.getStatus(uid, { installId });
      }
    }

    this._logEvent(uid, {
      level: "info",
      step: "connect_requested",
      message: "Starting WhatsApp socket connection from Dev controls",
      jid: entry.phoneMasked,
    });
    await this._startSocket(uid, {
      forceVersionRefresh: entry.lastStatusCode === 405,
    });
    return this.getStatus(uid, { installId });
  }

  async resetSellerSession(uid, { installId = "" } = {}) {
    const entry = this._getOrCreateEntry(uid);
    entry.processedMsgIds.clear();
    entry.capNoticeSentAtMap.clear();
    entry.lidToPnMap.clear();
    entry.lastIncomingAtMs = 0;
    entry.lastReplyAtMs = 0;
    entry.lastStatusCode = 0;
    entry.handshake405Attempts = 0;
    await this.disconnectSeller(uid, { installId, reason: "reset_session" });
    this._logEvent(uid, {
      level: "warn",
      step: "session_reset",
      message: "WhatsApp bridge session reset and local auth folder wiped",
    });
  }

  async sendTestReply(uid, rawPhone, rawText = "") {
    const entry = this.sessions.get(uid);
    const trimmedPhone = String(rawPhone || "").trim();
    let targetJid = "";
    const pkCheck = normalizePakistaniPhone(trimmedPhone);
    if (pkCheck.ok) {
      targetJid = pkCheck.jid;
    } else {
      const digits = trimmedPhone.replace(/\D+/g, "");
      if (digits.length >= 10 && digits.length <= 15) {
        targetJid = `${digits}@s.whatsapp.net`;
      }
    }
    if (!targetJid) {
      const err = new Error("Enter a valid WhatsApp phone number (e.g. 03001234567 or +923001234567).");
      err.statusCode = 400;
      throw err;
    }
    if (!entry || !entry.socket || entry.state !== "connected") {
      await this._logEvent(uid, {
        level: "error",
        step: "test_reply",
        message: `Test reply failed: WhatsApp session is not connected (state=${entry?.state || "disconnected"})`,
        jid: targetJid,
      });
      const err = new Error("WhatsApp session is not connected. Pair or connect the bridge first.");
      err.statusCode = 409;
      throw err;
    }

    const customText = String(rawText || "").trim().slice(0, 300);
    const bodyText =
      sanitizeOutput(
        customText || "SakhiSafe test reply: WhatsApp bot bridge is connected and working.",
        entry.responder?.shopProfile?.allowedEmojis || ""
      ) || "SakhiSafe test reply: WhatsApp bot bridge is connected and working.";

    try {
      await this._enqueueSend(entry, targetJid, bodyText);
      const sentAtMs = Date.now();
      entry.lastReplyAtMs = sentAtMs;
      await this._logEvent(uid, {
        level: "info",
        step: "test_reply",
        message: `Test reply sent successfully to ${maskJidLast4(targetJid)}`,
        jid: targetJid,
      });
      return {
        targetJidMasked: maskJidLast4(targetJid),
        sentAtMs,
      };
    } catch (err) {
      entry.lastError = err?.message || String(err);
      await this._logEvent(uid, {
        level: "error",
        step: "test_reply",
        message: `Test reply failed: ${err?.message || err}`,
        jid: targetJid,
      });
      const wrapped = new Error(`Failed to send test reply: ${err?.message || err}`);
      wrapped.statusCode = 502;
      throw wrapped;
    }
  }

  async clearSellerLogs(uid) {
    return this.bridgeLogger.clearLogs(uid);
  }

  async updateWhitelistedNumbers(uid, rawNumbers = []) {
    const entry = this._getOrCreateEntry(uid);
    const normalized = normalizeWhitelistedNumbers(rawNumbers);
    entry.rateGuard.setWhitelistedNumbers(normalized);
    if (entry.responder?.shopProfile) {
      entry.responder.shopProfile.whitelistedNumbers = [...normalized];
    }
    if (this.db && typeof this.db.collection === "function") {
      await this.db
        .collection("users")
        .doc(uid)
        .collection("shop_profile")
        .doc("config")
        .set(
          {
            userId: uid,
            whitelistedNumbers: normalized,
            updatedAt: new Date(),
          },
          { merge: true }
        );
    }
    this._logEvent(uid, {
      level: "info",
      step: "whitelist_updated",
      message: `Updated unlimited whitelist (${normalized.length} number${normalized.length === 1 ? "" : "s"})`,
    });
    return normalized;
  }

  async updateBotBehavior(uid, payload = {}) {
    const entry = this._getOrCreateEntry(uid);
    const hasInstructions =
      payload.botInstructions !== undefined && payload.botInstructions !== null;
    const cleanInstructions = hasInstructions
      ? String(payload.botInstructions).trim().slice(0, 600)
      : String(entry.responder?.shopProfile?.botInstructions ?? entry.botInstructions ?? "");

    const updatedLimits = entry.rateGuard.setBehaviorLimits({
      dailyCap: payload.dailyCap ?? payload.botDailyCap,
      repliesPerMinCap: payload.repliesPerMinCap ?? payload.botRepliesPerMin,
      customerHourlyCap: payload.customerHourlyCap ?? payload.botCustomerHourlyCap,
      delayMinMs: payload.delayMinMs ?? payload.botDelayMinMs,
      delayMaxMs: payload.delayMaxMs ?? payload.botDelayMaxMs,
    });

    entry.botInstructions = cleanInstructions;
    if (entry.responder?.shopProfile) {
      entry.responder.shopProfile.botInstructions = cleanInstructions;
      entry.responder.shopProfile.botDailyCap = updatedLimits.dailyCap;
      entry.responder.shopProfile.botRepliesPerMin = updatedLimits.repliesPerMinCap;
      entry.responder.shopProfile.botCustomerHourlyCap = updatedLimits.customerHourlyCap;
      entry.responder.shopProfile.botDelayMinMs = updatedLimits.delayMinMs;
      entry.responder.shopProfile.botDelayMaxMs = updatedLimits.delayMaxMs;
    }

    if (this.db && typeof this.db.collection === "function") {
      await this.db
        .collection("users")
        .doc(uid)
        .collection("shop_profile")
        .doc("config")
        .set(
          {
            userId: uid,
            botInstructions: cleanInstructions,
            botDailyCap: updatedLimits.dailyCap,
            botRepliesPerMin: updatedLimits.repliesPerMinCap,
            botCustomerHourlyCap: updatedLimits.customerHourlyCap,
            botDelayMinMs: updatedLimits.delayMinMs,
            botDelayMaxMs: updatedLimits.delayMaxMs,
            updatedAt: new Date(),
          },
          { merge: true }
        );
    }

    this._logEvent(uid, {
      level: "info",
      step: "behavior_updated",
      message: `Updated bot behavior (dailyCap=${updatedLimits.dailyCap}, delay=${updatedLimits.delayMinMs}-${updatedLimits.delayMaxMs}ms)`,
    });

    return {
      botInstructions: cleanInstructions,
      dailyCap: updatedLimits.dailyCap,
      repliesPerMinCap: updatedLimits.repliesPerMinCap,
      customerHourlyCap: updatedLimits.customerHourlyCap,
      delayMinMs: updatedLimits.delayMinMs,
      delayMaxMs: updatedLimits.delayMaxMs,
    };
  }

  async _stopSessionMetadataOnly(uid) {
    const entry = this._getOrCreateEntry(uid);
    this._cleanupSocket(entry);
    await deleteSessionMetadata(this.db, uid);
    await this._setBotActiveFalse(uid);

    entry.state = "disconnected";
    entry.connectionState = "closed";
    entry.lastStatusCode = 0;
    entry.lastBotActive = false;
    entry.phoneMasked = "";
    entry.lastError = "";
    entry.currentQr = "";
    entry.qrExpiresAtMs = 0;
    entry.pairingCode = "";
    entry.pairingCodeExpiresAtMs = 0;
    entry.reconnectAttempts = 0;
    entry.handshake405Attempts = 0;
    entry.installId = "";
    entry.sessionId = "";
    entry.lastHeartbeatAtMs = 0;
    entry.fcmToken = "";
    entry.phoneHash = "";
    entry.pairedAtMs = 0;
  }

  async disconnectSeller(uid, { installId = "", reason = "disconnect_requested" } = {}) {
    const entry = this._getOrCreateEntry(uid);
    const sock = entry.socket;
    this._cleanupSocket(entry);

    if (sock && typeof sock.logout === "function") {
      await sock.logout().catch(() => {});
    }
    await this._deleteAuthFolder(uid, reason);
    await deleteSessionMetadata(this.db, uid);
    await this._setBotActiveFalse(uid);

    entry.state = "disconnected";
    entry.connectionState = "closed";
    entry.lastStatusCode = 0;
    entry.lastBotActive = false;
    entry.phoneMasked = "";
    entry.lastError = "";
    entry.currentQr = "";
    entry.qrExpiresAtMs = 0;
    entry.pairingCode = "";
    entry.pairingCodeExpiresAtMs = 0;
    entry.reconnectAttempts = 0;
    entry.handshake405Attempts = 0;
    entry.installId = "";
    entry.sessionId = "";
    entry.lastHeartbeatAtMs = 0;
    entry.fcmToken = "";
    entry.phoneHash = "";
    entry.pairedAtMs = 0;

    this._logEvent(uid, {
      level: "info",
      step: "disconnected",
      message: "WhatsApp session disconnected and local auth credentials removed",
    });
  }

  async reapStaleSessions({
    nowMs = Date.now(),
    ttlMs = this.config.sessionTtlMs || 7 * 86_400_000,
    sendFcmFn = this.sendFcmFn,
  } = {}) {
    if (!this.db) {
      return { checked: 0, reaped: 0, reasons: [] };
    }
    const storedDocs = await listStoredBridgeSessionDocs(this.db).catch(() => []);
    const byUid = new Map(storedDocs.map((d) => [d.uid, d]));
    for (const [uid, entry] of this.sessions.entries()) {
      if (!byUid.has(uid) && (entry.state === "connected" || entry.state === "waiting_for_link")) {
        byUid.set(uid, {
          uid,
          lastHeartbeatAtMs: entry.lastHeartbeatAtMs || 0,
          updatedAtMs: entry.lastHeartbeatAtMs || entry.pairedAtMs || 0,
          pairedAtMs: entry.pairedAtMs || 0,
          fcmToken: entry.fcmToken || "",
        });
      }
    }

    let checked = 0;
    let reaped = 0;
    const reasons = [];

    for (const doc of byUid.values()) {
      checked += 1;
      const memEntry = this.sessions.get(doc.uid);
      const lastActivityMs = Math.max(
        Number(memEntry?.lastHeartbeatAtMs || 0),
        Number(doc.lastHeartbeatAtMs || 0),
        Number(doc.updatedAtMs || 0),
        Number(memEntry?.pairedAtMs || 0),
        Number(doc.pairedAtMs || 0)
      );

      if (lastActivityMs > 0 && nowMs - lastActivityMs > ttlMs) {
        this.logger.info?.(
          `[reaper] Reaping stale WhatsApp session uid=${doc.uid} (inactiveMs=${nowMs - lastActivityMs} > ttlMs=${ttlMs})`
        );
        await this._stopSessionMetadataOnly(doc.uid).catch(() => {});
        reaped += 1;
        reasons.push({ uid: doc.uid, reason: "stale_ttl_exceeded" });
        continue;
      }

      const token = String(memEntry?.fcmToken || doc.fcmToken || "").trim();
      if (token && typeof sendFcmFn === "function") {
        try {
          await sendFcmFn({
            token,
            data: { type: "sakhisafe_install_probe" },
            android: { priority: "normal" },
          });
        } catch (err) {
          const code = String(err?.code || err?.errorInfo?.code || "").toUpperCase();
          const msg = String(err?.message || "").toUpperCase();
          const status = Number(err?.statusCode || err?.status || 0);
          const isUninstalled =
            code.includes("UNREGISTERED") ||
            code.includes("NOT_FOUND") ||
            code.includes("REGISTRATION-TOKEN-NOT-REGISTERED") ||
            msg.includes("UNREGISTERED") ||
            msg.includes("NOT_FOUND") ||
            msg.includes("REQUESTED ENTITY WAS NOT FOUND") ||
            status === 404 ||
            status === 410;
          if (isUninstalled) {
            this.logger.info?.(
              `[reaper] Reaping uninstalled app WhatsApp session uid=${doc.uid} via FCM token rejection (${code || status})`
            );
            await this._stopSessionMetadataOnly(doc.uid).catch(() => {});
            reaped += 1;
            reasons.push({ uid: doc.uid, reason: "fcm_unregistered" });
          } else {
            this.logger.warn?.(
              `[reaper] Ignoring transient FCM probe failure for uid=${doc.uid}: ${err?.message || err}`
            );
          }
        }
      }
    }

    return { checked, reaped, reasons };
  }

  async shutdown() {
    this.shuttingDown = true;
    const shutdownErr = new Error("Bridge shutting down.");
    for (const entry of this.sessions.values()) {
      this._cleanupSocket(entry, shutdownErr);
      if (entry.credsSaveQueue) {
        await entry.credsSaveQueue.catch(() => {});
      }
    }
  }
}
