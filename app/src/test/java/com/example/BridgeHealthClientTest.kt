package com.example

import com.example.whatsapp.BridgeHealthClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeHealthClientTest {

    @Test
    fun `parseQrResponse handles pending state without treating it as an error`() {
        val pending = BridgeHealthClient.parseQrResponse(
            200,
            """{"ok":true,"qr":"","expiresAtMs":0,"state":"waiting_for_link","pending":true}"""
        )
        assertTrue(pending.ok)
        assertTrue(pending.pending)
        assertEquals("", pending.qrPayload)
    }

    @Test
    fun `parseQrResponse extracts QR payload and expiry when ready`() {
        val ready = BridgeHealthClient.parseQrResponse(
            200,
            """{"ok":true,"qr":"2@abc,def,ghi","expiresAtMs":1700000123456,"state":"waiting_for_link","pending":false}"""
        )
        assertTrue(ready.ok)
        assertFalse(ready.pending)
        assertEquals("2@abc,def,ghi", ready.qrPayload)
        assertEquals(1700000123456L, ready.expiresAtMs)
    }

    @Test
    fun `parseQrResponse marks connected bridge as non-pending error`() {
        val connected = BridgeHealthClient.parseQrResponse(
            200,
            """{"ok":true,"qr":"","expiresAtMs":0,"state":"connected","pending":false}"""
        )
        assertFalse(connected.ok)
        assertFalse(connected.pending)
        assertTrue(connected.messageEn.contains("already connected", ignoreCase = true))
    }

    @Test
    fun `parseStatusResponse parses active QR payload and expiry`() {
        val res = BridgeHealthClient.parseStatusResponse(
            200,
            """{"ok":true,"state":"waiting_for_link","phoneMasked":"","repliesToday":2,"dailyCap":35,"lastError":"","qr":"2@qrfromstatus","qrExpiresAtMs":1700000999000}"""
        )
        assertTrue(res.isSuccess)
        val snap = res.getOrThrow()
        assertEquals("waiting_for_link", snap.state)
        assertEquals(2, snap.repliesToday)
        assertEquals(35, snap.dailyCap)
        assertEquals("2@qrfromstatus", snap.qrPayload)
        assertEquals(1700000999000L, snap.qrExpiresAtMs)
        assertTrue(snap.installMatched)
    }

    @Test
    fun `parseStatusResponse extracts installMatched false and sessionId`() {
        val res = BridgeHealthClient.parseStatusResponse(
            200,
            """{"ok":true,"state":"disconnected","phoneMasked":"","repliesToday":0,"dailyCap":35,"installMatched":false,"sessionId":"sess_99"}"""
        )
        assertTrue(res.isSuccess)
        val snap = res.getOrThrow()
        assertFalse(snap.installMatched)
        assertEquals("sess_99", snap.sessionId)
    }

    @Test
    fun `parseStatusResponse parses Dev telemetry fields`() {
        val res = BridgeHealthClient.parseStatusResponse(
            200,
            """{"ok":true,"state":"connected","connectionState":"connected","lastStatusCode":200,"activeSessions":1,"lastIncomingAtMs":1700000100000,"lastReplyAtMs":1700000102000,"botActive":true,"phoneMasked":"+92******4567","repliesToday":3,"dailyCap":35,"lastError":""}"""
        )
        assertTrue(res.isSuccess)
        val snap = res.getOrThrow()
        assertEquals("connected", snap.connectionState)
        assertEquals(200, snap.lastStatusCode)
        assertEquals(1, snap.activeSessions)
        assertEquals(1700000100000L, snap.lastIncomingAtMs)
        assertEquals(1700000102000L, snap.lastReplyAtMs)
        assertEquals(true, snap.botActive)
    }

    @Test
    fun `parsePaymentConfigResponse extracts active mode, masked Safepay key, and AI provider chain`() {
        val res = BridgeHealthClient.parsePaymentConfigResponse(
            200,
            """{"ok":true,"activeMode":"safepay_sandbox","safepayEnv":"sandbox","demoEnabled":true,"hasSafepayPublicKey":true,"safepayPublicKeyMasked":"sec_sa...9012","hasSafepaySecret":true,"hasWebhookSecret":false,"aiProviders":["openrouter","gemini","groq"]}"""
        )
        assertTrue(res.isSuccess)
        val cfg = res.getOrThrow()
        assertEquals("safepay_sandbox", cfg.activeMode)
        assertEquals("sandbox", cfg.safepayEnv)
        assertTrue(cfg.demoEnabled)
        assertTrue(cfg.hasSafepayPublicKey)
        assertEquals("sec_sa...9012", cfg.safepayPublicKeyMasked)
        assertTrue(cfg.hasSafepaySecret)
        assertFalse(cfg.hasWebhookSecret)
        assertEquals(listOf("openrouter", "gemini", "groq"), cfg.aiProviders)
    }
}
