/**
 * Per-seller ban-risk reduction guards:
 * - Daily reply cap (default 500)
 * - Overall replies per minute cap
 * - Per-customer replies per hour cap
 * - Whitelisted phone numbers / JIDs exempt from all rate caps
 * - Randomized 3 to 8 second human-like typing delay
 * - Short per-customer conversation memory (15-minute expiry)
 */
import { normalizeCustomerKey, normalizeWhitelistedNumbers } from "./phoneUtils.js";

function utcDayKey(nowMs = Date.now()) {
  return new Date(nowMs).toISOString().slice(0, 10);
}

export class SellerRateGuard {
  constructor(options = {}) {
    this.dailyCap = Math.max(1, Number(options.dailyCap) || 500);
    this.repliesPerMinCap = Math.max(1, Number(options.repliesPerMinCap) || 25);
    this.customerHourlyCap = Math.max(1, Number(options.customerHourlyCap) || 50);
    this.delayMinMs = Math.max(0, Number(options.delayMinMs ?? 3000));
    this.delayMaxMs = Math.max(this.delayMinMs, Number(options.delayMaxMs ?? 8000));
    this.memoryTtlMs = Math.max(60_000, Number(options.memoryTtlMs) || 15 * 60 * 1000);
    this.maxMemoryTurns = Math.max(2, Number(options.maxMemoryTurns) || 8);
    this.randomFn = typeof options.randomFn === "function" ? options.randomFn : Math.random;
    this.delayFn =
      typeof options.delayFn === "function"
        ? options.delayFn
        : (ms) => new Promise((resolve) => setTimeout(resolve, ms));

    this.dayKey = utcDayKey();
    this.repliesToday = 0;
    this.minuteTimestamps = [];
    this.customerHourMap = new Map();
    this.customerMemory = new Map();
    this.mediaAskedAtMap = new Map();
    this.customerAliases = new Map();
    this.whitelistedKeys = new Set(normalizeWhitelistedNumbers(options.whitelistedNumbers || []));
  }

  /**
   * Replaces the active whitelist of customer phone/JID keys exempt from rate caps.
   */
  setWhitelistedNumbers(rawList = []) {
    this.whitelistedKeys = new Set(normalizeWhitelistedNumbers(rawList));
    return this.getWhitelistedNumbers();
  }

  getWhitelistedNumbers() {
    return Array.from(this.whitelistedKeys);
  }

  isWhitelisted(customerKey) {
    if (this.whitelistedKeys.size === 0) return false;
    const direct = normalizeCustomerKey(customerKey);
    if (direct && this.whitelistedKeys.has(direct)) return true;
    const resolved = this.resolveCustomerKey(customerKey);
    if (resolved && this.whitelistedKeys.has(resolved)) return true;
    if (resolved) {
      for (const entry of this.whitelistedKeys) {
        if (this.resolveCustomerKey(entry) === resolved) return true;
      }
    }
    return false;
  }

  /**
   * Resolves any @lid or phone form to one stable canonical customer key.
   */
  resolveCustomerKey(customerKey) {
    const normalized = normalizeCustomerKey(customerKey);
    if (!normalized) return "";
    let current = normalized;
    const seen = new Set();
    while (this.customerAliases.has(current) && !seen.has(current)) {
      seen.add(current);
      current = this.customerAliases.get(current);
    }
    return current;
  }

