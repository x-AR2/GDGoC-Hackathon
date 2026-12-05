package com.example

import com.example.whatsapp.GuardrailBlockReason
import com.example.whatsapp.RecentOrderFingerprint
import com.example.whatsapp.WhatsAppGuardrails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppGuardrailsTest {

    @Test
    fun `blocks live WhatsApp reply when catalogue has no available products`() {
        val res = WhatsAppGuardrails.evaluateAutoReply(
            hasAvailableProducts = false,
            todayAutoReplies = 0,
            dailyReplyCap = 35,
            senderTodayCount = 0,
            lastSenderReplyAtMs = 0L,
            nowMs = 100_000L
        )
        assertFalse(res.allowed)
        assertEquals(GuardrailBlockReason.EMPTY_CATALOGUE, res.reason)
        assertTrue(res.message.contains("Bot Setup", ignoreCase = true))
    }

    @Test
    fun `blocks once global daily free-tier cap is reached`() {
        val res = WhatsAppGuardrails.evaluateAutoReply(
            hasAvailableProducts = true,
            todayAutoReplies = 35,
            dailyReplyCap = 35,
            senderTodayCount = 1,
            lastSenderReplyAtMs = 0L,
            nowMs = 100_000L
        )
        assertFalse(res.allowed)
        assertEquals(GuardrailBlockReason.DAILY_CAP_REACHED, res.reason)
    }

    @Test
    fun `warns at 80 percent of daily cap while still allowing reply`() {
        val res = WhatsAppGuardrails.evaluateAutoReply(
            hasAvailableProducts = true,
            todayAutoReplies = 28,
            dailyReplyCap = 35,
            senderTodayCount = 2,
            lastSenderReplyAtMs = 0L,
            nowMs = 100_000L
        )
        assertTrue(res.allowed)
        assertTrue(res.warningMessage.contains("28/35"))
    }

    @Test
    fun `enforces per-sender daily cap and short cooldown against loops`() {
        val cooldown = WhatsAppGuardrails.evaluateAutoReply(
            hasAvailableProducts = true,
            todayAutoReplies = 4,
            dailyReplyCap = 35,
            senderTodayCount = 2,
            lastSenderReplyAtMs = 98_500L,
            nowMs = 100_000L
        )
        assertFalse(cooldown.allowed)
        assertEquals(GuardrailBlockReason.COOLDOWN, cooldown.reason)

        val senderCapDefault = WhatsAppGuardrails.evaluateAutoReply(
            hasAvailableProducts = true,
            todayAutoReplies = 10,
            dailyReplyCap = WhatsAppGuardrails.DEFAULT_DAILY_CAP,
            senderTodayCount = WhatsAppGuardrails.DEFAULT_PER_SENDER_DAILY_CAP,
            lastSenderReplyAtMs = 10_000L,
            nowMs = 100_000L
        )
        assertFalse(senderCapDefault.allowed)
        assertEquals(GuardrailBlockReason.SENDER_DAILY_CAP, senderCapDefault.reason)

        val senderCapCustom = WhatsAppGuardrails.evaluateAutoReply(
            hasAvailableProducts = true,
            todayAutoReplies = 10,
            dailyReplyCap = WhatsAppGuardrails.DEFAULT_DAILY_CAP,
            senderTodayCount = 10,
            perSenderDailyCap = 10,
            lastSenderReplyAtMs = 10_000L,
            nowMs = 100_000L
        )
        assertFalse(senderCapCustom.allowed)
        assertEquals(GuardrailBlockReason.SENDER_DAILY_CAP, senderCapCustom.reason)
    }

    @Test
    fun `detects duplicate recent WhatsApp orders within 2 minutes`() {
        val recent = listOf(
            RecentOrderFingerprint(
                senderKey = "buyer_1",
                normalizedItems = "1x pink lawn suit",
                totalAmountPkr = 3500L,
                createdAtMs = 100_000L
            )
        )
        assertTrue(
            WhatsAppGuardrails.isDuplicateRecentOrder(
                recentOrders = recent,
                senderKey = "buyer_1",
                orderedItemsSummary = " 1x Pink Lawn Suit ",
                totalAmountPkr = 3500L,
                nowMs = 150_000L
            )
        )
        assertFalse(
            WhatsAppGuardrails.isDuplicateRecentOrder(
                recentOrders = recent,
                senderKey = "buyer_1",
                orderedItemsSummary = "1x Pink Lawn Suit",
                totalAmountPkr = 3500L,
                nowMs = 260_000L
            )
        )
    }

    @Test
    fun `filters WhatsApp non-text system notifications`() {
        assertTrue(WhatsAppGuardrails.isIgnoredWhatsAppSystemText("Missed voice call"))
        assertTrue(WhatsAppGuardrails.isIgnoredWhatsAppSystemText("2 new messages"))
        assertTrue(WhatsAppGuardrails.isIgnoredWhatsAppSystemText("Sticker"))
        assertFalse(WhatsAppGuardrails.isIgnoredWhatsAppSystemText("Assalam-o-Alaikum price please"))
    }
}
