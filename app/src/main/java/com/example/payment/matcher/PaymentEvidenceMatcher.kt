package com.example.payment.matcher

import com.example.data.EvidenceSource
import com.example.data.EvidenceStrength
import com.example.data.MatchState
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.ParserConfidence
import com.example.payment.parser.TextNormalizerAndHasher
import kotlin.math.abs

/**
 * Pure-Kotlin payment evidence matcher, deduplicator, and trust-level evaluator.
 * Zero Android dependencies so property-based and table unit tests run directly on the JVM.
 */
object PaymentEvidenceMatcher {

    const val DEFAULT_ORDER_EXPIRY_MS = 24L * 3600_000L
    const val DEFAULT_GRACE_PERIOD_MS = 2L * 3600_000L
    private const val NO_TID_MERGE_WINDOW_MS = 5L * 60_000L

    fun deduplicateAndMerge(
        incoming: EvidenceSnapshot,
        existingList: List<EvidenceSnapshot>
    ): DedupeResult {
        val scopedExisting = existingList.filter { it.isSynthetic == incoming.isSynthetic }

        // 1. Exact normalized contentHash dedupe
        val byHash = scopedExisting.firstOrNull {
            it.contentHash.isNotBlank() && it.contentHash.equals(incoming.contentHash, ignoreCase = true)
        }
        if (byHash != null) {
            return DedupeResult.DuplicateIgnored(
                existingId = byHash.id,
                reason = "Identical message content hash already recorded."
            )
        }

        // 2. Normalized Transaction ID dedupe / Notification+SMS merge
        val incomingTid = TextNormalizerAndHasher.normalizeTid(incoming.transactionId)
        if (incomingTid.length >= 4) {
            val byTid = scopedExisting.firstOrNull {
                TextNormalizerAndHasher.normalizeTid(it.transactionId) == incomingTid
            }
            if (byTid != null) {
                return resolveMerge(incoming, byTid, "Matched by Transaction ID $incomingTid")
            }
        }

        // 3. Same payment arriving via both SMS and Notification when TID was missing from one channel
        val crossSourceNear = scopedExisting.firstOrNull { existing ->
            existing.source != incoming.source &&
                existing.amountPkr == incoming.amountPkr &&
                abs(existing.receivedAtMs - incoming.receivedAtMs) <= NO_TID_MERGE_WINDOW_MS &&
                sameProviderFamily(existing.provider, incoming.provider) &&
                sameSenderSignals(existing, incoming)
        }
        if (crossSourceNear != null) {
            return resolveMerge(
                incoming,
                crossSourceNear,
                "Merged SMS + Wallet Notification for same Rs. ${incoming.amountPkr} payment"
            )
        }

        return DedupeResult.NewEvidence(incoming)
    }

    private fun resolveMerge(
        incoming: EvidenceSnapshot,
        existing: EvidenceSnapshot,
        baseReason: String
    ): DedupeResult {
        if (incoming.strength.rank > existing.strength.rank) {
            val merged = existing.copy(
                source = incoming.source,
                strength = incoming.strength,
                provider = incoming.provider.ifBlank { existing.provider },
                amountPkr = if (incoming.amountPkr > 0L) incoming.amountPkr else existing.amountPkr,
                senderName = incoming.senderName.ifBlank { existing.senderName },
                senderPhoneMasked = incoming.senderPhoneMasked.ifBlank { existing.senderPhoneMasked },
                senderPhoneRaw = incoming.senderPhoneRaw.ifBlank { existing.senderPhoneRaw },
                transactionId = incoming.transactionId.ifBlank { existing.transactionId },
                receivedAtMs = maxOf(existing.receivedAtMs, incoming.receivedAtMs),
                parserId = incoming.parserId,
                parserConfidence = if (incoming.parserConfidence == ParserConfidence.HIGH ||
                    existing.parserConfidence == ParserConfidence.HIGH
                ) {
                    ParserConfidence.HIGH
                } else {
                    ParserConfidence.LOW
                },
                contentHash = incoming.contentHash,
                extractedOrderRef = incoming.extractedOrderRef.ifBlank { existing.extractedOrderRef }
            )
            return DedupeResult.UpgradeMerge(
                existingId = existing.id,
                merged = merged,
                reason = "$baseReason; upgraded ${existing.strength} -> ${incoming.strength}."
            )
        }
        return DedupeResult.DuplicateIgnored(
            existingId = existing.id,
            reason = "$baseReason; keeping stronger or existing ${existing.strength} source."
        )
    }

