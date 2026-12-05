package com.example.data

import android.util.Log
import com.example.BuildConfig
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
import java.util.concurrent.TimeUnit

const val SAKHI_BOT_LOG_TAG = "SakhiBot"

internal object SakhiBotLog {
    fun i(message: String) {
        try {
            Log.i(SAKHI_BOT_LOG_TAG, message)
        } catch (_: Throwable) {
        }
    }

    fun w(message: String) {
        try {
            Log.w(SAKHI_BOT_LOG_TAG, message)
        } catch (_: Throwable) {
        }
    }

    fun e(message: String, throwable: Throwable? = null) {
        try {
            if (throwable != null) {
                Log.e(SAKHI_BOT_LOG_TAG, message, throwable)
            } else {
                Log.e(SAKHI_BOT_LOG_TAG, message)
            }
        } catch (_: Throwable) {
        }
    }
}

data class AiChatTurn(
    val role: String,
    val content: String
)

data class AiChatRequest(
    val systemPrompt: String,
    val messages: List<AiChatTurn>,
    val allowedEmojis: String = ""
)

data class AiReceiptRequest(
    val prompt: String,
    val imageBase64: String,
    val mimeType: String = "image/jpeg"
)

data class AiSmsRequest(
    val prompt: String
)

data class AiModelAttempt(
    val model: String,
    val status: Int,
    val error: String?,
    val latencyMs: Long
)

/**
 * Pure-Kotlin JSON object wrapper so tolerant JSON parsing works identically on Android
 * and pure JVM unit tests without Android org.json stubs.
 */
class SakhiJsonObject(private val map: Map<String, Any?>) {

    fun optString(key: String, fallback: String = ""): String {
        val value = map[key] ?: return fallback
        return when (value) {
            is String -> value
            is Number, is Boolean -> value.toString()
            else -> fallback
        }
    }

    fun optBoolean(key: String, fallback: Boolean = false): Boolean {
        val value = map[key] ?: return fallback
        return when (value) {
            is Boolean -> value
            is String -> when {
                value.equals("true", ignoreCase = true) -> true
                value.equals("false", ignoreCase = true) -> false
                else -> fallback
            }
            is Number -> value.toInt() != 0
            else -> fallback
        }
    }

    fun optLong(key: String, fallback: Long = 0L): Long {
        val value = map[key] ?: return fallback
        return when (value) {
            is Number -> value.toLong()
            is String -> value.replace(",", "").trim().toDoubleOrNull()?.toLong() ?: fallback
            else -> fallback
        }
    }

    fun optInt(key: String, fallback: Int = 0): Int = optLong(key, fallback.toLong()).toInt()

    fun optArray(key: String): List<Any?> =
        (map[key] as? List<*>) ?: emptyList()

    fun optStringList(key: String): List<String> =
        optArray(key).mapNotNull { item ->
            when (item) {
                is String -> item
                is Number, is Boolean -> item.toString()
                else -> null
            }
        }

    fun optObjectList(key: String): List<SakhiJsonObject> =
        optArray(key).mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            (item as? Map<String, Any?>)?.let { SakhiJsonObject(it) }
        }
}

data class AiProviderResponse(
    val ok: Boolean,
    val modelUsed: String? = null,
    val rawText: String = "",
    val parsedJson: SakhiJsonObject? = null,
    val textFallback: Boolean = false,
    val visionUnavailable: Boolean = false,
    val errorMessage: String? = null,
    val httpStatus: Int = 0,
    val attempts: List<AiModelAttempt> = emptyList()
)

data class AiConnectionTestResult(
    val passed: Boolean,
    val modelUsed: String? = null,
    val message: String,
    val attemptsSummary: String = ""
)

class VisionUnavailableException(message: String) : IllegalStateException(message)

interface AiProvider {
    suspend fun generateChat(request: AiChatRequest): AiProviderResponse
    suspend fun analyzeReceipt(request: AiReceiptRequest): AiProviderResponse
    suspend fun analyzeSms(request: AiSmsRequest): AiProviderResponse
    suspend fun testConnection(): AiConnectionTestResult
}

