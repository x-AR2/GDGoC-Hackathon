package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp

enum class AppLanguage {
    ENGLISH,
    ROMAN_URDU
}

enum class PaymentMethod(val displayName: String) {
    EASYPAISA("EasyPaisa"),
    JAZZCASH("JazzCash"),
    SADAPAY("SadaPay"),
    NAYAPAY("NayaPay"),
    RAAST_BANK("Raast / Bank");

    companion object {
        fun fromRaw(raw: String): PaymentMethod =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: EASYPAISA
    }
}

enum class OrderSource {
    MANUAL,
    WHATSAPP_BOT;

    companion object {
        fun fromRaw(raw: String): OrderSource =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MANUAL
    }
}

enum class CheckType {
    SCREENSHOT,
    SMS;

    companion object {
        fun fromRaw(raw: String): CheckType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SCREENSHOT
    }
}

enum class PaymentVerdict {
    SAFE,
    INCOMPLETE,
    SCAM_ALERT;

    companion object {
        fun fromRaw(raw: String): PaymentVerdict =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SCAM_ALERT
    }
}

enum class OrderStatus {
    PENDING,
    PARTIAL,
    PAID,
    EXPIRED,
    DISPUTED;

    companion object {
        fun fromRaw(raw: String): OrderStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PENDING
    }
}

enum class EvidenceSource {
    NOTIFICATION,
    SMS,
    RECEIPT;

    companion object {
        fun fromRaw(raw: String): EvidenceSource =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SMS
    }
}

enum class EvidenceStrength(val rank: Int) {
    STRONG(3),
    MEDIUM(2),
    WEAK(1);

    companion object {
        fun fromRaw(raw: String): EvidenceStrength =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MEDIUM
    }
}

enum class ParserConfidence {
    HIGH,
    LOW;

    companion object {
        fun fromRaw(raw: String): ParserConfidence =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: LOW
    }
}

enum class MatchState {
    UNMATCHED,
    SUGGESTED,
    CONFIRMED,
    REJECTED;

    companion object {
        fun fromRaw(raw: String): MatchState =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UNMATCHED
    }
}

enum class OrderTrustLevel {
    VERIFIED,
    UNCONFIRMED,
    RED_FLAG;

    companion object {
        fun fromRaw(raw: String): OrderTrustLevel =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UNCONFIRMED
    }
}

enum class ScamReason {
    FAKE_RECEIPT,
    FAKE_SMS,
    INCOMPLETE_PAYMENT,
    OTHER;

    companion object {
        fun fromRaw(raw: String): ScamReason =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OTHER
    }
}

enum class WhatsAppMode {
    LEGACY_NOTIFICATION,
    CLOUD_API;

    companion object {
        fun fromRaw(raw: String): WhatsAppMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: LEGACY_NOTIFICATION
    }
}

@Keep
@IgnoreExtraProperties
data class ShopProfile(
    @DocumentId val id: String = "config",
    val userId: String = "",
    val shopName: String = "",
    val whatsappNumber: String = "",
    val paymentMethod: String = PaymentMethod.EASYPAISA.name,
    val accountTitle: String = "",
    val accountNumber: String = "",
    val greetingMessage: String = "",
    val allowedEmojis: String = "",
    val whitelistedNumbers: List<String> = emptyList(),
    val botInstructions: String = "",
    val botDailyCap: Int = 500,
    val botRepliesPerMin: Int = 25,
    val botCustomerHourlyCap: Int = 50,
    val botDelayMinMs: Int = 3000,
    val botDelayMaxMs: Int = 8000,
    val botActive: Boolean = false,
    val whatsappMode: String = WhatsAppMode.LEGACY_NOTIFICATION.name,
    val whatsappVerifyToken: String = "",
    val lastWebhookAtMs: Long = 0L,
    val cloudMonthKey: String = "",
    val cloudMonthlySent: Int = 0,
    val cloudFreeLimit: Int = 1000,
    val cloudLimitReached: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedPaymentMethod: PaymentMethod get() = PaymentMethod.fromRaw(paymentMethod)
    val parsedWhatsAppMode: WhatsAppMode get() = WhatsAppMode.fromRaw(whatsappMode)
    val configured: Boolean get() = shopName.isNotBlank() && accountNumber.isNotBlank()
}

