package com.example.whatsapp

import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

enum class BridgeErrorKind {
    NO_INTERNET,
    SERVER_ASLEEP,
    UNAUTHORIZED,
    OTHER
}

sealed interface BridgeHealthState {
    data object NotConfigured : BridgeHealthState
    data object Checking : BridgeHealthState
    data class Online(val detail: String = "") : BridgeHealthState
    data class Error(
        val kind: BridgeErrorKind,
        val messageEn: String,
        val messageUrdu: String,
        val technicalDetail: String = ""
    ) : BridgeHealthState
}

data class BridgePairingResult(
    val ok: Boolean,
    val code: String = "",
    val qrPayload: String = "",
    val expiresAtMs: Long = 0L,
    val messageEn: String = "",
    val messageUrdu: String = "",
    val pending: Boolean = false
)

data class BridgeStatusSnapshot(
    val state: String = "disconnected",
    val connectionState: String = "closed",
    val lastStatusCode: Int = 0,
    val activeSessions: Int = 0,
    val lastIncomingAtMs: Long = 0L,
    val lastReplyAtMs: Long = 0L,
    val botActive: Boolean? = null,
    val phoneMasked: String = "",
    val repliesToday: Int = 0,
    val dailyCap: Int = 500,
    val lastError: String = "",
    val qrPayload: String = "",
    val qrExpiresAtMs: Long = 0L,
    val installMatched: Boolean = true,
    val sessionId: String = "",
    val whitelistedNumbers: List<String> = emptyList(),
    val botInstructions: String = "",
    val repliesPerMinCap: Int = 25,
    val customerHourlyCap: Int = 50,
    val delayMinMs: Int = 3000,
    val delayMaxMs: Int = 8000
)

data class BridgeBehaviorConfig(
    val botInstructions: String = "",
    val dailyCap: Int = 500,
    val repliesPerMinCap: Int = 25,
    val customerHourlyCap: Int = 50,
    val delayMinMs: Int = 3000,
    val delayMaxMs: Int = 8000
)

data class BridgePaymentConfigStatus(
    val activeMode: String = "demo_sandbox",
    val safepayEnv: String = "sandbox",
    val demoEnabled: Boolean = true,
    val hasSafepayPublicKey: Boolean = false,
    val safepayPublicKeyMasked: String = "",
    val hasSafepaySecret: Boolean = false,
    val hasWebhookSecret: Boolean = false,
    val aiProviders: List<String> = emptyList()
)

data class BridgeTestReplyResult(
    val ok: Boolean,
    val targetJidMasked: String = "",
    val sentAtMs: Long = 0L,
    val messageEn: String = "",
    val messageUrdu: String = ""
)