    fun evaluateMatch(
        evidence: EvidenceSnapshot,
        orders: List<OrderSnapshot>,
        existingEvidence: List<EvidenceSnapshot> = emptyList(),
        nowMs: Long = evidence.receivedAtMs,
        gracePeriodMs: Long = DEFAULT_GRACE_PERIOD_MS,
        senderPersonalOrSpoofed: Boolean = false,
        recipientMismatch: Boolean = false
    ): MatchEvaluation {
        if (senderPersonalOrSpoofed) {
            return MatchEvaluation(
                outcome = MatchOutcomeType.RED_FLAG,
                candidates = emptyList(),
                trustLevel = OrderTrustLevel.RED_FLAG,
                redFlagReason = "Personal mobile sender (03XX / +923XX) is never valid payment evidence."
            )
        }
        if (recipientMismatch) {
            return MatchEvaluation(
                outcome = MatchOutcomeType.RED_FLAG,
                candidates = emptyList(),
                trustLevel = OrderTrustLevel.RED_FLAG,
                redFlagReason = "Receiving account does not match your shop payment account."
            )
        }

        val scopedOrders = orders.filter { it.isSynthetic == evidence.isSynthetic }
        val scopedExisting = existingEvidence.filter { it.isSynthetic == evidence.isSynthetic }

        // Check reused TID on an already PAID or another confirmed order
        val normTid = TextNormalizerAndHasher.normalizeTid(evidence.transactionId)
        if (normTid.length >= 4) {
            val conflicting = scopedExisting.firstOrNull { other ->
                other.id != evidence.id &&
                    TextNormalizerAndHasher.normalizeTid(other.transactionId) == normTid &&
                    other.matchState == MatchState.CONFIRMED &&
                    other.matchedOrderId.isNotBlank()
            }
            if (conflicting != null) {
                val targetOrder = scopedOrders.firstOrNull { it.id == conflicting.matchedOrderId }
                val alreadyPaidMsg = if (targetOrder?.status == OrderStatus.PAID) {
                    "Order ${targetOrder.orderRef} was already marked PAID using TID $normTid."
                } else {
                    "Transaction ID $normTid was already confirmed on another order."
                }
                return MatchEvaluation(
                    outcome = MatchOutcomeType.RED_FLAG,
                    candidates = emptyList(),
                    trustLevel = OrderTrustLevel.RED_FLAG,
                    redFlagReason = alreadyPaidMsg
                )
            }
        }

        val activeCandidates = scopedOrders.mapNotNull { order ->
            if (order.status != OrderStatus.PENDING && order.status != OrderStatus.PARTIAL) {
                return@mapNotNull null
            }
            if (order.remainingBalance <= 0L) return@mapNotNull null
            val expiryStatus = checkExpiry(order.expiresAtMs, nowMs, gracePeriodMs)
            if (expiryStatus == ExpiryCheck.EXPIRED_BEYOND_GRACE) return@mapNotNull null
            order to (expiryStatus == ExpiryCheck.LATE_WITHIN_GRACE)
        }

        if (activeCandidates.isEmpty()) {
            return MatchEvaluation(
                outcome = MatchOutcomeType.NO_MATCH,
                candidates = emptyList(),
                trustLevel = defaultTrustForEvidence(evidence, singleExactMatch = false)
            )
        }

        // Score exact remaining-balance orders first
        val exactMatches = activeCandidates
            .filter { (order, _) -> order.remainingBalance == evidence.amountPkr }
            .map { (order, isLate) ->
                scoreCandidate(
                    evidence = evidence,
                    order = order,
                    isLate = isLate,
                    singleExact = false
                )
            }
            .sortedByDescending { it.score }

        if (exactMatches.size == 1) {
            val only = exactMatches.first()
            val trust = defaultTrustForEvidence(evidence, singleExactMatch = true)
            return MatchEvaluation(
                outcome = MatchOutcomeType.MATCHED,
                candidates = listOf(only.copy(trustLevelIfConfirmed = trust)),
                trustLevel = trust,
                isLatePayment = only.isLateWithinGrace
            )
        }

        if (exactMatches.size > 1) {
            val first = exactMatches[0]
            val second = exactMatches[1]
            val firstHasUniqueRef = first.reasons.any { it.startsWith("Order ref") } &&
                second.reasons.none { it.startsWith("Order ref") }
            val decisiveSeparation = (first.score - second.score) >= 30 &&
                (first.reasons.any { it.startsWith("Phone") || it.startsWith("Order ref") })

            if (firstHasUniqueRef || decisiveSeparation) {
                val trust = defaultTrustForEvidence(evidence, singleExactMatch = true)
                return MatchEvaluation(
                    outcome = MatchOutcomeType.MATCHED,
                    candidates = listOf(first.copy(trustLevelIfConfirmed = trust)),
                    trustLevel = trust,
                    isLatePayment = first.isLateWithinGrace
                )
            }

            // Never auto-assign when multiple candidates share the same amount without clear winner
            return MatchEvaluation(
                outcome = MatchOutcomeType.AMBIGUOUS,
                candidates = exactMatches.map { it.copy(trustLevelIfConfirmed = OrderTrustLevel.UNCONFIRMED) },
                trustLevel = OrderTrustLevel.UNCONFIRMED,
                isLatePayment = exactMatches.any { it.isLateWithinGrace }
            )
        }

        // No exact balance match: check PARTIAL (< remaining) or OVERPAID (> remaining)
        val partialCandidates = activeCandidates
            .filter { (order, _) -> evidence.amountPkr in 1 until order.remainingBalance }
            .map { (order, isLate) -> scoreCandidate(evidence, order, isLate, singleExact = false) }
            .filter { candidate ->
                candidate.score >= 20 || activeCandidates.size == 1
            }
            .sortedByDescending { it.score }

        if (partialCandidates.size == 1) {
            val c = partialCandidates.first()
            val shortfall = (c.order.remainingBalance - evidence.amountPkr).coerceAtLeast(0L)
            return MatchEvaluation(
                outcome = MatchOutcomeType.PARTIAL,
                candidates = listOf(c.copy(trustLevelIfConfirmed = OrderTrustLevel.UNCONFIRMED)),
                shortfallAfterPkr = shortfall,
                trustLevel = OrderTrustLevel.UNCONFIRMED,
                isLatePayment = c.isLateWithinGrace
            )
        }
        if (partialCandidates.size > 1) {
            return MatchEvaluation(
                outcome = MatchOutcomeType.AMBIGUOUS,
                candidates = partialCandidates,
                trustLevel = OrderTrustLevel.UNCONFIRMED,
                isLatePayment = partialCandidates.any { it.isLateWithinGrace }
            )
        }

        val overpaidCandidates = activeCandidates
            .filter { (order, _) -> evidence.amountPkr > order.remainingBalance }
            .map { (order, isLate) -> scoreCandidate(evidence, order, isLate, singleExact = false) }
            .filter { candidate ->
                candidate.score >= 20 || activeCandidates.size == 1
            }
            .sortedByDescending { it.score }

        if (overpaidCandidates.size == 1) {
            val c = overpaidCandidates.first()
            val diff = evidence.amountPkr - c.order.remainingBalance
            return MatchEvaluation(
                outcome = MatchOutcomeType.OVERPAID,
                candidates = listOf(c.copy(trustLevelIfConfirmed = OrderTrustLevel.UNCONFIRMED)),
                overpaidDiffPkr = diff,
                trustLevel = OrderTrustLevel.UNCONFIRMED,
                isLatePayment = c.isLateWithinGrace
            )
        }
        if (overpaidCandidates.size > 1) {
            return MatchEvaluation(
                outcome = MatchOutcomeType.AMBIGUOUS,
                candidates = overpaidCandidates,
                trustLevel = OrderTrustLevel.UNCONFIRMED
            )
        }

        return MatchEvaluation(
            outcome = MatchOutcomeType.NO_MATCH,
            candidates = emptyList(),
            trustLevel = defaultTrustForEvidence(evidence, singleExactMatch = false)
        )
    }

