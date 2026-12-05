package com.example.whatsapp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class GuardrailBlockReason {
    NONE,
    EMPTY_CATALOGUE,
    DAILY_CAP_REACHED,
    SENDER_DAILY_CAP,
    COOLDOWN
}

data class GuardrailEvalResult(
    val allowed: Boolean,
    val reason: GuardrailBlockReason = GuardrailBlockReason.NONE,
    val message: String = "",
    val warningMessage: String = ""
)

data class RecentOrderFingerprint(
    val senderKey: String,
    val normalizedItems: String,
    val totalAmountPkr: Long,
    val createdAtMs: Long
)

object WhatsAppGuardrails {
    const val DEFAULT_DAILY_CAP = 500
    const val MIN_DAILY_CAP = 5
    const val MAX_DAILY_CAP = 5000
    const val DEFAULT_PER_SENDER_DAILY_CAP = 50
    const val SENDER_COOLDOWN_MS = 4_000L
    const val DUPLICATE_ORDER_WINDOW_MS = 120_000L

    fun utcDateKey(nowMs: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(Date(nowMs))
    }

    fun clampDailyCap(cap: Int): Int = cap.coerceIn(MIN_DAILY_CAP, MAX_DAILY_CAP)

    fun evaluateAutoReply(
        hasAvailableProducts: Boolean,
        todayAutoReplies: Int,
        dailyReplyCap: Int,
        senderTodayCount: Int,
        lastSenderReplyAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        perSenderDailyCap: Int = DEFAULT_PER_SENDER_DAILY_CAP,
        senderCooldownMs: Long = SENDER_COOLDOWN_MS
    ): GuardrailEvalResult {
        if (!hasAvailableProducts) {
            return GuardrailEvalResult(
                allowed = false,
                reason = GuardrailBlockReason.EMPTY_CATALOGUE,
                message = "Auto-reply paused: add at least 1 available product in Bot Setup first."
            )
        }

        val safeCap = clampDailyCap(dailyReplyCap)
        if (todayAutoReplies >= safeCap) {
            return GuardrailEvalResult(
                allowed = false,
                reason = GuardrailBlockReason.DAILY_CAP_REACHED,
                message = "Daily free-tier cap reached ($todayAutoReplies/$safeCap replies today). Reset or raise cap in Bot Setup."
            )
        }

        if (senderTodayCount >= perSenderDailyCap) {
            return GuardrailEvalResult(
                allowed = false,
                reason = GuardrailBlockReason.SENDER_DAILY_CAP,
                message = "Customer daily reply limit reached ($senderTodayCount/$perSenderDailyCap) to protect your free quota."
            )
        }

        if (lastSenderReplyAtMs > 0L && (nowMs - lastSenderReplyAtMs) in 0 until senderCooldownMs) {
            return GuardrailEvalResult(
                allowed = false,
                reason = GuardrailBlockReason.COOLDOWN,
                message = "Waiting a few seconds before replying to rapid repeat messages."
            )
        }

        val warnAt = ((safeCap * 4) + 4) / 5 // 80% threshold
        val warning = if (todayAutoReplies >= warnAt) {
            "Approaching daily free-tier guardrail ($todayAutoReplies/$safeCap auto-replies used today)."
        } else {
            ""
        }

        return GuardrailEvalResult(
            allowed = true,
            reason = GuardrailBlockReason.NONE,
            message = "",
            warningMessage = warning
        )
    }

    fun isDuplicateRecentOrder(
        recentOrders: List<RecentOrderFingerprint>,
        senderKey: String,
        orderedItemsSummary: String,
        totalAmountPkr: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val normItems = orderedItemsSummary.trim().lowercase()
        if (normItems.isBlank() || totalAmountPkr <= 0L) return false
        return recentOrders.any { recent ->
            recent.senderKey == senderKey &&
                recent.normalizedItems == normItems &&
                recent.totalAmountPkr == totalAmountPkr &&
                (nowMs - recent.createdAtMs) in 0..DUPLICATE_ORDER_WINDOW_MS
        }
    }

    fun isIgnoredWhatsAppSystemText(text: String): Boolean {
        val lower = text.trim().lowercase()
        if (lower.isBlank()) return true
        return lower.contains("new messages") ||
            lower.contains("checking for new messages") ||
            lower.contains("backup in progress") ||
            lower.contains("whatsapp web is currently active") ||
            lower.contains("missed voice call") ||
            lower.contains("missed video call") ||
            lower.contains("incoming voice call") ||
            lower.contains("incoming video call") ||
            lower.contains("this message was deleted") ||
            lower == "photo" ||
            lower == "image" ||
            lower == "sticker" ||
            lower == "voice message"
    }
}