@Keep
@IgnoreExtraProperties
data class CatalogProduct(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val pricePkr: Long = 0L,
    val category: String = "",
    val description: String = "",
    val available: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PaymentCheck(
    @DocumentId val id: String = "",
    val userId: String = "",
    val checkType: String = CheckType.SCREENSHOT.name,
    val verdict: String = PaymentVerdict.SAFE.name,
    val expectedAmount: Long = 0L,
    val detectedAmount: Long = 0L,
    val shortfallAmount: Long = 0L,
    val provider: String = "",
    val senderName: String = "",
    val senderPhone: String = "",
    val transactionId: String = "",
    val summaryEn: String = "",
    val summaryUrdu: String = "",
    val redFlags: List<String> = emptyList(),
    @get:PropertyName("isSynthetic")
    @PropertyName("isSynthetic")
    val isSynthetic: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedVerdict: PaymentVerdict get() = PaymentVerdict.fromRaw(verdict)
    val parsedCheckType: CheckType get() = CheckType.fromRaw(checkType)
}

@Keep
@IgnoreExtraProperties
data class PaymentEvidence(
    @DocumentId val id: String = "",
    val userId: String = "",
    val source: String = EvidenceSource.SMS.name,
    val strength: String = EvidenceStrength.MEDIUM.name,
    val provider: String = "",
    val amountPkr: Long = 0L,
    val senderName: String = "",
    val senderPhoneMasked: String = "",
    val transactionId: String = "",
    val receivedAt: Timestamp? = null,
    val parserId: String = "",
    val parserConfidence: String = ParserConfidence.LOW.name,
    val contentHash: String = "",
    val matchedOrderId: String = "",
    val matchState: String = MatchState.UNMATCHED.name,
    @get:PropertyName("isSynthetic")
    @PropertyName("isSynthetic")
    val isSynthetic: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedSource: EvidenceSource get() = EvidenceSource.fromRaw(source)
    val parsedStrength: EvidenceStrength get() = EvidenceStrength.fromRaw(strength)
    val parsedConfidence: ParserConfidence get() = ParserConfidence.fromRaw(parserConfidence)
    val parsedMatchState: MatchState get() = MatchState.fromRaw(matchState)
    val receivedAtMs: Long get() = (receivedAt ?: createdAt)?.toDate()?.time ?: 0L
}

@Keep
@IgnoreExtraProperties
data class CustomerOrder(
    @DocumentId val id: String = "",
    val userId: String = "",
    val customerName: String = "",
    val customerPhone: String = "",
    val itemNote: String = "",
    val orderRef: String = "",
    val source: String = OrderSource.MANUAL.name,
    val paymentLink: String = "",
    val verified: Boolean = false,
    val totalAmount: Long = 0L,
    val paidAmount: Long = 0L,
    val status: String = OrderStatus.PENDING.name,
    val expiresAt: Timestamp? = null,
    val evidenceIds: List<String> = emptyList(),
    val trustLevel: String = OrderTrustLevel.UNCONFIRMED.name,
    val notifyBuyer: Boolean = false,
    @get:PropertyName("isSynthetic")
    @PropertyName("isSynthetic")
    val isSynthetic: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedStatus: OrderStatus get() = OrderStatus.fromRaw(status)
    val parsedSource: OrderSource get() = OrderSource.fromRaw(source)
    val parsedTrustLevel: OrderTrustLevel get() = OrderTrustLevel.fromRaw(trustLevel)
    val remainingAmount: Long get() = (totalAmount - paidAmount).coerceAtLeast(0L)
    val expiresAtMs: Long get() = expiresAt?.toDate()?.time ?: 0L
    val createdAtMs: Long get() = createdAt?.toDate()?.time ?: 0L
}

@Keep
@IgnoreExtraProperties
data class FlaggedBuyer(
    @DocumentId val id: String = "",
    val userId: String = "",
    val buyerName: String = "",
    val phoneNumber: String = "",
    val reason: String = ScamReason.FAKE_RECEIPT.name,
    val notes: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedReason: ScamReason get() = ScamReason.fromRaw(reason)
}

data class AnalysisResult(
    val checkType: CheckType,
    val verdict: PaymentVerdict,
    val expectedAmount: Long,
    val detectedAmount: Long,
    val shortfallAmount: Long,
    val provider: String,
    val senderName: String,
    val senderPhone: String,
    val transactionId: String,
    val summaryEn: String,
    val summaryUrdu: String,
    val redFlags: List<String>,
    val confidenceNote: String,
    val savedToHistory: Boolean = false,
    val linkedOrderId: String? = null,
    val crossCheckTrustLevel: OrderTrustLevel = OrderTrustLevel.UNCONFIRMED,
    val matchedPhoneEvidenceId: String? = null,
    val matchedPhoneStrength: EvidenceStrength? = null
)

data class BotChatMessage(
    val id: String,
    val fromCustomer: Boolean,
    val text: String,
    val confirmedOrderId: String? = null,
    val orderRef: String? = null,
    val orderItems: String? = null,
    val orderAmountPkr: Long? = null,
    val paymentLink: String? = null,
    val qrPayload: String? = null
)

data class BotReplyResult(
    val replyText: String,
    val orderConfirmed: Boolean,
    val orderedItemsSummary: String,
    val totalAmountPkr: Long,
    val customerNameDetected: String
)

data class ScamTip(
    val id: String,
    val titleEn: String,
    val titleUrdu: String,
    val bodyEn: String,
    val bodyUrdu: String,
    val badgeEn: String,
    val badgeUrdu: String,
    val highlightTag: String
)

@Keep
@IgnoreExtraProperties
data class BridgeLogEvent(
    @DocumentId val id: String = "",
    val ts: Long = 0L,
    val level: String = "info",
    val step: String = "",
    val message: String = "",
    val jid: String = ""
)

@Keep
@IgnoreExtraProperties
data class BridgeConfig(
    @DocumentId val id: String = "current",
    val url: String = "",
    val updatedAt: Timestamp? = null
) {
    val updatedAtMs: Long get() = updatedAt?.toDate()?.time ?: 0L
}