    private enum class ExpiryCheck {
        ACTIVE,
        LATE_WITHIN_GRACE,
        EXPIRED_BEYOND_GRACE
    }

    private fun checkExpiry(expiresAtMs: Long, nowMs: Long, gracePeriodMs: Long): ExpiryCheck {
        if (expiresAtMs <= 0L) return ExpiryCheck.ACTIVE
        return when {
            nowMs <= expiresAtMs -> ExpiryCheck.ACTIVE
            nowMs <= expiresAtMs + gracePeriodMs -> ExpiryCheck.LATE_WITHIN_GRACE
            else -> ExpiryCheck.EXPIRED_BEYOND_GRACE
        }
    }

    private fun scoreCandidate(
        evidence: EvidenceSnapshot,
        order: OrderSnapshot,
        isLate: Boolean,
        singleExact: Boolean
    ): CandidateMatch {
        var score = 0
        val reasons = mutableListOf<String>()

        if (order.remainingBalance == evidence.amountPkr) {
            score += 20
            reasons.add("Exact amount match (Rs. ${evidence.amountPkr})")
        } else if (evidence.amountPkr < order.remainingBalance) {
            reasons.add("Partial amount (Rs. ${evidence.amountPkr} of Rs. ${order.remainingBalance})")
        } else {
            reasons.add("Overpaid by Rs. ${evidence.amountPkr - order.remainingBalance}")
        }

        if (evidence.extractedOrderRef.isNotBlank() &&
            order.orderRef.isNotBlank() &&
            evidence.extractedOrderRef.equals(order.orderRef, ignoreCase = true)
        ) {
            score += 45
            reasons.add("Order ref ${order.orderRef} found")
        }

        if (phonesMatch(evidence, order.customerPhone)) {
            score += 35
            reasons.add("Phone number matches buyer")
        }

        if (evidence.senderName.isNotBlank() && order.customerName.isNotBlank()) {
            val sim = RomanUrduFuzzyMatcher.similarity(evidence.senderName, order.customerName)
            if (sim >= 0.72f) {
                score += (sim * 20).toInt()
                reasons.add("Sender name similar to ${order.customerName}")
            }
        }

        if (order.createdAtMs > 0L && evidence.receivedAtMs > 0L) {
            val diffMs = abs(evidence.receivedAtMs - order.createdAtMs)
            when {
                diffMs <= 2 * 3600_000L -> {
                    score += 10
                    reasons.add("Received shortly after order")
                }
                diffMs <= 6 * 3600_000L -> {
                    score += 5
                    reasons.add("Received same day as order")
                }
            }
        }

        if (isLate) {
            reasons.add("Late payment (inside grace window)")
        }

        val trust = defaultTrustForEvidence(evidence, singleExactMatch = singleExact)
        return CandidateMatch(
            order = order,
            score = score,
            reasons = reasons,
            isLateWithinGrace = isLate,
            trustLevelIfConfirmed = trust
        )
    }