  /**
   * Links an alias identifier (such as an @lid JID) to a canonical phone JID and migrates
   * any existing rate-limit, memory, and media-cooldown state so the buyer stays under one key.
   */
  linkCustomerAlias(aliasKey, canonicalKey) {
    const source = normalizeCustomerKey(aliasKey);
    const target = this.resolveCustomerKey(canonicalKey);
    if (!source || !target || source === target) {
      return target || this.resolveCustomerKey(aliasKey);
    }
    if (this.customerAliases.size >= 1000 && !this.customerAliases.has(source)) {
      const oldest = this.customerAliases.keys().next().value;
      if (oldest !== undefined) this.customerAliases.delete(oldest);
    }
    this.customerAliases.set(source, target);

    const aliasHits = this.customerHourMap.get(source);
    if (aliasHits?.length) {
      const targetHits = this.customerHourMap.get(target) || [];
      this.customerHourMap.set(
        target,
        [...targetHits, ...aliasHits].sort((a, b) => a - b)
      );
      this.customerHourMap.delete(source);
    }

    const aliasMem = this.customerMemory.get(source);
    if (aliasMem?.turns?.length) {
      const targetMem = this.customerMemory.get(target);
      const mergedTurns = [...(targetMem?.turns || []), ...aliasMem.turns]
        .sort((a, b) => (a.ts || 0) - (b.ts || 0))
        .slice(-this.maxMemoryTurns);
      this.customerMemory.set(target, {
        updatedAtMs: Math.max(targetMem?.updatedAtMs || 0, aliasMem.updatedAtMs || 0),
        turns: mergedTurns,
      });
      this.customerMemory.delete(source);
    }

    const aliasMediaTs = this.mediaAskedAtMap.get(source);
    if (aliasMediaTs) {
      const targetMediaTs = this.mediaAskedAtMap.get(target) || 0;
      this.mediaAskedAtMap.set(target, Math.max(targetMediaTs, aliasMediaTs));
      this.mediaAskedAtMap.delete(source);
    }

    return target;
  }

  _rollDayIfNeeded(nowMs = Date.now()) {
    const key = utcDayKey(nowMs);
    if (key !== this.dayKey) {
      this.dayKey = key;
      this.repliesToday = 0;
    }
  }

  getStats(nowMs = Date.now()) {
    this._rollDayIfNeeded(nowMs);
    return {
      dayKey: this.dayKey,
      repliesToday: this.repliesToday,
      dailyCap: this.dailyCap,
      repliesPerMinCap: this.repliesPerMinCap,
      customerHourlyCap: this.customerHourlyCap,
      delayMinMs: this.delayMinMs,
      delayMaxMs: this.delayMaxMs,
    };
  }

  /**
   * Updates live reply caps and typing delay bounds at runtime without a bridge restart.
   */
  setBehaviorLimits({
    dailyCap,
    repliesPerMinCap,
    customerHourlyCap,
    delayMinMs,
    delayMaxMs,
  } = {}) {
    if (dailyCap !== undefined && dailyCap !== null && Number.isFinite(Number(dailyCap))) {
      this.dailyCap = Math.min(5000, Math.max(1, Math.round(Number(dailyCap))));
    }
    if (
      repliesPerMinCap !== undefined &&
      repliesPerMinCap !== null &&
      Number.isFinite(Number(repliesPerMinCap))
    ) {
      this.repliesPerMinCap = Math.min(120, Math.max(1, Math.round(Number(repliesPerMinCap))));
    }
    if (
      customerHourlyCap !== undefined &&
      customerHourlyCap !== null &&
      Number.isFinite(Number(customerHourlyCap))
    ) {
      this.customerHourlyCap = Math.min(500, Math.max(1, Math.round(Number(customerHourlyCap))));
    }
    if (delayMinMs !== undefined && delayMinMs !== null && Number.isFinite(Number(delayMinMs))) {
      this.delayMinMs = Math.min(30_000, Math.max(0, Math.round(Number(delayMinMs))));
    }
    if (delayMaxMs !== undefined && delayMaxMs !== null && Number.isFinite(Number(delayMaxMs))) {
      this.delayMaxMs = Math.min(
        60_000,
        Math.max(this.delayMinMs, Math.round(Number(delayMaxMs)))
      );
    } else if (this.delayMaxMs < this.delayMinMs) {
      this.delayMaxMs = this.delayMinMs;
    }
    return this.getStats();
  }

