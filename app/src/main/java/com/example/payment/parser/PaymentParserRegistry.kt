package com.example.payment.parser

import com.example.data.EvidenceSource
import com.example.data.EvidenceStrength
import com.example.data.ParserConfidence
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

interface PaymentParser {
    val id: String
    val version: Int
    val providerId: String
    val usesRealFixtures: Boolean

    fun parse(
        rawText: String,
        source: EvidenceSource,
        senderOrPackage: String,
        receivedAtMs: Long
    ): ParsedPaymentResult?
}

/**
 * Heuristic parser used for providers whose real wallet/SMS sample fixtures have not yet been supplied.
 * Strictly returns parserConfidence = LOW and requiresFieldReview = true so the UI always displays
 * the extracted fields for seller confirmation before marking anything PAID.
 *
 * Uses only linear-time, non-backtracking regex patterns.
 */
class GenericHeuristicPaymentParser(
    override val providerId: String = "GENERIC",
    private val displayProviderName: String = "Wallet / Bank",
    override val id: String = "generic_heuristic_v1",
    override val version: Int = 1
) : PaymentParser {

    override val usesRealFixtures: Boolean = false

    override fun parse(
        rawText: String,
        source: EvidenceSource,
        senderOrPackage: String,
        receivedAtMs: Long
    ): ParsedPaymentResult? {
        if (rawText.isBlank()) return null
        val normalized = TextNormalizerAndHasher.normalizeForHash(rawText)
        val direction = classifyDirection(normalized)
        if (direction != PaymentDirection.INCOMING) {
            return null
        }

        val amountMatch = findIncomingAmountNearCreditKeyword(rawText) ?: return null
        val (amountPkr, formattedDecimal) = amountMatch
        if (amountPkr <= 0L || amountPkr > 100_000_000L) return null

        val tid = extractTransactionId(rawText)
        val rawPhone = extractSenderPhone(rawText)
        val maskedPhone = if (rawPhone.isNotBlank()) TextNormalizerAndHasher.maskPhone(rawPhone) else ""
        val senderName = extractSenderName(rawText)
        val orderRef = extractOrderRef(rawText)

        val strength = when (source) {
            EvidenceSource.NOTIFICATION -> EvidenceStrength.STRONG
            EvidenceSource.SMS -> EvidenceStrength.MEDIUM
            EvidenceSource.RECEIPT -> EvidenceStrength.WEAK
        }

        return ParsedPaymentResult(
            amountPkr = amountPkr,
            amountDecimalFormatted = formattedDecimal,
            senderName = senderName.take(100),
            senderPhoneRaw = rawPhone,
            senderPhoneMasked = maskedPhone.take(30),
            transactionId = tid.take(80),
            timestampMs = receivedAtMs,
            direction = PaymentDirection.INCOMING,
            provider = displayProviderName,
            source = source,
            strength = strength,
            parserId = id,
            parserVersion = version,
            parserConfidence = ParserConfidence.LOW,
            contentHash = TextNormalizerAndHasher.sha256Hex(normalized),
            extractedOrderRef = orderRef,
            requiresFieldReview = true
        )
    }

    internal fun classifyDirection(normalizedLower: String): PaymentDirection {
        // Reject OTPs, promo/marketing, failed/cancelled/pending, and outgoing transfers first.
        for (term in NON_PAYMENT_OR_OTP_TERMS) {
            if (normalizedLower.contains(term)) return PaymentDirection.FAILED_OR_NON_PAYMENT
        }
        for (term in FAILED_TERMS) {
            if (normalizedLower.contains(term)) return PaymentDirection.FAILED_OR_NON_PAYMENT
        }
        val hasIncoming = INCOMING_CREDIT_TERMS.any { normalizedLower.contains(it) }
        val hasOutgoing = OUTGOING_DEBIT_TERMS.any { normalizedLower.contains(it) }
        return when {
            hasOutgoing && !hasIncoming -> PaymentDirection.OUTGOING
            hasOutgoing && hasIncoming -> {
                // Compare earliest credit vs debit position if both appear
                val firstIn = INCOMING_CREDIT_TERMS.mapNotNull { t ->
                    normalizedLower.indexOf(t).takeIf { it >= 0 }
                }.minOrNull() ?: Int.MAX_VALUE
                val firstOut = OUTGOING_DEBIT_TERMS.mapNotNull { t ->
                    normalizedLower.indexOf(t).takeIf { it >= 0 }
                }.minOrNull() ?: Int.MAX_VALUE
                if (firstIn < firstOut) PaymentDirection.INCOMING else PaymentDirection.OUTGOING
            }
            hasIncoming -> PaymentDirection.INCOMING
            else -> PaymentDirection.FAILED_OR_NON_PAYMENT
        }
    }

    private fun findIncomingAmountNearCreditKeyword(rawText: String): Pair<Long, String>? {
        val lower = rawText.lowercase()
        val keywordPositions = INCOMING_CREDIT_TERMS.mapNotNull { term ->
            lower.indexOf(term).takeIf { it >= 0 }
        }
        if (keywordPositions.isEmpty()) return null

        val matches = CURRENCY_AMOUNT_REGEX.findAll(rawText).toList()
        if (matches.isEmpty()) return null

        // Prefer the currency amount nearest (within 80 chars) to an incoming credit word
        var bestMatch: MatchResult? = null
        var bestDistance = Int.MAX_VALUE
        for (m in matches) {
            val idx = m.range.first
            val dist = keywordPositions.minOf { kwPos -> abs(idx - kwPos) }
            if (dist <= 90 && dist < bestDistance) {
                bestDistance = dist
                bestMatch = m
            }
        }
        val chosen = bestMatch ?: return null
        val numericRaw = chosen.groupValues[1].replace(",", "")
        val decimal = numericRaw.toBigDecimalOrNull() ?: return null
        val rounded = decimal.setScale(0, RoundingMode.HALF_UP).toLong()
        if (rounded <= 0L) return null
        val cleanStr = if (numericRaw.contains('.')) {
            decimal.setScale(2, RoundingMode.HALF_UP).toPlainString()
        } else {
            rounded.toString()
        }
        return rounded to cleanStr
    }

    private fun extractTransactionId(rawText: String): String {
        val m = TID_EXTRACT_REGEX.find(rawText) ?: return ""
        return m.groupValues[2].trim().take(80)
    }

    private fun extractSenderPhone(rawText: String): String {
        val m = PK_PHONE_REGEX.find(rawText) ?: return ""
        return TextNormalizerAndHasher.normalizePakistaniPhone(m.value)
            .takeIf { it.isNotBlank() }
            ?.let { "0${it.drop(2)}" }
            ?: ""
    }

    private fun extractSenderName(rawText: String): String {
        val m = SENDER_NAME_REGEX.find(rawText) ?: return ""
        val candidate = m.groupValues[1].trim()
        // Avoid capturing words like "account", "wallet", "number"
        if (candidate.lowercase() in IGNORED_NAME_WORDS) return ""
        return candidate.take(60)
    }

    private fun extractOrderRef(rawText: String): String {
        val m = ORDER_REF_REGEX.find(rawText) ?: return ""
        return m.value.uppercase()
    }

    companion object {
        // Safe linear regexes (no nested quantifiers)
        private val CURRENCY_AMOUNT_REGEX = Regex(
            """(?i)(?:Rs\.?|PKR)\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]{1,8}(?:\.[0-9]{1,2})?)"""
        )
        private val TID_EXTRACT_REGEX = Regex(
            """(?i)\b(TID|Trx\s?ID|Txn\s?ID|Transaction\s?ID|Ref(?:\s?No)?|Reference)\s*[:#-]?\s*([A-Z0-9][A-Z0-9-]{4,30})\b"""
        )
        private val PK_PHONE_REGEX = Regex("""(?:\+?92|0092|0)?3[0-9]{2}[-\s]?[0-9]{7}\b""")
        private val SENDER_NAME_REGEX = Regex(
            """(?i)\bfrom\s+([A-Za-z]{2,20}(?:\s+[A-Za-z]{2,20}){0,2})"""
        )
        private val ORDER_REF_REGEX = Regex("""(?i)\bSK-[A-Z0-9]{4,10}\b""")

        private val INCOMING_CREDIT_TERMS = listOf(
            "received", "credited", "deposited", "added to your", "sent you",
            "transferred to your", "incoming", "you got", "credit of", "wasool"
        )
        private val OUTGOING_DEBIT_TERMS = listOf(
            "you sent", "you transferred", "you paid", "debited", "paid to",
            "sent to", "withdrawn", "purchase", "bill payment", "mobile load",
            "topup", "top-up", "recharged", "deducted", "bhej diye"
        )
        private val FAILED_TERMS = listOf(
            "failed", "unsuccessful", "declined", "rejected", "reversed",
            "cancelled", "canceled", "insufficient", "expired", "pending approval"
        )
        private val NON_PAYMENT_OR_OTP_TERMS = listOf(
            "otp", "one time password", "verification code", "do not share",
            "pin code", "mpin", "cashback offer", "win up to", "dial *",
            "subscribe", "discount code", "promo", "lottery", "benazir"
        )
        private val IGNORED_NAME_WORDS = setOf(
            "account", "easypaisa", "jazzcash", "sadapay", "nayapay", "bank",
            "raast", "wallet", "number", "mobile", "customer"
        )
    }
}

