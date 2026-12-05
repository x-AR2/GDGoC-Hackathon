package com.example.payment.parser

import com.example.data.EvidenceSource
import com.example.data.EvidenceStrength
import com.example.data.ParserConfidence

enum class PaymentDirection {
    INCOMING,
    OUTGOING,
    FAILED_OR_NON_PAYMENT
}

data class ParsedPaymentResult(
    val amountPkr: Long,
    val amountDecimalFormatted: String,
    val senderName: String,
    val senderPhoneRaw: String,
    val senderPhoneMasked: String,
    val transactionId: String,
    val timestampMs: Long,
    val direction: PaymentDirection,
    val provider: String,
    val source: EvidenceSource,
    val strength: EvidenceStrength,
    val parserId: String,
    val parserVersion: Int,
    val parserConfidence: ParserConfidence,
    val contentHash: String,
    val extractedOrderRef: String = "",
    val requiresFieldReview: Boolean = true
)

data class WalletProviderSpec(
    val providerId: String,
    val displayName: String,
    val packageName: String,
    val defaultSmsSenders: Set<String>,
    val usesRealFixtures: Boolean,
    val parserId: String,
    val parserVersion: Int
)

data class FakeAlertEvent(
    val id: String,
    val maskedSender: String,
    val receivedAtMs: Long,
    val summaryEn: String,
    val summaryUrdu: String
)

data class RedactedCollectorSample(
    val id: String,
    val source: EvidenceSource,
    val provider: String,
    val packageOrSender: String,
    val redactedText: String,
    val capturedAtMs: Long
)
