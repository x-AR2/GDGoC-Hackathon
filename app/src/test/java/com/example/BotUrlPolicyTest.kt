package com.example

import com.example.whatsapp.BotUrlPolicy
import com.example.whatsapp.BridgeErrorKind
import com.example.whatsapp.BridgeHealthClient
import com.example.whatsapp.BridgeHealthState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class BotUrlPolicyTest {

    @Test
    fun `rejects stale emulator and placeholder saved AI URLs and falls back to buildConfig or default`() {
        val staleValues = listOf(
            "http://10.0.2.2:8787",
            "https://10.0.2.2:8787",
            "http://localhost:8787",
            "https://localhost:8787",
            "http://127.0.0.1:8787",
            "https://worker-not-set.invalid",
            "http://plain-http.example.com",
            ""
        )
        for (stale in staleValues) {
            assertEquals(
                "https://custom-worker.example.workers.dev",
                BotUrlPolicy.resolveEffectiveAiProxyUrl(
                    savedUrl = stale,
                    buildConfigUrl = "https://custom-worker.example.workers.dev"
                )
            )
            assertEquals(
                BotUrlPolicy.DEFAULT_AI_PROXY_URL,
                BotUrlPolicy.resolveEffectiveAiProxyUrl(
                    savedUrl = stale,
                    buildConfigUrl = ""
                )
            )
            assertEquals(
                BotUrlPolicy.DEFAULT_AI_PROXY_URL,
                BotUrlPolicy.resolveEffectiveAiProxyUrl(
                    savedUrl = stale,
                    buildConfigUrl = "http://10.0.2.2:8787"
                )
            )
        }
    }

    @Test
    fun `uses saved AI URL when it is valid https and not stale`() {
        val resolved = BotUrlPolicy.resolveEffectiveAiProxyUrl(
            savedUrl = "https://my-custom-worker.workers.dev/",
            buildConfigUrl = BotUrlPolicy.DEFAULT_AI_PROXY_URL
        )
        assertEquals("https://my-custom-worker.workers.dev", resolved)
    }

    @Test
    fun `validates non-https AI URLs strictly in release and permits http in debug`() {
        val releaseHttp = BotUrlPolicy.validateAiWorkerUrlInput(
            raw = "http://staging.example.com",
            isDebugBuild = false
        )
        assertFalse(releaseHttp.isValid)
        assertTrue(releaseHttp.errorEn!!.contains("https://"))

        val debugHttp = BotUrlPolicy.validateAiWorkerUrlInput(
            raw = "http://staging.example.com",
            isDebugBuild = true
        )
        assertTrue(debugHttp.isValid)

        val debugStale = BotUrlPolicy.validateAiWorkerUrlInput(
            raw = "http://10.0.2.2:8787",
            isDebugBuild = true
        )
        assertFalse(debugStale.isValid)
    }

    @Test
    fun `treats empty and dot-invalid bridge URLs as not configured`() {
        assertFalse(BotUrlPolicy.isBridgeConfigured(""))
        assertFalse(BotUrlPolicy.isBridgeConfigured("https://bridge-not-set.invalid"))
        assertFalse(BotUrlPolicy.isBridgeConfigured("https://bridge-not-set.invalid/"))
        assertFalse(BotUrlPolicy.isBridgeConfigured("http://10.0.2.2:3000"))
        assertEquals("", BotUrlPolicy.resolveEffectiveBridgeUrl("", "https://bridge-not-set.invalid"))

        assertTrue(BotUrlPolicy.isBridgeConfigured("https://bridge.example.com", isDebugBuild = false))
        assertEquals(
            "https://bridge.example.com",
            BotUrlPolicy.resolveEffectiveBridgeUrl("https://bridge.example.com/", "https://bridge-not-set.invalid")
        )
    }

    @Test
    fun `classifies bridge health responses and network errors accurately`() {
        val online = BridgeHealthClient.classifyHttpHealthResponse(200, """{"ok":true,"service":"wa-bridge"}""")
        assertTrue(online is BridgeHealthState.Online)

        val unauth = BridgeHealthClient.classifyHttpHealthResponse(401, """{"error":"Unauthorized"}""")
        assertTrue(unauth is BridgeHealthState.Error)
        assertEquals(BridgeErrorKind.UNAUTHORIZED, (unauth as BridgeHealthState.Error).kind)

        val asleep = BridgeHealthClient.classifyHttpHealthResponse(503, "Service Unavailable")
        assertTrue(asleep is BridgeHealthState.Error)
        assertEquals(BridgeErrorKind.SERVER_ASLEEP, (asleep as BridgeHealthState.Error).kind)

        val timeout = BridgeHealthClient.classifyException(SocketTimeoutException("timeout"))
        assertEquals(BridgeErrorKind.SERVER_ASLEEP, timeout.kind)

        val offline = BridgeHealthClient.classifyException(UnknownHostException("Unable to resolve host"))
        assertEquals(BridgeErrorKind.NO_INTERNET, offline.kind)
    }

    @Test
    fun `parses bridge status snapshots cleanly and rejects HTTP errors`() {
        val okRes = BridgeHealthClient.parseStatusResponse(
            200,
            """{"ok":true,"state":"connected","phoneMasked":"+92******4567","repliesToday":7,"dailyCap":35,"lastError":""}"""
        )
        assertTrue(okRes.isSuccess)
        val snap = okRes.getOrThrow()
        assertEquals("connected", snap.state)
        assertEquals("+92******4567", snap.phoneMasked)
        assertEquals(7, snap.repliesToday)
        assertEquals(35, snap.dailyCap)
        assertEquals("", snap.lastError)

        val errRes = BridgeHealthClient.parseStatusResponse(401, """{"ok":false,"error":"Unauthorized"}""")
        assertTrue(errRes.isFailure)
    }
}
