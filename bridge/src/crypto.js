import crypto from "node:crypto";

const AES_ALG = "aes-256-gcm";
const IV_LENGTH_BYTES = 12;
const KEY_LENGTH_BYTES = 32;

/**
 * Parses a 32-byte AES-256 key from either 64 hex chars or base64 encoding.
 */
export function parseEncryptionKey(rawKey) {
  const cleaned = String(rawKey || "").trim();
  if (!cleaned) {
    throw new Error("SESSION_ENCRYPTION_KEY is required (32-byte hex or base64 key).");
  }

  if (/^[0-9a-fA-F]{64}$/.test(cleaned)) {
    return Buffer.from(cleaned, "hex");
  }

  const fromB64 = Buffer.from(cleaned, "base64");
  if (fromB64.length === KEY_LENGTH_BYTES) {
    return fromB64;
  }

  throw new Error(
    "SESSION_ENCRYPTION_KEY must decode to exactly 32 bytes (64 hex characters or 44-char base64)."
  );
}

/**
 * JSON replacer/reviver preserving Node Buffers & Uint8Arrays used in Baileys Signal keys & creds.
 */
export const sessionJsonReplacer = (_key, value) => {
  if (Buffer.isBuffer(value)) {
    return { __sakhiBuf: value.toString("base64") };
  }
  if (value && typeof value === "object" && value.type === "Buffer" && Array.isArray(value.data)) {
    return { __sakhiBuf: Buffer.from(value.data).toString("base64") };
  }
  if (value instanceof Uint8Array) {
    return { __sakhiBuf: Buffer.from(value).toString("base64") };
  }
  return value;
};

export const sessionJsonReviver = (_key, value) => {
  if (value && typeof value === "object" && typeof value.__sakhiBuf === "string") {
    return Buffer.from(value.__sakhiBuf, "base64");
  }
  if (value && typeof value === "object" && value.type === "Buffer" && Array.isArray(value.data)) {
    return Buffer.from(value.data);
  }
  return value;
};

export function encryptSessionPayload(payloadObj, keyBuffer) {
  const key = Buffer.isBuffer(keyBuffer) ? keyBuffer : parseEncryptionKey(keyBuffer);
  if (key.length !== KEY_LENGTH_BYTES) {
    throw new Error("Encryption key must be 32 bytes.");
  }

  const iv = crypto.randomBytes(IV_LENGTH_BYTES);
  const cipher = crypto.createCipheriv(AES_ALG, key, iv);
  const plaintext = JSON.stringify(payloadObj ?? {}, sessionJsonReplacer);
  const encrypted = Buffer.concat([cipher.update(plaintext, "utf8"), cipher.final()]);
  const tag = cipher.getAuthTag();

  return JSON.stringify({
    v: 1,
    alg: AES_ALG,
    iv: iv.toString("base64"),
    tag: tag.toString("base64"),
    ciphertext: encrypted.toString("base64"),
  });
}

export function decryptSessionPayload(envelopeInput, keyBuffer) {
  const key = Buffer.isBuffer(keyBuffer) ? keyBuffer : parseEncryptionKey(keyBuffer);
  if (key.length !== KEY_LENGTH_BYTES) {
    throw new Error("Decryption key must be 32 bytes.");
  }

  const envelope =
    typeof envelopeInput === "string" ? JSON.parse(envelopeInput) : envelopeInput;
  if (
    !envelope ||
    envelope.alg !== AES_ALG ||
    typeof envelope.iv !== "string" ||
    typeof envelope.tag !== "string" ||
    typeof envelope.ciphertext !== "string"
  ) {
    throw new Error("Invalid encrypted session envelope.");
  }

  const iv = Buffer.from(envelope.iv, "base64");
  const tag = Buffer.from(envelope.tag, "base64");
  const ciphertext = Buffer.from(envelope.ciphertext, "base64");

  const decipher = crypto.createDecipheriv(AES_ALG, key, iv);
  decipher.setAuthTag(tag);
  const decrypted = Buffer.concat([decipher.update(ciphertext), decipher.final()]).toString("utf8");
  return JSON.parse(decrypted, sessionJsonReviver);
}
