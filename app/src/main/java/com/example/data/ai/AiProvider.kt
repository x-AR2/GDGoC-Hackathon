package com.example.data.ai

enum class AiMode(val wireValue: String) {
    CHAT("chat"),
    VERIFY_SMS("verify_sms"),
    VERIFY_RECEIPT("verify_receipt"),
    HEALTH_TEST("health_test")
}

data class AiChatTurn(
    val role: String,
    val text: String
)

data class AiAttemptDiagnostic(
    val model: String,
    val status: Int,
    val error: String,
    val durationMs: Long
)

data class AiCompletionRequest(
    val mode: AiMode,
    val systemPrompt: String,
    val messages: List<AiChatTurn>,
    val imageBase64: String? = null,
    val imageMimeType: String = "image/jpeg",
    val allowedEmojis: String = ""
)

data class AiCompletionResponse(
    val text: String,
    val modelUsed: String,
    val attempts: List<AiAttemptDiagnostic> = emptyList(),
    val visionUnavailable: Boolean = false
)

data class AiConnectionTestResult(
    val passed: Boolean,
    val modelUsed: String = "",
    val detail: String = "",
    val attempts: List<AiAttemptDiagnostic> = emptyList()
)

class AiProviderException(
    message: String,
    val httpStatus: Int = 0,
    val attempts: List<AiAttemptDiagnostic> = emptyList(),
    val isVisionUnavailable: Boolean = false,
    cause: Throwable? = null
) : Exception(message, cause)

interface AiProvider {
    suspend fun complete(request: AiCompletionRequest): AiCompletionResponse
    suspend fun testConnection(): AiConnectionTestResult
}