    fun defaultTrustForEvidence(
        evidence: EvidenceSnapshot,
        singleExactMatch: Boolean
    ): OrderTrustLevel {
        return when {
            evidence.strength == EvidenceStrength.STRONG &&
                evidence.parserConfidence == ParserConfidence.HIGH &&
                singleExactMatch -> OrderTrustLevel.VERIFIED
            evidence.strength == EvidenceStrength.WEAK -> OrderTrustLevel.UNCONFIRMED
            else -> OrderTrustLevel.UNCONFIRMED
        }
    }

    /**
     * Cross-checks an AI-extracted buyer receipt (WEAK evidence) against stored phone evidence
     * (STRONG wallet notification / MEDIUM official SMS).
     */
    fun crossCheckReceiptWithPhoneEvidence(
        receiptTid: String,
        detectedAmountPkr: Long,
        expectedAmountPkr: Long,
        linkedOrderId: String?,
        phoneEvidence: List<EvidenceSnapshot>,
        isSynthetic: Boolean = false
    ): ReceiptCrossCheckResult {
        val normTid = TextNormalizerAndHasher.normalizeTid(receiptTid)
        val strongOrMedium = phoneEvidence.filter {
            it.isSynthetic == isSynthetic &&
                (it.source == EvidenceSource.NOTIFICATION || it.source == EvidenceSource.SMS)
        }

        if (normTid.length >= 4) {
            val byTid = strongOrMedium.firstOrNull {
                TextNormalizerAndHasher.normalizeTid(it.transactionId) == normTid
            }
            if (byTid != null) {
                // Check if TID was already confirmed on a DIFFERENT order
                if (byTid.matchState == MatchState.CONFIRMED &&
                    !linkedOrderId.isNullOrBlank() &&
                    byTid.matchedOrderId.isNotBlank() &&
                    byTid.matchedOrderId != linkedOrderId
                ) {
                    return ReceiptCrossCheckResult(
                        trustLevel = OrderTrustLevel.RED_FLAG,
                        matchedEvidenceId = byTid.id,
                        matchedStrength = byTid.strength,
                        addedRedFlags = listOf("Transaction ID $receiptTid was already used on another order!"),
                        confidenceNoteEn = "RED FLAG: This Transaction ID already closed another order.",
                        confidenceNoteUrdu = "KHABARDAR: Yeh TID pehle kisi aur order par use ho chuka hai.",
                        shouldUpgradeToScamAlert = true
                    )
                }

                // Check amount mismatch between receipt screenshot and wallet notification/SMS
                if (detectedAmountPkr > 0L && byTid.amountPkr != detectedAmountPkr) {
                    return ReceiptCrossCheckResult(
                        trustLevel = OrderTrustLevel.RED_FLAG,
                        matchedEvidenceId = byTid.id,
                        matchedStrength = byTid.strength,
                        addedRedFlags = listOf(
                            "Receipt shows Rs. $detectedAmountPkr, but your phone recorded Rs. ${byTid.amountPkr} for TID $receiptTid."
                        ),
                        confidenceNoteEn = "RED FLAG: Receipt amount differs from your phone alert.",
                        confidenceNoteUrdu = "KHABARDAR: Receipt ki rakam aap ke phone par aayi rakam se mukhtalif hai.",
                        shouldUpgradeToScamAlert = true
                    )
                }

                val boostedTrust = if (byTid.strength == EvidenceStrength.STRONG &&
                    byTid.parserConfidence == ParserConfidence.HIGH &&
                    (expectedAmountPkr <= 0L || byTid.amountPkr == expectedAmountPkr)
                ) {
                    OrderTrustLevel.VERIFIED
                } else {
                    OrderTrustLevel.UNCONFIRMED
                }

                return ReceiptCrossCheckResult(
                    trustLevel = boostedTrust,
                    matchedEvidenceId = byTid.id,
                    matchedStrength = byTid.strength,
                    addedRedFlags = emptyList(),
                    confidenceNoteEn = if (byTid.strength == EvidenceStrength.STRONG) {
                        "Verified from your wallet notification (Rs. ${byTid.amountPkr}, TID $receiptTid)."
                    } else {
                        "Matches official SMS on your phone (Rs. ${byTid.amountPkr}, TID $receiptTid). Open your wallet app to confirm."
                    },
                    confidenceNoteUrdu = if (byTid.strength == EvidenceStrength.STRONG) {
                        "Aap ki wallet notification se tasdeeq ho gayi (Rs. ${byTid.amountPkr})."
                    } else {
                        "Aap ke official SMS se match hua (Rs. ${byTid.amountPkr}). Wallet app mein balance zaroor dekhein."
                    },
                    shouldUpgradeToScamAlert = false
                )
            }
        }

        // Receipt has a TID (or payment claim) that never arrived on seller's phone -> RED_FLAG
        if (normTid.length >= 4) {
            return ReceiptCrossCheckResult(
                trustLevel = OrderTrustLevel.RED_FLAG,
                matchedEvidenceId = null,
                matchedStrength = null,
                addedRedFlags = listOf(
                    "Receipt TID ($receiptTid) never arrived on your phone's wallet notifications or SMS."
                ),
                confidenceNoteEn = "RED FLAG: No matching alert arrived on your phone for TID $receiptTid. Check your wallet app balance before shipping.",
                confidenceNoteUrdu = "KHABARDAR: Is receipt ka TID ($receiptTid) aap ke phone par nahi aaya. Parcel bhejne se pehle wallet app check karein.",
                shouldUpgradeToScamAlert = true
            )
        }

        // Receipt had no readable TID at all -> check by exact amount + recent window or remain UNCONFIRMED
        val sameAmount = strongOrMedium.firstOrNull { it.amountPkr == detectedAmountPkr && detectedAmountPkr > 0L }
        return if (sameAmount != null) {
            ReceiptCrossCheckResult(
                trustLevel = OrderTrustLevel.UNCONFIRMED,
                matchedEvidenceId = sameAmount.id,
                matchedStrength = sameAmount.strength,
                addedRedFlags = emptyList(),
                confidenceNoteEn = "Your phone recorded Rs. ${sameAmount.amountPkr} (${sameAmount.provider}), but receipt has no TID. Confirm in Payments.",
                confidenceNoteUrdu = "Phone par Rs. ${sameAmount.amountPkr} aaye hain lekin receipt par TID saaf nahi. Payments tab mein confirm karein.",
                shouldUpgradeToScamAlert = false
            )
        } else {
            ReceiptCrossCheckResult(
                trustLevel = OrderTrustLevel.RED_FLAG,
                matchedEvidenceId = null,
                matchedStrength = null,
                addedRedFlags = listOf("No matching wallet notification or SMS arrived on your phone yet."),
                confidenceNoteEn = "Receipt only (WEAK): no matching notification or SMS found on your phone. Check your wallet balance directly.",
                confidenceNoteUrdu = "Sirf tasveer hai (kamzor saboot): aap ke phone par koi alert nahi mila. Apni wallet app khud check karein.",
                shouldUpgradeToScamAlert = false
            )
        }
    }

