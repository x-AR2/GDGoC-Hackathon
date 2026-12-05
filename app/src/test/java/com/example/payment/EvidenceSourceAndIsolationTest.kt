package com.example.payment

import com.example.data.EvidenceSource as EvidenceChannel
import com.example.data.EvidenceStrength
import com.example.data.MatchState
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.ParserConfidence
import com.example.payment.capture.NotificationSource
import com.example.payment.capture.RawEvidenceInput
import com.example.payment.capture.ReceiptSource
import com.example.payment.capture.SimulatorSource
import com.example.payment.capture.SmsSource
import com.example.payment.matcher.DedupeResult
import com.example.payment.matcher.EvidenceSnapshot
import com.example.payment.matcher.MatchOutcomeType
import com.example.payment.matcher.OrderSnapshot
import com.example.payment.matcher.PaymentEvidenceMatcher
import com.example.payment.parser.ParsedPaymentResult
import com.example.payment.parser.PaymentDirection
import com.example.payment.parser.TextNormalizerAndHasher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceSourceAndIsolationTest {

    @Test
    fun `NotificationSource strictly drops WhatsApp and WhatsApp Business notifications`() {
        val wa = NotificationSource.capture(
            RawEvidenceInput.NotificationInput(
                packageName = "com.whatsapp",
                title = "Buyer",
                body = "EasyPaisa Rs 2500 received TID 11223344",
                receivedAtMs = 1_700_000_000_000L
            )
        )
        val waBiz = NotificationSource.capture(
            RawEvidenceInput.NotificationInput(
                packageName = "com.whatsapp.w4b",
                title = "Buyer",
                body = "EasyPaisa Rs 2500 received TID 11223344",
                receivedAtMs = 1_700_000_000_000L
            )
        )
        assertNull(wa)
        assertNull(waBiz)
    }

    @Test
    fun `SmsSource accepts 3737 official SMS and flags 03XX personal SMS`() {
        val official = SmsSource.capture(
            RawEvidenceInput.SmsInput(
                senderId = "3737",
                body = "Trx ID EP12345678 Received Rs. 2,500 from Zara Khan",
                receivedAtMs = 1_700_000_000_000L,
                allowlistedSenders = setOf("3737", "8558")
            )
        )
        assertNotNull(official)
        assertFalse(official!!.isSynthetic)
        assertEquals(EvidenceChannel.SMS, official.parsed?.source)
        assertEquals(2500L, official.parsed?.amountPkr)

        val personal = SmsSource.capture(
            RawEvidenceInput.SmsInput(
                senderId = "03001234567",
                body = "EasyPaisa Rs. 2,500 received TID EP12345678",
                receivedAtMs = 1_700_000_000_000L,
                allowlistedSenders = setOf("3737", "8558")
            )
        )
        assertNotNull(personal)
        assertNull(personal!!.parsed)
        assertTrue(personal.smsEvaluation?.triggerFakeAlertWarning == true)
    }

    @Test
    fun `SimulatorSource and ReceiptSource honor isSynthetic and never leak across pools`() {
        val simNotif = SimulatorSource(EvidenceChannel.NOTIFICATION).capture(
            RawEvidenceInput.SimulatorInput(
                channel = EvidenceChannel.NOTIFICATION,
                provider = "EasyPaisa",
                amountPkr = 1800L,
                senderName = "Hina",
                senderPhoneOrId = "03001234567",
                transactionId = "SIM8899",
                timestampMs = 1_700_000_100_000L
            )
        )
        assertNotNull(simNotif)
        assertTrue(simNotif!!.isSynthetic)
        assertEquals(EvidenceStrength.STRONG, simNotif.parsed?.strength)

        val simSpoofSms = SimulatorSource(EvidenceChannel.SMS).capture(
            RawEvidenceInput.SimulatorInput(
                channel = EvidenceChannel.SMS,
                provider = "EasyPaisa",
                amountPkr = 1800L,
                senderName = "Fake",
                senderPhoneOrId = "03001234567",
                transactionId = "SPOOF88",
                timestampMs = 1_700_000_100_000L
            )
        )
        assertNotNull(simSpoofSms)
        assertNull(simSpoofSms!!.parsed)
        assertTrue(simSpoofSms.smsEvaluation?.triggerFakeAlertWarning == true)

        val receiptLive = ReceiptSource.Live.capture(
            RawEvidenceInput.ReceiptInput(
                ParsedPaymentResult(
                    amountPkr = 1800L,
                    amountDecimalFormatted = "1800.00",
                    senderName = "Hina",
                    senderPhoneRaw = "",
                    senderPhoneMasked = "",
                    transactionId = "SIM8899",
                    timestampMs = 1_700_000_100_000L,
                    direction = PaymentDirection.INCOMING,
                    provider = "EasyPaisa",
                    source = EvidenceChannel.RECEIPT,
                    strength = EvidenceStrength.WEAK,
                    parserId = "rcpt_v1",
                    parserVersion = 1,
                    parserConfidence = ParserConfidence.HIGH,
                    contentHash = TextNormalizerAndHasher.sha256Hex("rcpt")
                )
            )
        )
        assertFalse(receiptLive!!.isSynthetic)
        assertEquals(EvidenceStrength.WEAK, receiptLive.parsed?.strength)
    }

    @Test
    fun `matcher prevents real and synthetic evidence or orders from ever mixing`() {
        val realOrder = OrderSnapshot(
            id = "real_ord",
            customerName = "Ayesha Khan",
            customerPhone = "03001234567",
            orderRef = "SK-REAL",
            totalAmount = 2500L,
            paidAmount = 0L,
            status = OrderStatus.PENDING,
            createdAtMs = 1_700_000_000_000L,
            expiresAtMs = 1_700_086_400_000L,
            isSynthetic = false
        )
        val simOrder = realOrder.copy(id = "sim_ord", orderRef = "SK-SIM", isSynthetic = true)

        val simEvidence = EvidenceSnapshot(
            id = "sim_ev",
            source = EvidenceChannel.NOTIFICATION,
            strength = EvidenceStrength.STRONG,
            provider = "EasyPaisa",
            amountPkr = 2500L,
            senderName = "Ayesha Khan",
            senderPhoneMasked = "0300***4567",
            transactionId = "TIDMIX01",
            receivedAtMs = 1_700_000_500_000L,
            parserId = "sim_v1",
            parserConfidence = ParserConfidence.HIGH,
            contentHash = "a".repeat(64),
            isSynthetic = true
        )
        val realEvidence = simEvidence.copy(id = "real_ev", contentHash = "b".repeat(64), isSynthetic = false)

        // Dedupe treats same TID across real/synthetic pools as separate records
        val dedupe = PaymentEvidenceMatcher.deduplicateAndMerge(simEvidence, listOf(realEvidence))
        assertTrue(dedupe is DedupeResult.NewEvidence)

        // Synthetic evidence can ONLY match synthetic order
        val simAgainstRealOnly = PaymentEvidenceMatcher.evaluateMatch(
            evidence = simEvidence,
            orders = listOf(realOrder)
        )
        assertEquals(MatchOutcomeType.NO_MATCH, simAgainstRealOnly.outcome)

        val realAgainstSimOnly = PaymentEvidenceMatcher.evaluateMatch(
            evidence = realEvidence,
            orders = listOf(simOrder)
        )
        assertEquals(MatchOutcomeType.NO_MATCH, realAgainstSimOnly.outcome)

        val simAgainstBoth = PaymentEvidenceMatcher.evaluateMatch(
            evidence = simEvidence,
            orders = listOf(realOrder, simOrder)
        )
        assertEquals(MatchOutcomeType.MATCHED, simAgainstBoth.outcome)
        assertEquals("sim_ord", simAgainstBoth.candidates.first().order.id)
        assertEquals(OrderTrustLevel.VERIFIED, simAgainstBoth.trustLevel)

        // Cross-check receipt also isolates isSynthetic
        val cross = PaymentEvidenceMatcher.crossCheckReceiptWithPhoneEvidence(
            receiptTid = "TIDMIX01",
            detectedAmountPkr = 2500L,
            expectedAmountPkr = 2500L,
            linkedOrderId = "real_ord",
            phoneEvidence = listOf(simEvidence.copy(matchState = MatchState.CONFIRMED, matchedOrderId = "sim_ord")),
            isSynthetic = false
        )
        assertEquals(OrderTrustLevel.RED_FLAG, cross.trustLevel)
        assertTrue(cross.shouldUpgradeToScamAlert)
    }
}