/**
 * Registry of Pakistani wallet & bank parsers.
 *
 * Package names are verified from Google Play Store listings:
 * - EasyPaisa: pk.com.telenor.phoenix
 * - JazzCash: com.techlogix.mobilinkcustomer
 * - SadaPay: com.sadapay
 * - NayaPay: com.nayapay.app
 *
 * All providers currently use GenericHeuristicPaymentParser (parserConfidence = LOW) until
 * real redacted samples are pasted into app/src/test/resources/fixtures/.
 */
object PaymentParserRegistry {

    const val PKG_EASYPAISA = "pk.com.telenor.phoenix"
    const val PKG_JAZZCASH = "com.techlogix.mobilinkcustomer"
    const val PKG_SADAPAY = "com.sadapay"
    const val PKG_NAYAPAY = "com.nayapay.app"

    val CORE_PROVIDERS: List<WalletProviderSpec> = listOf(
        WalletProviderSpec(
            providerId = "EASYPAISA",
            displayName = "EasyPaisa",
            packageName = PKG_EASYPAISA,
            defaultSmsSenders = setOf("3737"),
            usesRealFixtures = false,
            parserId = "easypaisa_generic_v1",
            parserVersion = 1
        ),
        WalletProviderSpec(
            providerId = "JAZZCASH",
            displayName = "JazzCash",
            packageName = PKG_JAZZCASH,
            defaultSmsSenders = setOf("8558"),
            usesRealFixtures = false,
            parserId = "jazzcash_generic_v1",
            parserVersion = 1
        ),
        WalletProviderSpec(
            providerId = "SADAPAY",
            displayName = "SadaPay",
            packageName = PKG_SADAPAY,
            defaultSmsSenders = emptySet(),
            usesRealFixtures = false,
            parserId = "sadapay_generic_v1",
            parserVersion = 1
        ),
        WalletProviderSpec(
            providerId = "NAYAPAY",
            displayName = "NayaPay",
            packageName = PKG_NAYAPAY,
            defaultSmsSenders = emptySet(),
            usesRealFixtures = false,
            parserId = "nayapay_generic_v1",
            parserVersion = 1
        )
    )