/**
 * Tolerant pure-Kotlin JSON parser for OpenRouter free models that may emit markdown code fences,
 * <think>...</think> reasoning tags, trailing commas, or leading/trailing prose.
 */
object TolerantJsonParser {

    fun stripReasoningAndFences(rawText: String): String {
        var cleaned = rawText.trim()
        cleaned = cleaned.replace(Regex("(?is)<think>[\\s\\S]*?</think>"), "").trim()
        val fenceRegex = Regex("(?is)```(?:json)?\\s*([\\s\\S]*?)```")
        val match = fenceRegex.find(cleaned)
        if (match != null && match.groupValues[1].isNotBlank()) {
            cleaned = match.groupValues[1].trim()
        }
        return cleaned
    }

    fun extractFirstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start == -1) return null
        var depth = 0
        var inString = false
        var escaped = false

        for (i in start until text.length) {
            val ch = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return text.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    fun repairCommonJsonErrors(jsonSlice: String): String {
        val normalized = jsonSlice
            .trimStart('\uFEFF')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')

        val sb = StringBuilder(normalized.length + 16)
        var inString = false
        var escaped = false
        for (ch in normalized) {
            if (inString) {
                when {
                    escaped -> {
                        sb.append(ch)
                        escaped = false
                    }
                    ch == '\\' -> {
                        sb.append(ch)
                        escaped = true
                    }
                    ch == '"' -> {
                        sb.append(ch)
                        inString = false
                    }
                    ch == '\n' -> sb.append("\\n")
                    ch == '\r' -> sb.append("\\r")
                    ch == '\t' -> sb.append("\\t")
                    else -> sb.append(ch)
                }
            } else {
                if (ch == '"') inString = true
                sb.append(ch)
            }
        }
        return sb.toString().replace(Regex(",\\s*([}\\]])"), "$1")
    }

    fun parseObject(rawText: String): SakhiJsonObject? {
        val cleaned = stripReasoningAndFences(rawText)
        if (cleaned.isBlank()) return null

        parseStrictObject(cleaned)?.let { return it }

        val candidate = extractFirstJsonObject(cleaned) ?: cleaned
        parseStrictObject(candidate)?.let { return it }

        val repaired = repairCommonJsonErrors(candidate)
        return parseStrictObject(repaired)
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseStrictObject(input: String): SakhiJsonObject? {
        val reader = JsonReader(input)
        val value = runCatching { reader.parseValue() }.getOrNull() ?: return null
        reader.skipWhitespace()
        if (!reader.isAtEnd()) return null
        val map = value as? Map<String, Any?> ?: return null
        return SakhiJsonObject(map)
    }

    private class JsonReader(private val src: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '${src[pos]}' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWhitespace()
                if (src[pos] != '"') throw IllegalArgumentException("Expected key string at $pos")
                val key = parseString()
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
                pos++
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
            throw IllegalArgumentException("Unterminated object")
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list.add(parseValue())
                skipWhitespace()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
            throw IllegalArgumentException("Unterminated array")
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Bad unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseBoolean(): Boolean {
            return if (src.startsWith("true", pos)) {
                pos += 4
                true
            } else if (src.startsWith("false", pos)) {
                pos += 5
                false
            } else {
                throw IllegalArgumentException("Invalid boolean at $pos")
            }
        }

        private fun parseNull(): Any? {
            if (src.startsWith("null", pos)) {
                pos += 4
                return null
            }
            throw IllegalArgumentException("Invalid null at $pos")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }
    }
}

class WorkerAiProvider(
    private val proxyUrlProvider: () -> String = { com.example.whatsapp.BotUrlPolicy.defaultAiProxyUrl() },
    private val fallbackProxyUrlProvider: () -> String = { "" },
    private val tokenProvider: suspend () -> String? = {
        runCatching { Firebase.auth.currentUser?.getIdToken(false)?.await()?.token }.getOrNull()
    },
    private val client: OkHttpClient = defaultHttpClient()
) : AiProvider {

    override suspend fun generateChat(request: AiChatRequest): AiProviderResponse {
        val payload = JSONObject().apply {
            put("task", "chat")
            put("systemPrompt", request.systemPrompt)
            put("allowedEmojis", request.allowedEmojis.take(40))
            put("messages", JSONArray().apply {
                request.messages.forEach { turn ->
                    put(JSONObject().apply {
                        put("role", turn.role)
                        put("content", turn.content)
                    })
                }
            })
        }
        return postToWorker(payload, allowVisionUnavailable = false)
    }

    override suspend fun analyzeReceipt(request: AiReceiptRequest): AiProviderResponse {
        val payload = JSONObject().apply {
            put("task", "verify_receipt")
            put("prompt", request.prompt)
            put("imageBase64", request.imageBase64)
            put("mimeType", request.mimeType)
        }
        return postToWorker(payload, allowVisionUnavailable = true)
    }

    override suspend fun analyzeSms(request: AiSmsRequest): AiProviderResponse {
        val payload = JSONObject().apply {
            put("task", "verify_sms")
            put("prompt", request.prompt)
        }
        return postToWorker(payload, allowVisionUnavailable = false)
    }

    override suspend fun testConnection(): AiConnectionTestResult {
        val payload = JSONObject().apply { put("task", "ping") }
        val response = postToWorker(payload, allowVisionUnavailable = false)
        val attemptsSummary = formatAttempts(response.attempts)
        return if (response.ok) {
            AiConnectionTestResult(
                passed = true,
                modelUsed = response.modelUsed,
                message = "Connected! Model ${response.modelUsed ?: "AI worker"} responded cleanly.",
                attemptsSummary = attemptsSummary
            )
        } else {
            AiConnectionTestResult(
                passed = false,
                modelUsed = null,
                message = response.errorMessage ?: "AI connection failed (HTTP ${response.httpStatus}).",
                attemptsSummary = attemptsSummary
            )
        }
    }

    private suspend fun postToWorker(
        payload: JSONObject,
        allowVisionUnavailable: Boolean
    ): AiProviderResponse = withContext(Dispatchers.IO) {
        val baseUrl = proxyUrlProvider().trim().trimEnd('/')
        val fallbackBaseUrl = fallbackProxyUrlProvider().trim().trimEnd('/')
        val canUseFallback = fallbackBaseUrl.isNotBlank() &&
            fallbackBaseUrl != baseUrl &&
            (
                fallbackBaseUrl.startsWith("https://") ||
                    fallbackBaseUrl.startsWith("http://10.0.2.2") ||
                    fallbackBaseUrl.startsWith("http://127.0.0.1") ||
                    fallbackBaseUrl.startsWith("http://localhost")
                )

        if (baseUrl.isBlank() && !canUseFallback) {
            val msg = "AI Proxy Worker URL is empty. Deploy /backend and set AI_PROXY_URL in Bot Setup or .env."
            SakhiBotLog.e(msg)
            return@withContext AiProviderResponse(
                ok = false,
                visionUnavailable = allowVisionUnavailable,
                errorMessage = msg
            )
        }

        val idToken = tokenProvider()?.trim().orEmpty()
        val primaryResult = if (baseUrl.isNotBlank()) {
            postSingleEndpoint(
                endpoint = "$baseUrl/ai",
                payload = payload,
                idToken = idToken,
                allowVisionUnavailable = allowVisionUnavailable
            )
        } else {
            null
        }

        if (primaryResult != null && primaryResult.ok) {
            return@withContext primaryResult
        }

        if (canUseFallback) {
            SakhiBotLog.w("Primary AI endpoint failed; retrying via WhatsApp Bridge /ai fallback.")
            val fallbackResult = postSingleEndpoint(
                endpoint = "$fallbackBaseUrl/ai",
                payload = payload,
                idToken = idToken,
                allowVisionUnavailable = allowVisionUnavailable
            )
            if (fallbackResult.ok || primaryResult == null) {
                return@withContext fallbackResult
            }
        }

        primaryResult ?: AiProviderResponse(
            ok = false,
            visionUnavailable = allowVisionUnavailable,
            errorMessage = "AI connection failed."
        )
    }

    private fun postSingleEndpoint(
        endpoint: String,
        payload: JSONObject,
        idToken: String,
        allowVisionUnavailable: Boolean
    ): AiProviderResponse {
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(body)
            .header("Accept", "application/json")
        if (idToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $idToken")
        }

        return try {
            client.newCall(reqBuilder.build()).execute().use { res ->
                val rawBody = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(rawBody) }.getOrNull()
                val attempts = parseAttempts(json?.optJSONArray("attempts"))
                val modelUsed = json?.optString("modelUsed", "")?.takeIf { it.isNotBlank() && it != "null" }
                val rawText = json?.optString("rawText", "").orEmpty()
                val parsedObj = json?.optJSONObject("parsedJson")?.toString()
                    ?.let { TolerantJsonParser.parseObject(it) }
                    ?: TolerantJsonParser.parseObject(rawText)
                val textFallback = json?.optBoolean("textFallback", false) == true
                val visionUnavailable = json?.optBoolean("visionUnavailable", false) == true ||
                    (allowVisionUnavailable && !res.isSuccessful && res.code in setOf(502, 503, 504))
                val serverError = json?.optString("error", "")?.takeIf { it.isNotBlank() && it != "null" }

                if (!res.isSuccessful || json?.optBoolean("ok", false) != true) {
                    val diagnostic = serverError
                        ?: "Worker HTTP ${res.code}: ${rawBody.take(200).ifBlank { res.message }}"
                    SakhiBotLog.e(
                        "Worker /ai failed [task=${payload.optString("task")} status=${res.code} endpoint=$endpoint]: $diagnostic | attempts=${formatAttempts(attempts)}"
                    )
                    return AiProviderResponse(
                        ok = false,
                        modelUsed = modelUsed,
                        rawText = rawText,
                        parsedJson = parsedObj,
                        visionUnavailable = visionUnavailable,
                        errorMessage = diagnostic,
                        httpStatus = res.code,
                        attempts = attempts
                    )
                }

                SakhiBotLog.i(
                    "Worker /ai ok [task=${payload.optString("task")} model=${modelUsed ?: "unknown"} attempts=${attempts.size}]"
                )
                AiProviderResponse(
                    ok = true,
                    modelUsed = modelUsed,
                    rawText = rawText,
                    parsedJson = parsedObj,
                    textFallback = textFallback,
                    visionUnavailable = false,
                    errorMessage = null,
                    httpStatus = res.code,
                    attempts = attempts
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            val detail = "${e::class.java.simpleName}: ${e.message ?: "Network error connecting to $endpoint"}"
            SakhiBotLog.e("Worker network failure [$endpoint]: $detail", e)
            AiProviderResponse(
                ok = false,
                visionUnavailable = allowVisionUnavailable,
                errorMessage = "Could not reach AI Worker ($endpoint): ${e.message ?: "Check internet or Worker URL."}"
            )
        } catch (e: Exception) {
            val detail = "${e::class.java.simpleName}: ${e.message ?: "Unexpected error"}"
            SakhiBotLog.e("Worker unexpected failure [$endpoint]: $detail", e)
            AiProviderResponse(
                ok = false,
                visionUnavailable = allowVisionUnavailable,
                errorMessage = detail
            )
        }
    }

    private fun parseAttempts(arr: JSONArray?): List<AiModelAttempt> {
        if (arr == null) return emptyList()
        return List(arr.length()) { idx ->
            val obj = arr.optJSONObject(idx) ?: return@List AiModelAttempt("unknown", 0, "Invalid entry", 0L)
            AiModelAttempt(
                model = obj.optString("model", "unknown"),
                status = obj.optInt("status", 0),
                error = obj.optString("error", "").takeIf { it.isNotBlank() && it != "null" },
                latencyMs = obj.optLong("latencyMs", 0L)
            )
        }
    }

    private fun formatAttempts(attempts: List<AiModelAttempt>): String {
        if (attempts.isEmpty()) return ""
        return attempts.joinToString(" | ") { a ->
            val errPart = a.error ?: "OK"
            "${a.model} [${a.status}] $errPart"
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(65, TimeUnit.SECONDS)
            .callTimeout(75, TimeUnit.SECONDS)
            .build()
    }
}
