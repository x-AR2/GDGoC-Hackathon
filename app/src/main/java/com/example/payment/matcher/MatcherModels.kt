package com.example.payment.matcher

import com.example.data.EvidenceSource
import com.example.data.EvidenceStrength
import com.example.data.MatchState
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.ParserConfidence

data class EvidenceSnapshot(
    val id: String,
    val source: EvidenceSource,
    val strength: EvidenceStrength,
    val provider: String,
    val amountPkr: Long,
    val senderName: String,
    val senderPhoneMasked: String,
    val senderPhoneRaw: String = "",
    val transactionId: String,
    val receivedAtMs: Long,
    val parserId: String,
    val parserConfidence: ParserConfidence,
    val contentHash: String,
    val matchedOrderId: String = "",
    val matchState: MatchState = MatchState.UNMATCHED,
    val extractedOrderRef: String = "",
    val isSynthetic: Boolean = false
)

data class OrderSnapshot(
    val id: String,
    val customerName: String,
    val customerPhone: String,
    val orderRef: String,
    val totalAmount: Long,
    val paidAmount: Long,
    val status: OrderStatus,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val evidenceIds: List<String> = emptyList(),
    val trustLevel: OrderTrustLevel = OrderTrustLevel.UNCONFIRMED,
    val isSynthetic: Boolean = false
) {
    val remainingBalance: Long get() = (totalAmount - paidAmount).coerceAtLeast(0L)
}

sealed interface DedupeResult {
    data class NewEvidence(val evidence: EvidenceSnapshot) : DedupeResult
    data class DuplicateIgnored(val existingId: String, val reason: String) : DedupeResult
    data class UpgradeMerge(
        val existingId: String,
        val merged: EvidenceSnapshot,
        val reason: String
    ) : DedupeResult
}

enum class MatchOutcomeType {
    MATCHED,
    AMBIGUOUS,
    PARTIAL,
    OVERPAID,
    NO_MATCH,
    DUPLICATE,
    RED_FLAG
}

data class CandidateMatch(
    val order: OrderSnapshot,
    val score: Int,
    val reasons: List<String>,
    val isLateWithinGrace: Boolean,
    val trustLevelIfConfirmed: OrderTrustLevel
)

data class MatchEvaluation(
    val outcome: MatchOutcomeType,
    val candidates: List<CandidateMatch>,
    val overpaidDiffPkr: Long = 0L,
    val shortfallAfterPkr: Long = 0L,
    val trustLevel: OrderTrustLevel = OrderTrustLevel.UNCONFIRMED,
    val redFlagReason: String = "",
    val isLatePayment: Boolean = false
)

data class ReceiptCrossCheckResult(
    val trustLevel: OrderTrustLevel,
    val matchedEvidenceId: String?,
    val matchedStrength: EvidenceStrength?,
    val addedRedFlags: List<String>,
    val confidenceNoteEn: String,
    val confidenceNoteUrdu: String,
    val shouldUpgradeToScamAlert: Boolean
)