    val DEFAULT_WALLET_PACKAGES: Set<String> = CORE_PROVIDERS.map { it.packageName }.toSet()

    private val parsersByProvider: Map<String, PaymentParser> = mapOf(
        "EASYPAISA" to GenericHeuristicPaymentParser("EASYPAISA", "EasyPaisa", "easypaisa_generic_v1", 1),
        "JAZZCASH" to GenericHeuristicPaymentParser("JAZZCASH", "JazzCash", "jazzcash_generic_v1", 1),
        "SADAPAY" to GenericHeuristicPaymentParser("SADAPAY", "SadaPay", "sadapay_generic_v1", 1),
        "NAYAPAY" to GenericHeuristicPaymentParser("NAYAPAY", "NayaPay", "nayapay_generic_v1", 1),
        "BANK_CUSTOM" to GenericHeuristicPaymentParser("BANK_CUSTOM", "Bank App", "bank_generic_v1", 1)
    )

    fun resolveProviderForPackage(packageName: String): WalletProviderSpec? =
        CORE_PROVIDERS.firstOrNull { it.packageName == packageName }

    fun resolveProviderForSmsSender(senderId: String): WalletProviderSpec? {
        val clean = SmsSenderPolicy.normalizeSenderId(senderId)
        return CORE_PROVIDERS.firstOrNull { spec ->
            clean in spec.defaultSmsSenders || clean == spec.providerId
        }
    }

    fun getParserForPackage(packageName: String, customAppLabel: String = "Bank App"): PaymentParser {
        val spec = resolveProviderForPackage(packageName)
        return if (spec != null) {
            parsersByProvider[spec.providerId]!!
        } else {
            GenericHeuristicPaymentParser(
                providerId = "BANK_${packageName.take(24)}",
                displayProviderName = customAppLabel.ifBlank { "Bank App" }.take(40),
                id = "bank_generic_v1",
                version = 1
            )
        }
    }

    fun getParserForSmsSender(senderId: String): PaymentParser {
        val spec = resolveProviderForSmsSender(senderId)
        return if (spec != null) {
            parsersByProvider[spec.providerId]!!
        } else {
            GenericHeuristicPaymentParser(
                providerId = "BANK_SMS_${SmsSenderPolicy.normalizeSenderId(senderId).take(20)}",
                displayProviderName = senderId.trim().ifBlank { "Bank SMS" }.take(40),
                id = "bank_sms_generic_v1",
                version = 1
            )
        }
    }

    fun parseNotification(
        packageName: String,
        title: String,
        body: String,
        receivedAtMs: Long,
        customAppLabel: String = "Bank App"
    ): ParsedPaymentResult? {
        val combined = listOf(title.trim(), body.trim()).filter { it.isNotBlank() }.joinToString(" ")
        if (combined.isBlank()) return null
        val parser = getParserForPackage(packageName, customAppLabel)
        return parser.parse(combined, EvidenceSource.NOTIFICATION, packageName, receivedAtMs)
    }

    fun parseSms(
        senderId: String,
        body: String,
        receivedAtMs: Long,
        allowlistedSenders: Set<String> = SmsSenderPolicy.DEFAULT_OFFICIAL_SENDERS
    ): Pair<SmsSenderEvaluation, ParsedPaymentResult?> {
        val eval = SmsSenderPolicy.evaluateIncomingSms(senderId, body, allowlistedSenders)
        if (!eval.allowedAsEvidence) {
            return eval to null
        }
        val parser = getParserForSmsSender(senderId)
        val parsed = parser.parse(body, EvidenceSource.SMS, senderId, receivedAtMs)
        return eval to parsed
    }

    fun allParserSpecs(): List<WalletProviderSpec> = CORE_PROVIDERS
}