  canSendReply(customerKey, nowMs = Date.now()) {
    this._rollDayIfNeeded(nowMs);

    if (this.isWhitelisted(customerKey)) {
      return { allowed: true, reason: null, whitelisted: true };
    }

    if (this.repliesToday >= this.dailyCap) {
      return { allowed: false, reason: "daily_cap_reached" };
    }

    const minCutoff = nowMs - 60_000;
    this.minuteTimestamps = this.minuteTimestamps.filter((ts) => ts > minCutoff);
    if (this.minuteTimestamps.length >= this.repliesPerMinCap) {
      return { allowed: false, reason: "per_minute_cap_reached" };
    }

    const custId = this.resolveCustomerKey(customerKey);
    if (custId) {
      const hourCutoff = nowMs - 3_600_000;
      const custHits = (this.customerHourMap.get(custId) || []).filter((ts) => ts > hourCutoff);
      if (custHits.length === 0) {
        this.customerHourMap.delete(custId);
      } else {
        this.customerHourMap.set(custId, custHits);
      }
      if (custHits.length >= this.customerHourlyCap) {
        return { allowed: false, reason: "customer_hourly_cap_reached" };
      }
    }

    return { allowed: true, reason: null };
  }

  recordReplySent(customerKey, nowMs = Date.now()) {
    this._rollDayIfNeeded(nowMs);
    if (this.isWhitelisted(customerKey)) {
      return;
    }
    this.repliesToday += 1;
    this.minuteTimestamps.push(nowMs);

    const custId = this.resolveCustomerKey(customerKey);
    if (custId) {
      const hourCutoff = nowMs - 3_600_000;
      const custHits = (this.customerHourMap.get(custId) || []).filter((ts) => ts > hourCutoff);
      custHits.push(nowMs);
      this.customerHourMap.set(custId, custHits);
      if (this.customerHourMap.size > 500) {
        for (const [k, hits] of this.customerHourMap.entries()) {
          if (hits.every((ts) => ts <= hourCutoff)) this.customerHourMap.delete(k);
        }
      }
    }
  }

  computeHumanDelayMs() {
    if (this.delayMaxMs <= this.delayMinMs) return this.delayMinMs;
    const span = this.delayMaxMs - this.delayMinMs;
    const r = Math.min(1, Math.max(0, Number(this.randomFn()) || 0));
    return Math.round(this.delayMinMs + r * span);
  }

  async waitHumanDelay() {
    const ms = this.computeHumanDelayMs();
    if (ms > 0) {
      await this.delayFn(ms);
    }
    return ms;
  }

  getCustomerHistory(customerKey, nowMs = Date.now()) {
    const custId = this.resolveCustomerKey(customerKey);
    if (!custId) return [];
    const entry = this.customerMemory.get(custId);
    if (!entry) return [];
    if (nowMs - entry.updatedAtMs > this.memoryTtlMs) {
      this.customerMemory.delete(custId);
      return [];
    }
    return entry.turns.slice();
  }

  appendCustomerTurn(customerKey, fromCustomer, text, nowMs = Date.now()) {
    const custId = this.resolveCustomerKey(customerKey);
    const clean = String(text || "").trim().slice(0, 500);
    if (!custId || !clean) return;
    const current = this.getCustomerHistory(custId, nowMs);
    current.push({
      fromCustomer: Boolean(fromCustomer),
      text: clean,
      ts: nowMs,
    });
    this.customerMemory.set(custId, {
      updatedAtMs: nowMs,
      turns: current.slice(-this.maxMemoryTurns),
    });
    if (this.customerMemory.size > 500) {
      for (const [k, mem] of this.customerMemory.entries()) {
        if (nowMs - mem.updatedAtMs > this.memoryTtlMs) {
          this.customerMemory.delete(k);
        }
      }
    }
  }

  shouldReplyToMediaOnce(customerKey, nowMs = Date.now()) {
    if (this.isWhitelisted(customerKey)) return true;
    const custId = this.resolveCustomerKey(customerKey);
    if (!custId) return false;
    const last = this.mediaAskedAtMap.get(custId) || 0;
    if (last > 0 && nowMs - last < this.memoryTtlMs) {
      return false;
    }
    this.mediaAskedAtMap.set(custId, nowMs);
    if (this.mediaAskedAtMap.size > 500) {
      for (const [k, ts] of this.mediaAskedAtMap.entries()) {
        if (nowMs - ts >= this.memoryTtlMs) {
          this.mediaAskedAtMap.delete(k);
        }
      }
    }
    return true;
  }
}
