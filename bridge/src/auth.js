/**
 * Firebase ID token authentication and per-UID rate limiting for the bridge HTTP API.
 * The seller UID comes strictly from the verified Firebase ID token, never from request parameters.
 */

export async function authenticateBridgeRequest(req, verifyIdTokenFn) {
  const authHeader = String(req?.headers?.authorization || req?.headers?.Authorization || "").trim();
  if (!authHeader.startsWith("Bearer ")) {
    const err = new Error("Unauthorized: Bearer Firebase ID token is required.");
    err.statusCode = 401;
    throw err;
  }

  const token = authHeader.slice(7).trim();
  if (!token) {
    const err = new Error("Unauthorized: empty Bearer token.");
    err.statusCode = 401;
    throw err;
  }

  if (typeof verifyIdTokenFn !== "function") {
    const err = new Error("Server auth verifier is unavailable.");
    err.statusCode = 500;
    throw err;
  }

  let decoded;
  try {
    decoded = await verifyIdTokenFn(token);
  } catch (verifyErr) {
    const err = new Error(
      verifyErr instanceof Error ? `Unauthorized: ${verifyErr.message}` : "Unauthorized: invalid Firebase ID token."
    );
    err.statusCode = 401;
    throw err;
  }

  const uid = String(decoded?.uid || "").trim();
  if (!uid || uid.length > 128) {
    const err = new Error("Unauthorized: verified token is missing a valid uid.");
    err.statusCode = 401;
    throw err;
  }

  return {
    uid,
    email: typeof decoded?.email === "string" ? decoded.email : null,
  };
}

export function createPerUidRateLimiter({ maxRequests = 45, windowMs = 60_000 } = {}) {
  const buckets = new Map();

  return {
    check(uid, nowMs = Date.now()) {
      const key = String(uid || "");
      if (!key) {
        return { allowed: false, retryAfterSec: 60, remaining: 0 };
      }
      const cutoff = nowMs - windowMs;
      const hits = (buckets.get(key) || []).filter((ts) => ts > cutoff);
      if (hits.length >= maxRequests) {
        const oldest = hits[0] || nowMs;
        const retryAfterSec = Math.max(1, Math.ceil((oldest + windowMs - nowMs) / 1000));
        buckets.set(key, hits);
        return { allowed: false, retryAfterSec, remaining: 0 };
      }
      hits.push(nowMs);
      buckets.set(key, hits);
      if (buckets.size > 500) {
        for (const [k, list] of buckets.entries()) {
          if (list.every((ts) => ts <= cutoff)) buckets.delete(k);
        }
      }
      return {
        allowed: true,
        retryAfterSec: 0,
        remaining: Math.max(0, maxRequests - hits.length),
      };
    },
    reset() {
      buckets.clear();
    },
  };
}
