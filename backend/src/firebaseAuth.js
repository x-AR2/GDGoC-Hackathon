/**
 * Verifies Firebase Auth ID tokens (RS256) against Google's official JWK public keys
 * using Web Crypto API (zero paid services, zero native Node dependencies).
 */

const GOOGLE_JWK_URL =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";

let cachedJwks = null;
let cachedJwksExpiresAt = 0;

function base64UrlToUint8Array(b64url) {
  const padded = b64url.replace(/-/g, "+").replace(/_/g, "/") +
    "=".repeat((4 - (b64url.length % 4)) % 4);
  const bin = atob(padded);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) {
    bytes[i] = bin.charCodeAt(i);
  }
  return bytes;
}

function decodeJwtPart(b64url) {
  const bytes = base64UrlToUint8Array(b64url);
  const text = new TextDecoder().decode(bytes);
  return JSON.parse(text);
}

async function fetchGoogleJwks(fetchImpl = fetch) {
  const now = Date.now();
  if (cachedJwks && now < cachedJwksExpiresAt) {
    return cachedJwks;
  }

  const res = await fetchImpl(GOOGLE_JWK_URL, {
    headers: { Accept: "application/json" },
  });
  if (!res.ok) {
    throw new Error(`Failed to fetch Firebase public JWKs (HTTP ${res.status})`);
  }

  const data = await res.json();
  const keys = Array.isArray(data?.keys) ? data.keys : [];
  if (keys.length === 0) {
    throw new Error("Firebase JWK endpoint returned zero public keys");
  }

  const cacheControl = res.headers.get("cache-control") || "";
  const maxAgeMatch = cacheControl.match(/max-age=(\d+)/i);
  const maxAgeSec = maxAgeMatch ? Number.parseInt(maxAgeMatch[1], 10) : 3600;

  cachedJwks = keys;
  cachedJwksExpiresAt = now + Math.max(60, maxAgeSec) * 1000;
  return cachedJwks;
}

export function clearJwkCacheForTest() {
  cachedJwks = null;
  cachedJwksExpiresAt = 0;
}

export async function verifyFirebaseIdToken(token, projectId, options = {}) {
  const fetchImpl = options.fetchImpl || fetch;
  const nowSec = options.nowSec ?? Math.floor(Date.now() / 1000);

  if (!token || typeof token !== "string") {
    throw new Error("Missing Firebase ID token");
  }
  if (!projectId || typeof projectId !== "string") {
    throw new Error("Server FIREBASE_PROJECT_ID is not configured");
  }

  const parts = token.split(".");
  if (parts.length !== 3) {
    throw new Error("Malformed JWT");
  }

  const [headerB64, payloadB64, sigB64] = parts;
  let header;
  let payload;
  try {
    header = decodeJwtPart(headerB64);
    payload = decodeJwtPart(payloadB64);
  } catch {
    throw new Error("Invalid JWT encoding");
  }

  if (header.alg !== "RS256") {
    throw new Error(`Unsupported JWT alg: ${header.alg}`);
  }
  if (!header.kid) {
    throw new Error("JWT header missing kid");
  }

  // Claims checks per Firebase ID Token spec
  const expectedIssuer = `https://securetoken.google.com/${projectId}`;
  if (payload.aud !== projectId) {
    throw new Error(`Token audience mismatch (expected ${projectId})`);
  }
  if (payload.iss !== expectedIssuer) {
    throw new Error(`Token issuer mismatch`);
  }
  if (typeof payload.sub !== "string" || payload.sub.length === 0 || payload.sub.length > 128) {
    throw new Error("Token missing valid subject (sub)");
  }
  if (typeof payload.exp !== "number" || payload.exp <= nowSec - 30) {
    throw new Error("Firebase ID token has expired");
  }
  if (typeof payload.iat !== "number" || payload.iat > nowSec + 300) {
    throw new Error("Token iat is in the future");
  }

  const keys = options.jwks || await fetchGoogleJwks(fetchImpl);
  let jwk = keys.find((k) => k.kid === header.kid);
  if (!jwk && !options.jwks) {
    // Key rotation fallback: force refresh once
    clearJwkCacheForTest();
    const refreshed = await fetchGoogleJwks(fetchImpl);
    jwk = refreshed.find((k) => k.kid === header.kid);
  }
  if (!jwk) {
    throw new Error(`No matching Firebase public key for kid=${header.kid}`);
  }

  const cryptoKey = await crypto.subtle.importKey(
    "jwk",
    jwk,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"]
  );

  const signedBytes = new TextEncoder().encode(`${headerB64}.${payloadB64}`);
  const signatureBytes = base64UrlToUint8Array(sigB64);

  const valid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5",
    cryptoKey,
    signatureBytes,
    signedBytes
  );
  if (!valid) {
    throw new Error("Firebase ID token signature verification failed");
  }

  return {
    uid: payload.sub,
    email: typeof payload.email === "string" ? payload.email : null,
    claims: payload,
  };
}

/**
 * Authenticates a Worker request.
 * In production, requires a valid Firebase Auth ID token (`Authorization: Bearer <idToken>`).
 * Clearly-labeled DEV-ONLY fallback: ONLY allowed when DEV_ALLOW_UNAUTH_LOCAL="true" AND request
 * targets localhost / 127.0.0.1 / 10.0.2.2.
 */
export async function authenticateRequest(request, env, options = {}) {
  const authHeader = request.headers.get("Authorization") || "";
  const token = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";

  if (token) {
    const projectId = (env.FIREBASE_PROJECT_ID || "").trim();
    if (projectId) {
      const verified = await verifyFirebaseIdToken(token, projectId, options);
      return { uid: verified.uid, email: verified.email, authMode: "firebase_id_token" };
    }
    // If FIREBASE_PROJECT_ID is unset AND dev-only local fallback is explicitly enabled:
    if (isDevLocalAllowed(request, env)) {
      const devUid = (request.headers.get("X-Dev-User-Id") || "dev-local-user").trim().slice(0, 64);
      return { uid: devUid || "dev-local-user", email: null, authMode: "dev_unauth_local" };
    }
    throw new Error("FIREBASE_PROJECT_ID is not configured on the Worker");
  }

  if (isDevLocalAllowed(request, env)) {
    const devUid = (request.headers.get("X-Dev-User-Id") || "dev-local-user").trim().slice(0, 64);
    return { uid: devUid || "dev-local-user", email: null, authMode: "dev_unauth_local" };
  }

  throw new Error("Unauthorized: missing Authorization Bearer Firebase ID token");
}

function isDevLocalAllowed(request, env) {
  if (String(env.DEV_ALLOW_UNAUTH_LOCAL || "").toLowerCase() !== "true") {
    return false;
  }
  try {
    const host = new URL(request.url).hostname.toLowerCase();
    return host === "localhost" || host === "127.0.0.1" || host === "10.0.2.2" || host === "::1";
  } catch {
    return false;
  }
}