class BridgeHealthClient(
    private val client: OkHttpClient = defaultHttpClient(),
    private val tokenProvider: suspend () -> String? = {
        runCatching { Firebase.auth.currentUser?.getIdToken(false)?.await()?.token }.getOrNull()
    }
) {

    suspend fun checkHealth(baseUrl: String): BridgeHealthState = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext BridgeHealthState.NotConfigured
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val endpoint = "$normalized/health"
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .get()
            .header("Accept", "application/json")
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }

        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                classifyHttpHealthResponse(res.code, body, res.message)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            classifyException(e)
        }
    }

    suspend fun fetchStatus(
        baseUrl: String,
        installId: String = ""
    ): Result<BridgeStatusSnapshot> = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext Result.failure(IllegalStateException("WhatsApp bridge is not set up yet."))
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val endpoint = "$normalized/status"
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .get()
            .header("Accept", "application/json")
        if (installId.isNotBlank()) {
            reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
        }
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }

        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                parseStatusResponse(res.code, raw)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun requestPairingCode(
        baseUrl: String,
        phoneNumber: String,
        installId: String = ""
    ): BridgePairingResult =
        withContext(Dispatchers.IO) {
            if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
                return@withContext BridgePairingResult(
                    ok = false,
                    messageEn = "WhatsApp bridge is not set up yet.",
                    messageUrdu = "WhatsApp bridge abhi set up nahi hai."
                )
            }
            val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
            val endpoint = "$normalized/link/code"
            val payload = JSONObject().apply {
                put("phone", phoneNumber.trim())
                if (installId.isNotBlank()) put("installId", installId.trim())
            }.toString()
            val reqBuilder = Request.Builder()
                .url(endpoint)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
            if (installId.isNotBlank()) {
                reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
            }
            val idToken = tokenProvider()?.trim().orEmpty()
            if (idToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $idToken")
            }
            try {
                client.newCall(reqBuilder.build()).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val json = runCatching { JSONObject(raw) }.getOrNull()
                    if (!res.isSuccessful) {
                        val serverErr = json?.optString("error", "").orEmpty().trim()
                        return@withContext BridgePairingResult(
                            ok = false,
                            messageEn = when {
                                res.code == 401 || res.code == 403 ->
                                    "Bridge returned ${res.code} (unauthorized). Sign in again and retry."
                                serverErr.isNotBlank() -> serverErr
                                else -> "Bridge could not issue a pairing code (HTTP ${res.code})."
                            },
                            messageUrdu = when {
                                res.code == 401 || res.code == 403 ->
                                    "Bridge ne ijazat nahi di (${res.code}). Dobara sign in karke try karein."
                                serverErr.isNotBlank() -> serverErr
                                else -> "Bridge se linking code nahi mil saka (HTTP ${res.code})."
                            }
                        )
                    }
                    val code = json?.optString("code", "").orEmpty()
                        .ifBlank { json?.optString("pairingCode", "").orEmpty() }
                    val expiresAtMs = json?.optLong("expiresAtMs", 0L) ?: 0L
                    if (code.isBlank()) {
                        return@withContext BridgePairingResult(
                            ok = false,
                            messageEn = "Bridge is online but did not return a pairing code.",
                            messageUrdu = "Bridge online hai magar pairing code nahi bheja."
                        )
                    }
                    BridgePairingResult(ok = true, code = code, expiresAtMs = expiresAtMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = classifyException(e)
                BridgePairingResult(ok = false, messageEn = err.messageEn, messageUrdu = err.messageUrdu)
            }
        }

    suspend fun requestQrToken(
        baseUrl: String,
        forceRefresh: Boolean = false,
        installId: String = ""
    ): BridgePairingResult =
        withContext(Dispatchers.IO) {
            if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
                return@withContext BridgePairingResult(
                    ok = false,
                    messageEn = "WhatsApp bridge is not set up yet.",
                    messageUrdu = "WhatsApp bridge abhi set up nahi hai."
                )
            }
            val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
            val endpoint = if (forceRefresh) "$normalized/link/qr?refresh=1" else "$normalized/link/qr"
            val reqBuilder = Request.Builder()
                .url(endpoint)
                .get()
                .header("Accept", "application/json")
            if (installId.isNotBlank()) {
                reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
            }
            val idToken = tokenProvider()?.trim().orEmpty()
            if (idToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $idToken")
            }
            try {
                client.newCall(reqBuilder.build()).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    parseQrResponse(res.code, raw)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = classifyException(e)
                BridgePairingResult(ok = false, messageEn = err.messageEn, messageUrdu = err.messageUrdu)
            }
        }

    suspend fun sendHeartbeat(
        baseUrl: String,
        installId: String,
        fcmToken: String = ""
    ): Result<BridgeStatusSnapshot> = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext Result.failure(IllegalStateException("WhatsApp bridge is not set up yet."))
        }
        val cleanInstallId = installId.trim()
        if (cleanInstallId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("installId is required"))
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val endpoint = "$normalized/heartbeat"
        val payload = JSONObject().apply {
            put("installId", cleanInstallId)
            if (fcmToken.isNotBlank()) put("fcmToken", fcmToken.trim())
        }.toString()
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header(HEADER_INSTALL_ID, cleanInstallId)
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                parseStatusResponse(res.code, raw)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun disconnect(
        baseUrl: String,
        installId: String = ""
    ): BridgePairingResult =
        withContext(Dispatchers.IO) {
            if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
                return@withContext BridgePairingResult(
                    ok = false,
                    messageEn = "WhatsApp bridge is not set up yet.",
                    messageUrdu = "WhatsApp bridge abhi set up nahi hai."
                )
            }
            val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
            val endpoint = "$normalized/disconnect"
            val payload = JSONObject().apply {
                if (installId.isNotBlank()) put("installId", installId.trim())
            }.toString()
            val reqBuilder = Request.Builder()
                .url(endpoint)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
            if (installId.isNotBlank()) {
                reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
            }
            val idToken = tokenProvider()?.trim().orEmpty()
            if (idToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $idToken")
            }
            try {
                client.newCall(reqBuilder.build()).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val json = runCatching { JSONObject(raw) }.getOrNull()
                    if (!res.isSuccessful) {
                        val serverErr = json?.optString("error", "").orEmpty().trim()
                        return@withContext BridgePairingResult(
                            ok = false,
                            messageEn = serverErr.ifBlank { "Could not disconnect WhatsApp (HTTP ${res.code})." },
                            messageUrdu = serverErr.ifBlank { "WhatsApp disconnect nahi ho saka (HTTP ${res.code})." }
                        )
                    }
                    BridgePairingResult(
                        ok = true,
                        messageEn = "WhatsApp disconnected and setup data deleted.",
                        messageUrdu = "WhatsApp disconnect ho gaya aur setup data delete ho gaya."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = classifyException(e)
                BridgePairingResult(ok = false, messageEn = err.messageEn, messageUrdu = err.messageUrdu)
            }
        }

    suspend fun connect(
        baseUrl: String,
        installId: String = ""
    ): Result<BridgeStatusSnapshot> = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext Result.failure(IllegalStateException("WhatsApp bridge is not set up yet."))
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val endpoint = "$normalized/connect"
        val payload = JSONObject().apply {
            if (installId.isNotBlank()) put("installId", installId.trim())
        }.toString()
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
        if (installId.isNotBlank()) {
            reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
        }
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                parseStatusResponse(res.code, raw)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun resetSession(
        baseUrl: String,
        installId: String = ""
    ): BridgePairingResult = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext BridgePairingResult(
                ok = false,
                messageEn = "WhatsApp bridge is not set up yet.",
                messageUrdu = "WhatsApp bridge abhi set up nahi hai."
            )
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val endpoint = "$normalized/reset"
        val payload = JSONObject().apply {
            if (installId.isNotBlank()) put("installId", installId.trim())
        }.toString()
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
        if (installId.isNotBlank()) {
            reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
        }
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!res.isSuccessful) {
                    val serverErr = json?.optString("error", "").orEmpty().trim()
                    return@withContext BridgePairingResult(
                        ok = false,
                        messageEn = serverErr.ifBlank { "Could not reset session (HTTP ${res.code})." },
                        messageUrdu = serverErr.ifBlank { "Session reset nahi ho saka (HTTP ${res.code})." }
                    )
                }
                BridgePairingResult(
                    ok = true,
                    messageEn = "WhatsApp session reset. Link again with QR or pairing code.",
                    messageUrdu = "WhatsApp session reset ho gaya. QR ya pairing code se dobara link karein."
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val err = classifyException(e)
            BridgePairingResult(ok = false, messageEn = err.messageEn, messageUrdu = err.messageUrdu)
        }
    }

    suspend fun sendTestReply(
        baseUrl: String,
        phoneNumber: String,
        text: String = "",
        installId: String = ""
    ): BridgeTestReplyResult = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext BridgeTestReplyResult(
                ok = false,
                messageEn = "WhatsApp bridge is not set up yet.",
                messageUrdu = "WhatsApp bridge abhi set up nahi hai."
            )
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val endpoint = "$normalized/test-reply"
        val payload = JSONObject().apply {
            put("phone", phoneNumber.trim())
            if (text.isNotBlank()) put("text", text.trim())
        }.toString()
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
        if (installId.isNotBlank()) {
            reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
        }
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!res.isSuccessful) {
                    val serverErr = runCatching { json?.optString("error", "").orEmpty() }
                        .getOrDefault("")
                        .trim()
                        .ifBlank { extractJsonStringField(raw, "error").trim() }
                    return@withContext BridgeTestReplyResult(
                        ok = false,
                        messageEn = serverErr.ifBlank { "Test reply failed (HTTP ${res.code})." },
                        messageUrdu = serverErr.ifBlank { "Test reply fail ho gaya (HTTP ${res.code})." }
                    )
                }
                val masked = runCatching { json?.optString("targetJidMasked", "").orEmpty() }
                    .getOrDefault("")
                    .ifBlank { extractJsonStringField(raw, "targetJidMasked") }
                val sentAtMs = runCatching {
                    if (json != null && json.has("sentAtMs")) json.optLong("sentAtMs", 0L) else null
                }.getOrNull() ?: extractJsonLongField(raw, "sentAtMs") ?: 0L
                BridgeTestReplyResult(
                    ok = true,
                    targetJidMasked = masked,
                    sentAtMs = sentAtMs,
                    messageEn = if (masked.isNotBlank()) "Test reply sent to $masked." else "Test reply sent.",
                    messageUrdu = if (masked.isNotBlank()) "Test reply $masked par bhej diya gaya." else "Test reply bhej diya gaya."
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val err = classifyException(e)
            BridgeTestReplyResult(ok = false, messageEn = err.messageEn, messageUrdu = err.messageUrdu)
        }
    }

    suspend fun clearLogs(
        baseUrl: String,
        installId: String = ""
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext Result.failure(IllegalStateException("WhatsApp bridge is not set up yet."))
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val endpoint = "$normalized/logs/clear"
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post("{}".toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
        if (installId.isNotBlank()) {
            reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
        }
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${res.code}"))
                }
                val json = runCatching { JSONObject(raw) }.getOrNull()
                val deleted = runCatching {
                    if (json != null && json.has("deleted")) json.optInt("deleted", 0) else null
                }.getOrNull() ?: extractJsonIntField(raw, "deleted") ?: 0
                Result.success(deleted)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateWhitelist(
        baseUrl: String,
        numbers: List<String>,
        installId: String = ""
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext Result.failure(IllegalStateException("WhatsApp bridge is not set up yet."))
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val endpoint = "$normalized/whitelist"
        val jsonArray = JSONArray().apply {
            numbers.forEach { put(it) }
        }
        val payload = JSONObject().apply {
            put("numbers", jsonArray)
        }.toString()
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
        if (installId.isNotBlank()) {
            reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
        }
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!res.isSuccessful) {
                    val serverErr = json?.optString("error", "").orEmpty().trim()
                    return@withContext Result.failure(
                        IllegalStateException(serverErr.ifBlank { "HTTP ${res.code}" })
                    )
                }
                val arr = json?.optJSONArray("whitelistedNumbers")
                val updated = if (arr != null) {
                    buildList {
                        for (i in 0 until arr.length()) {
                            val item = arr.optString(i, "").trim()
                            if (item.isNotBlank()) add(item)
                        }
                    }
                } else {
                    numbers
                }
                Result.success(updated)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateBehavior(
        baseUrl: String,
        config: BridgeBehaviorConfig,
        installId: String = ""
    ): Result<BridgeBehaviorConfig> = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext Result.failure(IllegalStateException("WhatsApp bridge is not set up yet."))
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val endpoint = "$normalized/behavior"
        val payload = JSONObject().apply {
            put("botInstructions", config.botInstructions.trim().take(600))
            put("dailyCap", config.dailyCap.coerceIn(1, 5000))
            put("repliesPerMinCap", config.repliesPerMinCap.coerceIn(1, 120))
            put("customerHourlyCap", config.customerHourlyCap.coerceIn(1, 500))
            put("delayMinMs", config.delayMinMs.coerceIn(0, 30_000))
            put("delayMaxMs", config.delayMaxMs.coerceIn(config.delayMinMs.coerceIn(0, 30_000), 60_000))
        }.toString()
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
        if (installId.isNotBlank()) {
            reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
        }
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!res.isSuccessful) {
                    val serverErr = json?.optString("error", "").orEmpty().trim()
                    return@withContext Result.failure(
                        IllegalStateException(serverErr.ifBlank { "HTTP ${res.code}" })
                    )
                }
                Result.success(
                    BridgeBehaviorConfig(
                        botInstructions = json?.optString("botInstructions", config.botInstructions) ?: config.botInstructions,
                        dailyCap = json?.optInt("dailyCap", config.dailyCap) ?: config.dailyCap,
                        repliesPerMinCap = json?.optInt("repliesPerMinCap", config.repliesPerMinCap) ?: config.repliesPerMinCap,
                        customerHourlyCap = json?.optInt("customerHourlyCap", config.customerHourlyCap) ?: config.customerHourlyCap,
                        delayMinMs = json?.optInt("delayMinMs", config.delayMinMs) ?: config.delayMinMs,
                        delayMaxMs = json?.optInt("delayMaxMs", config.delayMaxMs) ?: config.delayMaxMs
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchPaymentConfig(
        baseUrl: String,
        installId: String = ""
    ): Result<BridgePaymentConfigStatus> = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext Result.failure(IllegalStateException("WhatsApp bridge is not set up yet."))
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val reqBuilder = Request.Builder()
            .url("$normalized/payment-config")
            .get()
            .header("Accept", "application/json")
        if (installId.isNotBlank()) {
            reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
        }
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                parsePaymentConfigResponse(res.code, raw)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updatePaymentConfig(
        baseUrl: String,
        safepayPublicKey: String? = null,
        safepaySecret: String? = null,
        safepayWebhookSecret: String? = null,
        safepayEnv: String = "sandbox",
        demoEnabled: Boolean = true,
        installId: String = ""
    ): Result<BridgePaymentConfigStatus> = withContext(Dispatchers.IO) {
        if (!BotUrlPolicy.isBridgeConfigured(baseUrl)) {
            return@withContext Result.failure(IllegalStateException("WhatsApp bridge is not set up yet."))
        }
        val normalized = BotUrlPolicy.normalizeUrl(baseUrl)
        val payload = JSONObject().apply {
            if (safepayPublicKey != null) put("safepayPublicKey", safepayPublicKey.trim())
            if (safepaySecret != null) put("safepaySecret", safepaySecret.trim())
            if (safepayWebhookSecret != null) put("safepayWebhookSecret", safepayWebhookSecret.trim())
            put("safepayEnv", if (safepayEnv == "production") "production" else "sandbox")
            put("demoEnabled", demoEnabled)
        }.toString()
        val reqBuilder = Request.Builder()
            .url("$normalized/payment-config")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
        if (installId.isNotBlank()) {
            reqBuilder.header(HEADER_INSTALL_ID, installId.trim())
        }
        val idToken = tokenProvider()?.trim().orEmpty()
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }
        try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                parsePaymentConfigResponse(res.code, raw)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        const val HEADER_INSTALL_ID = "X-Install-Id"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(50, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        fun parseQrResponse(statusCode: Int, rawBody: String): BridgePairingResult {
            val trimmed = rawBody.trim()
            val json = runCatching { JSONObject(trimmed) }.getOrNull()
            if (statusCode !in 200..299) {
                val serverErr = runCatching { json?.optString("error", "").orEmpty() }
                    .getOrDefault("")
                    .trim()
                    .ifBlank { extractJsonStringField(trimmed, "error").trim() }
                return BridgePairingResult(
                    ok = false,
                    messageEn = when {
                        statusCode == 401 || statusCode == 403 ->
                            "Bridge returned $statusCode (unauthorized). Sign in again and retry."
                        serverErr.isNotBlank() -> serverErr
                        else -> "Bridge could not load QR code (HTTP $statusCode)."
                    },
                    messageUrdu = when {
                        statusCode == 401 || statusCode == 403 ->
                            "Bridge ne ijazat nahi di ($statusCode). Dobara sign in karke try karein."
                        serverErr.isNotBlank() -> serverErr
                        else -> "Bridge se QR load nahi ho saka (HTTP $statusCode)."
                    }
                )
            }
            val state = runCatching { json?.optString("state", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "state")
            val pending = runCatching {
                if (json != null && json.has("pending")) json.optBoolean("pending", false) else null
            }.getOrNull() ?: extractJsonBooleanField(trimmed, "pending") ?: false
            val qr = runCatching { json?.optString("qr", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: runCatching { json?.optString("qrPayload", "") }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "qr")
                    .ifBlank { extractJsonStringField(trimmed, "qrPayload") }
            val expiresAtMs = (runCatching {
                if (json != null && json.has("expiresAtMs")) json.optLong("expiresAtMs", 0L) else null
            }.getOrNull() ?: extractJsonLongField(trimmed, "expiresAtMs") ?: 0L).coerceAtLeast(0L)

            if (qr.isBlank()) {
                return when {
                    state == "connected" -> BridgePairingResult(
                        ok = false,
                        messageEn = "WhatsApp is already connected on this bridge.",
                        messageUrdu = "WhatsApp pehle se is bridge par connected hai."
                    )
                    pending || state == "waiting_for_link" -> BridgePairingResult(
                        ok = true,
                        pending = true,
                        messageEn = "Generating WhatsApp QR code...",
                        messageUrdu = "WhatsApp QR code tayar ho raha hai..."
                    )
                    else -> BridgePairingResult(
                        ok = false,
                        messageEn = "Bridge is online but no QR session is active right now. Retry in 2 seconds.",
                        messageUrdu = "Bridge online hai magar abhi QR tayar nahi hai. 2 second baad dobara dabayein."
                    )
                }
            }
            return BridgePairingResult(ok = true, qrPayload = qr, expiresAtMs = expiresAtMs)
        }

        fun parseStatusResponse(statusCode: Int, rawBody: String): Result<BridgeStatusSnapshot> {
            val trimmed = rawBody.trim()
            val json = runCatching { JSONObject(trimmed) }.getOrNull()
            if (statusCode !in 200..299) {
                val errFallback = extractJsonStringField(trimmed, "error")
                val msg = runCatching { json?.optString("error", "").orEmpty() }
                    .getOrDefault("")
                    .ifBlank { errFallback }
                    .ifBlank { "HTTP $statusCode" }
                return Result.failure(IllegalStateException(msg))
            }
            if (!trimmed.startsWith("{")) {
                return Result.failure(IllegalStateException("Invalid status JSON"))
            }
            val state = runCatching { json?.optString("state", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "state").ifBlank { "disconnected" }
            val connectionState = runCatching { json?.optString("connectionState", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "connectionState").ifBlank {
                    when (state) {
                        "connected" -> "connected"
                        "waiting_for_link" -> "connecting"
                        else -> "closed"
                    }
                }
            val lastStatusCode = (runCatching {
                if (json != null && json.has("lastStatusCode")) json.optInt("lastStatusCode", 0) else null
            }.getOrNull() ?: extractJsonIntField(trimmed, "lastStatusCode") ?: 0).coerceAtLeast(0)
            val activeSessions = (runCatching {
                if (json != null && json.has("activeSessions")) json.optInt("activeSessions", 0) else null
            }.getOrNull() ?: extractJsonIntField(trimmed, "activeSessions") ?: 0).coerceAtLeast(0)
            val lastIncomingAtMs = (runCatching {
                if (json != null && json.has("lastIncomingAtMs")) json.optLong("lastIncomingAtMs", 0L) else null
            }.getOrNull() ?: extractJsonLongField(trimmed, "lastIncomingAtMs") ?: 0L).coerceAtLeast(0L)
            val lastReplyAtMs = (runCatching {
                if (json != null && json.has("lastReplyAtMs")) json.optLong("lastReplyAtMs", 0L) else null
            }.getOrNull() ?: extractJsonLongField(trimmed, "lastReplyAtMs") ?: 0L).coerceAtLeast(0L)
            val botActive: Boolean? = runCatching {
                if (json != null && json.has("botActive") && !json.isNull("botActive")) {
                    json.optBoolean("botActive")
                } else {
                    null
                }
            }.getOrNull() ?: extractJsonBooleanField(trimmed, "botActive")
            val phoneMasked = runCatching { json?.optString("phoneMasked", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "phoneMasked")
            val repliesToday = (runCatching {
                if (json != null && json.has("repliesToday")) json.optInt("repliesToday", 0) else null
            }.getOrNull() ?: extractJsonIntField(trimmed, "repliesToday") ?: 0).coerceAtLeast(0)
            val dailyCap = (runCatching {
                if (json != null && json.has("dailyCap")) json.optInt("dailyCap", 500) else null
            }.getOrNull() ?: extractJsonIntField(trimmed, "dailyCap") ?: 500).coerceAtLeast(1)
            val lastError = runCatching { json?.optString("lastError", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "lastError")
            val qrPayload = runCatching { json?.optString("qr", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: runCatching { json?.optString("qrPayload", "") }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "qr")
                    .ifBlank { extractJsonStringField(trimmed, "qrPayload") }
            val qrExpiresAtMs = (runCatching {
                if (json != null && json.has("qrExpiresAtMs")) json.optLong("qrExpiresAtMs", 0L) else null
            }.getOrNull() ?: extractJsonLongField(trimmed, "qrExpiresAtMs") ?: 0L).coerceAtLeast(0L)
            val installMatched = runCatching {
                if (json != null && json.has("installMatched")) json.optBoolean("installMatched", true) else null
            }.getOrNull() ?: extractJsonBooleanField(trimmed, "installMatched") ?: true
            val sessionId = runCatching { json?.optString("sessionId", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "sessionId")
            val whitelistedNumbers = runCatching {
                val arr = json?.optJSONArray("whitelistedNumbers")
                if (arr != null) {
                    buildList {
                        for (i in 0 until arr.length()) {
                            val item = arr.optString(i, "").trim()
                            if (item.isNotBlank()) add(item)
                        }
                    }
                } else {
                    emptyList()
                }
            }.getOrDefault(emptyList())
            val botInstructions = runCatching { json?.optString("botInstructions", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "botInstructions")
            val repliesPerMinCap = (runCatching {
                if (json != null && json.has("repliesPerMinCap")) json.optInt("repliesPerMinCap", 25) else null
            }.getOrNull() ?: extractJsonIntField(trimmed, "repliesPerMinCap") ?: 25).coerceAtLeast(1)
            val customerHourlyCap = (runCatching {
                if (json != null && json.has("customerHourlyCap")) json.optInt("customerHourlyCap", 50) else null
            }.getOrNull() ?: extractJsonIntField(trimmed, "customerHourlyCap") ?: 50).coerceAtLeast(1)
            val delayMinMs = (runCatching {
                if (json != null && json.has("delayMinMs")) json.optInt("delayMinMs", 3000) else null
            }.getOrNull() ?: extractJsonIntField(trimmed, "delayMinMs") ?: 3000).coerceAtLeast(0)
            val delayMaxMs = (runCatching {
                if (json != null && json.has("delayMaxMs")) json.optInt("delayMaxMs", 8000) else null
            }.getOrNull() ?: extractJsonIntField(trimmed, "delayMaxMs") ?: 8000).coerceAtLeast(delayMinMs)
            return Result.success(
                BridgeStatusSnapshot(
                    state = state,
                    connectionState = connectionState,
                    lastStatusCode = lastStatusCode,
                    activeSessions = activeSessions,
                    lastIncomingAtMs = lastIncomingAtMs,
                    lastReplyAtMs = lastReplyAtMs,
                    botActive = botActive,
                    phoneMasked = phoneMasked,
                    repliesToday = repliesToday,
                    dailyCap = dailyCap,
                    lastError = lastError,
                    qrPayload = qrPayload,
                    qrExpiresAtMs = qrExpiresAtMs,
                    installMatched = installMatched,
                    sessionId = sessionId,
                    whitelistedNumbers = whitelistedNumbers,
                    botInstructions = botInstructions,
                    repliesPerMinCap = repliesPerMinCap,
                    customerHourlyCap = customerHourlyCap,
                    delayMinMs = delayMinMs,
                    delayMaxMs = delayMaxMs
                )
            )
        }

        private fun extractJsonStringField(rawJson: String, key: String): String {
            val regex = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""")
            val match = regex.find(rawJson) ?: return ""
            return match.groupValues[1]
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\n", "\n")
        }

        private fun extractJsonIntField(rawJson: String, key: String): Int? {
            val regex = Regex(""""${Regex.escape(key)}"\s*:\s*(-?\d+)""")
            return regex.find(rawJson)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }

        private fun extractJsonLongField(rawJson: String, key: String): Long? {
            val regex = Regex(""""${Regex.escape(key)}"\s*:\s*(-?\d+)""")
            return regex.find(rawJson)?.groupValues?.getOrNull(1)?.toLongOrNull()
        }

        private fun extractJsonStringArrayField(rawJson: String, key: String): List<String> {
            val regex = Regex(""""${Regex.escape(key)}"\s*:\s*\[([^\]]*)]""")
            val inner = regex.find(rawJson)?.groupValues?.getOrNull(1) ?: return emptyList()
            val itemRegex = Regex(""""((?:\\.|[^"\\])*)"""")
            return itemRegex.findAll(inner)
                .map {
                    it.groupValues[1]
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\")
                        .trim()
                }
                .filter { it.isNotBlank() }
                .toList()
        }

        internal fun parsePaymentConfigResponse(statusCode: Int, rawBody: String): Result<BridgePaymentConfigStatus> {
            val trimmed = rawBody.trim()
            val json = runCatching { JSONObject(trimmed) }.getOrNull()
            if (statusCode !in 200..299 || !trimmed.startsWith("{")) {
                val errFallback = extractJsonStringField(trimmed, "error")
                val err = runCatching { json?.optString("error", "").orEmpty() }
                    .getOrDefault("")
                    .ifBlank { errFallback }
                    .ifBlank { "HTTP $statusCode" }
                return Result.failure(IllegalStateException(err))
            }
            val providers = runCatching {
                val arr = json?.optJSONArray("aiProviders")
                if (arr != null) {
                    buildList<String> {
                        for (i in 0 until arr.length()) {
                            val item = arr.optString(i, "").trim()
                            if (item.isNotBlank()) add(item)
                        }
                    }
                } else {
                    null
                }
            }.getOrNull() ?: extractJsonStringArrayField(trimmed, "aiProviders")
            val activeMode = runCatching { json?.optString("activeMode", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "activeMode").ifBlank { "demo_sandbox" }
            val safepayEnv = runCatching { json?.optString("safepayEnv", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "safepayEnv").ifBlank { "sandbox" }
            val demoEnabled = runCatching {
                if (json != null && json.has("demoEnabled")) json.optBoolean("demoEnabled", true) else null
            }.getOrNull() ?: extractJsonBooleanField(trimmed, "demoEnabled") ?: true
            val hasSafepayPublicKey = runCatching {
                if (json != null && json.has("hasSafepayPublicKey")) json.optBoolean("hasSafepayPublicKey", false) else null
            }.getOrNull() ?: extractJsonBooleanField(trimmed, "hasSafepayPublicKey") ?: false
            val safepayPublicKeyMasked = runCatching { json?.optString("safepayPublicKeyMasked", "") }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: extractJsonStringField(trimmed, "safepayPublicKeyMasked")
            val hasSafepaySecret = runCatching {
                if (json != null && json.has("hasSafepaySecret")) json.optBoolean("hasSafepaySecret", false) else null
            }.getOrNull() ?: extractJsonBooleanField(trimmed, "hasSafepaySecret") ?: false
            val hasWebhookSecret = runCatching {
                if (json != null && json.has("hasWebhookSecret")) json.optBoolean("hasWebhookSecret", false) else null
            }.getOrNull() ?: extractJsonBooleanField(trimmed, "hasWebhookSecret") ?: false
            return Result.success(
                BridgePaymentConfigStatus(
                    activeMode = activeMode,
                    safepayEnv = safepayEnv,
                    demoEnabled = demoEnabled,
                    hasSafepayPublicKey = hasSafepayPublicKey,
                    safepayPublicKeyMasked = safepayPublicKeyMasked,
                    hasSafepaySecret = hasSafepaySecret,
                    hasWebhookSecret = hasWebhookSecret,
                    aiProviders = providers
                )
            )
        }

        private fun extractJsonBooleanField(rawJson: String, key: String): Boolean? {
            val regex = Regex(""""${Regex.escape(key)}"\s*:\s*(true|false)""")
            return regex.find(rawJson)?.groupValues?.getOrNull(1)?.toBooleanStrictOrNull()
        }

        fun classifyHttpHealthResponse(
            statusCode: Int,
            rawBody: String,
            statusMessage: String = ""
        ): BridgeHealthState {
            val json = runCatching { JSONObject(rawBody) }.getOrNull()
            return when {
                statusCode in 200..299 -> {
                    val explicitOk = runCatching {
                        if (json != null && json.has("ok")) json.optBoolean("ok", true) else true
                    }.getOrElse {
                        !Regex(""""ok"\s*:\s*false""").containsMatchIn(rawBody)
                    }
                    if (!explicitOk) {
                        val err = runCatching { json?.optString("error", "").orEmpty() }
                            .getOrDefault("")
                            .ifBlank { "Bridge reported unhealthy status." }
                        BridgeHealthState.Error(
                            kind = BridgeErrorKind.OTHER,
                            messageEn = "Bridge responded with an error. Ask the app owner to check it.",
                            messageUrdu = "Bridge se error aaya hai. App owner se check karwayein.",
                            technicalDetail = err
                        )
                    } else {
                        val service = runCatching { json?.optString("service", "").orEmpty() }.getOrDefault("")
                        BridgeHealthState.Online(detail = service)
                    }
                }
                statusCode == 401 || statusCode == 403 -> BridgeHealthState.Error(
                    kind = BridgeErrorKind.UNAUTHORIZED,
                    messageEn = "Bridge access denied ($statusCode). Ask the app owner to check the server auth key.",
                    messageUrdu = "Bridge ne access deny kiya ($statusCode). App owner se auth key check karwayein.",
                    technicalDetail = "HTTP $statusCode ${statusMessage.ifBlank { rawBody.take(120) }}"
                )
                statusCode in setOf(502, 503, 504) -> BridgeHealthState.Error(
                    kind = BridgeErrorKind.SERVER_ASLEEP,
                    messageEn = "Bridge server is asleep or starting up (HTTP $statusCode). Wait a moment and retry.",
                    messageUrdu = "Bridge server abhi band ya start ho raha hai (HTTP $statusCode). Thori der baad dobara check karein.",
                    technicalDetail = "HTTP $statusCode ${statusMessage.ifBlank { rawBody.take(120) }}"
                )
                else -> BridgeHealthState.Error(
                    kind = BridgeErrorKind.OTHER,
                    messageEn = "Bridge returned HTTP $statusCode. Check the bridge address above.",
                    messageUrdu = "Bridge se HTTP $statusCode aaya. Upar diya gaya bridge address check karein.",
                    technicalDetail = "HTTP $statusCode ${statusMessage.ifBlank { rawBody.take(120) }}"
                )
            }
        }

        fun classifyException(error: Throwable): BridgeHealthState.Error {
            return when (error) {
                is SocketTimeoutException -> BridgeHealthState.Error(
                    kind = BridgeErrorKind.SERVER_ASLEEP,
                    messageEn = "Bridge server timed out (it may be asleep). Try again in 30 seconds.",
                    messageUrdu = "Bridge server ne jawab nahi diya (shayad server band ya sleep par hai). 30 second baad check karein.",
                    technicalDetail = "${error::class.java.simpleName}: ${error.message ?: "Timeout"}"
                )
                is UnknownHostException, is NoRouteToHostException -> BridgeHealthState.Error(
                    kind = BridgeErrorKind.NO_INTERNET,
                    messageEn = "No internet connection or bridge host not found. Check your Wi-Fi or mobile data.",
                    messageUrdu = "Internet connection nahi hai ya bridge address mil nahi raha. Wi-Fi ya data check karein.",
                    technicalDetail = "${error::class.java.simpleName}: ${error.message ?: "Host unresolved"}"
                )
                is ConnectException, is IOException -> BridgeHealthState.Error(
                    kind = BridgeErrorKind.SERVER_ASLEEP,
                    messageEn = "Could not connect to bridge server. Check your internet or wake up the bridge server.",
                    messageUrdu = "Bridge server se rabta nahi ho saka. Internet check karein ya server chalu karein.",
                    technicalDetail = "${error::class.java.simpleName}: ${error.message ?: "Connection failed"}"
                )
                else -> BridgeHealthState.Error(
                    kind = BridgeErrorKind.OTHER,
                    messageEn = "Could not check bridge health. Check your internet and bridge address.",
                    messageUrdu = "Bridge check nahi ho saka. Internet aur bridge address check karein.",
                    technicalDetail = "${error::class.java.simpleName}: ${error.message ?: "Unexpected error"}"
                )
            }
        }
    }
}
