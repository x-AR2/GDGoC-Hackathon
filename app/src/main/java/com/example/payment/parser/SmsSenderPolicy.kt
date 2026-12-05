package com.example.payment.parser

data class SmsSenderEvaluation(
    val allowedAsEvidence: Boolean,
    val isPersonalMobileNumber: Boolean,
    val looksLikePaymentAlert: Boolean,
    val triggerFakeAlertWarning: Boolean,
    val normalizedSender: String,
    val reason: String
)

/**
 * Pure-Kotlin SMS sender policy:
 * - Allows ONLY official shortcodes / brand sender IDs in the seller's allowlist (defaults: 3737, 8558).
 * - NEVER accepts personal mobile numbers (03XX, +923XX, 923XX) as payment evidence.
 * - Flags personal-number messages containing payment keywords with a Fake Alert Warning.
 */
object SmsSenderPolicy {

    val DEFAULT_OFFICIAL_SENDERS: Set<String> = setOf("3737", "8558")

    private val PAYMENT_ALERT_KEYWORDS = listOf(
        "rs", "pkr", "easypaisa", "jazzcash", "sadapay", "nayapay", "raast",
        "received", "credited", "deposited", "transferred", "trx", "tid",
        "transaction", "payment", "a/c", "balance", "wasool"
    )

    fun normalizeSenderId(rawSender: String): String =
        rawSender.trim().uppercase()

    fun isAllowlistedOfficialSender(
        rawSender: String,
        allowlistedSenders: Set<String> = DEFAULT_OFFICIAL_SENDERS
    ): Boolean {
        val clean = normalizeSenderId(rawSender)
        if (clean.isBlank()) return false
        if (TextNormalizerAndHasher.isPersonalPakistaniMobile(clean)) return false
        val normalizedList = allowlistedSenders.map { normalizeSenderId(it) }.toSet()
        return clean in normalizedList
    }

    fun looksLikePaymentAlert(rawBody: String): Boolean {
        if (rawBody.isBlank()) return false
        val lower = rawBody.lowercase()
        var hits = 0
        for (kw in PAYMENT_ALERT_KEYWORDS) {
            if (lower.contains(kw)) {
                hits++
                if (hits >= 2) return true
            }
        }
        return false
    }

    fun evaluateIncomingSms(
        rawSender: String,
        rawBody: String,
        allowlistedSenders: Set<String> = DEFAULT_OFFICIAL_SENDERS
    ): SmsSenderEvaluation {
        val cleanSender = normalizeSenderId(rawSender)
        val isPersonal = TextNormalizerAndHasher.isPersonalPakistaniMobile(rawSender)
        val alertLike = looksLikePaymentAlert(rawBody)

        if (isPersonal) {
            return SmsSenderEvaluation(
                allowedAsEvidence = false,
                isPersonalMobileNumber = true,
                looksLikePaymentAlert = alertLike,
                triggerFakeAlertWarning = alertLike,
                normalizedSender = TextNormalizerAndHasher.maskPhone(rawSender),
                reason = "SMS from personal mobile number is never valid payment evidence."
            )
        }

        if (!isAllowlistedOfficialSender(rawSender, allowlistedSenders)) {
            return SmsSenderEvaluation(
                allowedAsEvidence = false,
                isPersonalMobileNumber = false,
                looksLikePaymentAlert = alertLike,
                triggerFakeAlertWarning = false,
                normalizedSender = cleanSender.take(24),
                reason = "Sender ID '$cleanSender' is not in your allowlist."
            )
        }

        return SmsSenderEvaluation(
            allowedAsEvidence = true,
            isPersonalMobileNumber = false,
            looksLikePaymentAlert = alertLike,
            triggerFakeAlertWarning = false,
            normalizedSender = cleanSender,
            reason = "Official allowlisted SMS sender."
        )
    }
}
