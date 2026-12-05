package com.example.payment

import com.example.data.EvidenceSource
import com.example.data.EvidenceStrength
import com.example.data.MatchState
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.ParserConfidence
import com.example.payment.matcher.DedupeResult
import com.example.payment.matcher.EvidenceSnapshot
import com.example.payment.matcher.MatchOutcomeType
import com.example.payment.matcher.OrderSnapshot
import com.example.payment.matcher.PaymentEvidenceMatcher
import com.example.payment.matcher.RomanUrduFuzzyMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PaymentEvidenceMatcherTest {

    private val baseTime = 1_700_000_000_000L

    private fun makeOrder(
        id: String = "ord1",
        ref: String = "SK-AAA111",
        name: String = "Ayesha Khan",
        phone: String = "03001234567",
        total: Long = 1_500L,
        paid: Long = 0L,
        status: OrderStatus = OrderStatus.PENDING,
        createdAt: Long = baseTime - 3600_000L,
        expiresAt: Long = baseTime + 23 * 3600_000L
    ) = OrderSnapshot(
        id = id,
        orderRef = ref,
        customerName = name,
        customerPhone = phone,
        totalAmount = total,
        paidAmount = paid,
        status = status,
        createdAtMs = createdAt,
        expiresAtMs = expiresAt
    )

    private fun makeEvidence(
        id: String = "ev1",
        source: EvidenceSource = EvidenceSource.NOTIFICATION,
        strength: EvidenceStrength = EvidenceStrength.STRONG,
        confidence: ParserConfidence = ParserConfidence.HIGH,
        provider: String = "EasyPaisa",
        amount: Long = 1_500L,
        senderName: String = "Ayesha Khan",
        senderPhoneRaw: String = "03001234567",
        senderPhoneMasked: String = "0300***4567",
        tid: String = "TID998877",
        receivedAt: Long = baseTime,
        hash: String = "a".repeat(64),
        ref: String = "",
        matchState: MatchState = MatchState.UNMATCHED,
        matchedOrderId: String = ""
    ) = EvidenceSnapshot(
        id = id,
        source = source,
        strength = strength,
        parserId = "generic_heuristic_v1",
        parserConfidence = confidence,
        provider = provider,
        amountPkr = amount,
        senderName = senderName,
        senderPhoneRaw = senderPhoneRaw,
        senderPhoneMasked = senderPhoneMasked,
        transactionId = tid,
        receivedAtMs = receivedAt,
        contentHash = hash,
        extractedOrderRef = ref,
        matchState = matchState,
        matchedOrderId = matchedOrderId
    )

    @Test
    fun `dedupe merges SMS then NOTIFICATION keeping STRONG source and ignores weaker duplicates`() {
        val smsEv = makeEvidence(
            id = "ev_sms",
            source = EvidenceSource.SMS,
            strength = EvidenceStrength.MEDIUM,
            hash = "1".repeat(64),
            tid = "TRX-778899"
        )
        val notifEv = makeEvidence(
            id = "ev_notif",
            source = EvidenceSource.NOTIFICATION,
            strength = EvidenceStrength.STRONG,
            hash = "2".repeat(64),
            tid = "trx778899"
        )

        // SMS arrived first, then Notification upgrades it
        val upgrade = PaymentEvidenceMatcher.deduplicateAndMerge(notifEv, listOf(smsEv))
        assertTrue(upgrade is DedupeResult.UpgradeMerge)
        val merged = (upgrade as DedupeResult.UpgradeMerge).merged
        assertEquals("ev_sms", merged.id)
        assertEquals(EvidenceSource.NOTIFICATION, merged.source)
        assertEquals(EvidenceStrength.STRONG, merged.strength)

        // Notification arrived first, later SMS is ignored without losing STRONG
        val ignoreWeaker = PaymentEvidenceMatcher.deduplicateAndMerge(smsEv, listOf(notifEv))
        assertTrue(ignoreWeaker is DedupeResult.DuplicateIgnored)

        // Identical contentHash is always ignored even if TID is blank
        val sameHash = PaymentEvidenceMatcher.deduplicateAndMerge(
            notifEv.copy(id = "ev_dup", transactionId = ""),
            listOf(notifEv.copy(transactionId = ""))
        )
        assertTrue(sameHash is DedupeResult.DuplicateIgnored)

        // Near-window cross-source merge without TID
        val smsNoTid = makeEvidence(
            id = "sms_notid",
            source = EvidenceSource.SMS,
            strength = EvidenceStrength.MEDIUM,
            tid = "",
            hash = "3".repeat(64),
            receivedAt = baseTime - 30_000L
        )
        val notifNoTid = makeEvidence(
            id = "notif_notid",
            source = EvidenceSource.NOTIFICATION,
            strength = EvidenceStrength.STRONG,
            tid = "",
            hash = "4".repeat(64),
            receivedAt = baseTime
        )
        val noTidMerge = PaymentEvidenceMatcher.deduplicateAndMerge(notifNoTid, listOf(smsNoTid))
        assertTrue(noTidMerge is DedupeResult.UpgradeMerge)
    }

    @Test
    fun `two orders with same amount produce AMBIGUOUS unless phone or ref breaks tie`() {
        val o1 = makeOrder(id = "o1", ref = "SK-111111", name = "Sana Ali", phone = "03001111111")
        val o2 = makeOrder(id = "o2", ref = "SK-222222", name = "Hina Tariq", phone = "03212222222")

        val neutralEv = makeEvidence(
            senderName = "",
            senderPhoneRaw = "",
            senderPhoneMasked = "",
            ref = ""
        )
        val ambiguous = PaymentEvidenceMatcher.evaluateMatch(neutralEv, listOf(o1, o2))
        assertEquals(MatchOutcomeType.AMBIGUOUS, ambiguous.outcome)
        assertEquals(2, ambiguous.candidates.size)
        assertEquals(OrderTrustLevel.UNCONFIRMED, ambiguous.trustLevel)

        // Matching normalized buyer phone (+923212222222 vs 03212222222) resolves ambiguity
        val phoneTieBreak = makeEvidence(
            senderName = "",
            senderPhoneRaw = "+923212222222",
            senderPhoneMasked = "0321***2222",
            ref = ""
        )
        val matchedByPhone = PaymentEvidenceMatcher.evaluateMatch(phoneTieBreak, listOf(o1, o2))
        assertEquals(MatchOutcomeType.MATCHED, matchedByPhone.outcome)
        assertEquals("o2", matchedByPhone.candidates.single().order.id)

        // Matching SK order reference resolves ambiguity
        val refTieBreak = makeEvidence(
            senderName = "",
            senderPhoneRaw = "",
            senderPhoneMasked = "",
            ref = "SK-111111"
        )
        val matchedByRef = PaymentEvidenceMatcher.evaluateMatch(refTieBreak, listOf(o1, o2))
        assertEquals(MatchOutcomeType.MATCHED, matchedByRef.outcome)
        assertEquals("o1", matchedByRef.candidates.single().order.id)
    }

    @Test
    fun `partial payments add up cleanly and final installment completes remaining balance`() {
        val orderInitial = makeOrder(id = "p1", total = 1_000L, paid = 0L, status = OrderStatus.PENDING)

        val firstPart = makeEvidence(id = "ev_p1", amount = 600L, tid = "T1")
        val res1 = PaymentEvidenceMatcher.evaluateMatch(firstPart, listOf(orderInitial))
        assertEquals(MatchOutcomeType.PARTIAL, res1.outcome)
        assertEquals(400L, res1.shortfallAfterPkr)

        val orderAfterFirst = orderInitial.copy(paidAmount = 600L, status = OrderStatus.PARTIAL)
        val secondPart = makeEvidence(id = "ev_p2", amount = 400L, tid = "T2", hash = "b".repeat(64))
        val res2 = PaymentEvidenceMatcher.evaluateMatch(secondPart, listOf(orderAfterFirst))
        assertEquals(MatchOutcomeType.MATCHED, res2.outcome)
        assertEquals(OrderTrustLevel.VERIFIED, res2.trustLevel)
    }

    @Test
    fun `overpayment reports difference cleanly`() {
        val order = makeOrder(id = "ov1", total = 1_000L, paid = 0L)
        val ev = makeEvidence(amount = 1_250L)
        val res = PaymentEvidenceMatcher.evaluateMatch(ev, listOf(order))
        assertEquals(MatchOutcomeType.OVERPAID, res.outcome)
        assertEquals(250L, res.overpaidDiffPkr)
        assertEquals(OrderTrustLevel.UNCONFIRMED, res.trustLevel)
    }

    @Test
    fun `expired orders respect configurable grace period and flag late payments`() {
        val expired30MinAgo = makeOrder(
            id = "exp_grace",
            expiresAt = baseTime - 30 * 60_000L
        )
        val expired5HoursAgo = makeOrder(
            id = "exp_dead",
            expiresAt = baseTime - 5 * 3600_000L
        )
        val ev = makeEvidence(receivedAt = baseTime)

        val graceRes = PaymentEvidenceMatcher.evaluateMatch(
            ev,
            listOf(expired30MinAgo),
            nowMs = baseTime,
            gracePeriodMs = 2 * 3600_000L
        )
        assertEquals(MatchOutcomeType.MATCHED, graceRes.outcome)
        assertTrue(graceRes.isLatePayment)

        val expiredRes = PaymentEvidenceMatcher.evaluateMatch(
            ev,
            listOf(expired5HoursAgo),
            nowMs = baseTime,
            gracePeriodMs = 2 * 3600_000L
        )
        assertEquals(MatchOutcomeType.NO_MATCH, expiredRes.outcome)
    }

    @Test
    fun `reused TID or spoofed sender triggers RED_FLAG`() {
        val paidOrder = makeOrder(id = "paid_ord", status = OrderStatus.PAID, paid = 1_500L)
        val openOrder = makeOrder(id = "open_ord", status = OrderStatus.PENDING, paid = 0L)
        val oldConfirmed = makeEvidence(
            id = "old_ev",
            tid = "TID555666",
            matchState = MatchState.CONFIRMED,
            matchedOrderId = "paid_ord"
        )
        val replayed = makeEvidence(
            id = "new_ev",
            tid = "tid-555666",
            hash = "c".repeat(64)
        )

        val replayEval = PaymentEvidenceMatcher.evaluateMatch(
            replayed,
            listOf(paidOrder, openOrder),
            existingEvidence = listOf(oldConfirmed)
        )
        assertEquals(MatchOutcomeType.RED_FLAG, replayEval.outcome)
        assertEquals(OrderTrustLevel.RED_FLAG, replayEval.trustLevel)

        val spoofEval = PaymentEvidenceMatcher.evaluateMatch(
            replayed.copy(transactionId = "TID999"),
            listOf(openOrder),
            senderPersonalOrSpoofed = true
        )
        assertEquals(MatchOutcomeType.RED_FLAG, spoofEval.outcome)
    }

    @Test
    fun `Roman Urdu fuzzy matcher handles Pakistani spelling variants`() {
        assertTrue(RomanUrduFuzzyMatcher.similarity("Muhammad Ali", "Muhamad Aly") >= 0.72f)
        assertTrue(RomanUrduFuzzyMatcher.similarity("Zainab", "Zaynab") >= 0.72f)
        assertTrue(RomanUrduFuzzyMatcher.similarity("Ayesha", "Aysha") >= 0.72f)
        assertTrue(RomanUrduFuzzyMatcher.similarity("Bilal", "Bilaal") >= 0.72f)
    }

    @Test
    fun `receipt cross-check flags missing or mismatched TIDs and confirms matching phone evidence`() {
        val storedStrong = makeEvidence(
            id = "phone1",
            source = EvidenceSource.NOTIFICATION,
            strength = EvidenceStrength.STRONG,
            confidence = ParserConfidence.HIGH,
            amount = 2_500L,
            tid = "EP445566"
        )

        val missingTid = PaymentEvidenceMatcher.crossCheckReceiptWithPhoneEvidence(
            receiptTid = "EP999999",
            detectedAmountPkr = 2_500L,
            expectedAmountPkr = 2_500L,
            linkedOrderId = "o1",
            phoneEvidence = listOf(storedStrong)
        )
        assertEquals(OrderTrustLevel.RED_FLAG, missingTid.trustLevel)
        assertTrue(missingTid.shouldUpgradeToScamAlert)

        val mismatchedAmt = PaymentEvidenceMatcher.crossCheckReceiptWithPhoneEvidence(
            receiptTid = "EP445566",
            detectedAmountPkr = 5_000L,
            expectedAmountPkr = 5_000L,
            linkedOrderId = "o1",
            phoneEvidence = listOf(storedStrong)
        )
        assertEquals(OrderTrustLevel.RED_FLAG, mismatchedAmt.trustLevel)
        assertTrue(mismatchedAmt.shouldUpgradeToScamAlert)

        val validCross = PaymentEvidenceMatcher.crossCheckReceiptWithPhoneEvidence(
            receiptTid = "ep445566",
            detectedAmountPkr = 2_500L,
            expectedAmountPkr = 2_500L,
            linkedOrderId = "o1",
            phoneEvidence = listOf(storedStrong)
        )
        assertEquals(OrderTrustLevel.VERIFIED, validCross.trustLevel)
        assertEquals("phone1", validCross.matchedEvidenceId)
    }

    @Test
    fun `property invariants hold across 150 randomized orders and evidence cases`() {
        val rng = Random(42)
        repeat(150) { idx ->
            val total = rng.nextLong(200L, 25_000L)
            val paidBefore = if (rng.nextBoolean()) rng.nextLong(0L, total - 1L) else 0L
            val remaining = total - paidBefore
            val status = if (paidBefore > 0L) OrderStatus.PARTIAL else OrderStatus.PENDING
            val order = makeOrder(
                id = "rand_$idx",
                total = total,
                paid = paidBefore,
                status = status,
                expiresAt = baseTime + rng.nextLong(-10_000L, 100_000_000L)
            )
            val paidOrd = makeOrder(id = "paid_$idx", total = total, paid = total, status = OrderStatus.PAID)
            val evAmount = rng.nextLong(50L, total + 1_000L)
            val strength = EvidenceStrength.entries[rng.nextInt(EvidenceStrength.entries.size)]
            val conf = ParserConfidence.entries[rng.nextInt(ParserConfidence.entries.size)]
            val ev = makeEvidence(
                id = "ev_rand_$idx",
                amount = evAmount,
                strength = strength,
                confidence = conf,
                source = when (strength) {
                    EvidenceStrength.STRONG -> EvidenceSource.NOTIFICATION
                    EvidenceStrength.MEDIUM -> EvidenceSource.SMS
                    EvidenceStrength.WEAK -> EvidenceSource.RECEIPT
                },
                hash = idx.toString().padStart(64, '0')
            )

            val result = PaymentEvidenceMatcher.evaluateMatch(
                evidence = ev,
                orders = listOf(order, paidOrd),
                nowMs = baseTime,
                gracePeriodMs = 60_000L
            )

            // Paid orders must never appear in candidates
            assertTrue(result.candidates.none { it.order.status == OrderStatus.PAID })

            // WEAK or LOW-confidence evidence must never yield VERIFIED trust level
            if (strength != EvidenceStrength.STRONG || conf != ParserConfidence.HIGH) {
                assertTrue(result.trustLevel != OrderTrustLevel.VERIFIED)
            }

            // Arithmetic conservation invariants
            when (result.outcome) {
                MatchOutcomeType.PARTIAL -> assertEquals(remaining, evAmount + result.shortfallAfterPkr)
                MatchOutcomeType.OVERPAID -> assertEquals(evAmount, remaining + result.overpaidDiffPkr)
                MatchOutcomeType.MATCHED -> assertEquals(remaining, evAmount)
                else -> Unit
            }
        }
    }
}
