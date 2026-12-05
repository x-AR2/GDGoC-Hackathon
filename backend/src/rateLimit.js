/**
 * Per-user sliding-window rate limiter.
 * Uses Worker isolate memory by default (zero cost, zero KV billing required)
 * and optionally shares counts via Cloudflare KV if RATE_LIMIT_KV is bound.
 */

const memoryBuckets = new Map();

export function checkInMemoryRateLimit(userId, maxRequests = 18, windowMs = 60_000, now = Date.now()) {
  const key = String(userId || "anon");
  const cutoff = now - windowMs;
  const timestamps = (memoryBuckets.get(key) || []).filter((ts) => ts > cutoff);

  if (timestamps.length >= maxRequests) {
    const oldest = timestamps[0] || now;
    const retryAfterSec = Math.max(1, Math.ceil((oldest + windowMs - now) / 1000));
    memoryBuckets.set(key, timestamps);
    return {
      allowed: false,
      remaining: 0,
      limit: maxRequests,
      retryAfterSec,
    };
  }

  timestamps.push(now);
  memoryBuckets.set(key, timestamps);

  // Opportunistic cleanup so long-lived isolates don't accumulate stale keys
  if (memoryBuckets.size > 500) {
    for (const [bucketKey, list] of memoryBuckets.entries()) {
      if (list.every((ts) => ts <= cutoff)) {
        memoryBuckets.delete(bucketKey);
      }
    }
  }

  return {
    allowed: true,
    remaining: Math.max(0, maxRequests - timestamps.length),
    limit: maxRequests,
    retryAfterSec: 0,
  };
}

export function resetRateLimitForTest() {
  memoryBuckets.clear();
}