    internal fun phonesMatch(evidence: EvidenceSnapshot, orderPhone: String): Boolean {
        val normOrder = TextNormalizerAndHasher.normalizePakistaniPhone(orderPhone)
        if (normOrder.isBlank()) return false

        val normEvidenceRaw = TextNormalizerAndHasher.normalizePakistaniPhone(evidence.senderPhoneRaw)
        if (normEvidenceRaw.isNotBlank()) {
            return normEvidenceRaw == normOrder
        }

        // Support matching masked phone like "0300***4567" against "923001234567" / "03001234567"
        val masked = evidence.senderPhoneMasked.trim()
        if (masked.contains("***") && masked.length >= 9) {
            val localOrder = "0${normOrder.drop(2)}" // 03001234567
            val prefix = masked.substringBefore("***").filter { it.isDigit() }
            val suffix = masked.substringAfter("***").filter { it.isDigit() }
            if (prefix.length >= 3 && suffix.length >= 4) {
                return localOrder.startsWith(prefix) && localOrder.endsWith(suffix)
            }
        }
        return false
    }

    private fun sameProviderFamily(a: String, b: String): Boolean {
        val na = a.trim().lowercase()
        val nb = b.trim().lowercase()
        if (na.isBlank() || nb.isBlank()) return true
        return na == nb || na.contains(nb) || nb.contains(na)
    }

    private fun sameSenderSignals(a: EvidenceSnapshot, b: EvidenceSnapshot): Boolean {
        if (a.senderPhoneMasked.isNotBlank() && b.senderPhoneMasked.isNotBlank() &&
            a.senderPhoneMasked == b.senderPhoneMasked
        ) {
            return true
        }
        if (a.senderName.isNotBlank() && b.senderName.isNotBlank() &&
            RomanUrduFuzzyMatcher.similarity(a.senderName, b.senderName) >= 0.85f
        ) {
            return true
        }
        return false
    }
}
