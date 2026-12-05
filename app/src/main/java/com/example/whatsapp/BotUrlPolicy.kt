package com.example.whatsapp

import com.example.BuildConfig
import java.net.URI

data class UrlValidationResult(
    val isValid: Boolean,
    val normalizedUrl: String,
    val errorEn: String? = null,
    val errorUrdu: String? = null
)

object BotUrlPolicy {

    const val DEFAULT_AI_PROXY_URL = "https://sakhisafe-worker.sellershield.workers.dev"
    const val DEFAULT_BRIDGE_URL_PLACEHOLDER = "https://bridge-not-set.invalid"

    fun normalizeUrl(raw: String?): String =
        raw.orEmpty().trim().trimEnd('/').take(240)

    fun isKnownStaleUrl(raw: String?): Boolean {
        val cleaned = normalizeUrl(raw)
        if (cleaned.isBlank()) return false
        val lower = cleaned.lowercase()
        val uriHost = runCatching { URI(cleaned).host?.lowercase() }.getOrNull().orEmpty()
        val hostCandidate = uriHost.ifBlank {
            lower.substringAfter("://", lower)
                .substringBefore("/")
                .substringBefore("?")
                .substringBefore("#")
                .substringBefore(":")
        }
        return lower.contains("10.0.2.2") ||
            lower.contains("localhost") ||
            lower.contains("127.0.0.1") ||
            hostCandidate.endsWith(".invalid") ||
            lower.substringBefore("?").substringBefore("#").trimEnd('/').endsWith(".invalid")
    }

    fun isValidHttpsUrl(raw: String?): Boolean {
        val cleaned = normalizeUrl(raw)
        if (cleaned.isBlank()) return false
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }

    fun defaultAiProxyUrl(buildConfigUrl: String = BuildConfig.AI_PROXY_URL): String {
        val bc = normalizeUrl(buildConfigUrl)
        return if (bc.isNotBlank() && isValidHttpsUrl(bc) && !isKnownStaleUrl(bc)) {
            bc
        } else {
            DEFAULT_AI_PROXY_URL
        }
    }

    /**
     * Uses [savedUrl] ONLY if it is a valid https URL and not a known stale value
     * (10.0.2.2, localhost, 127.0.0.1, or ending in .invalid); otherwise falls back to
     * [buildConfigUrl] if valid, and finally [DEFAULT_AI_PROXY_URL].
     */
    fun resolveEffectiveAiProxyUrl(
        savedUrl: String?,
        buildConfigUrl: String = BuildConfig.AI_PROXY_URL
    ): String {
        val saved = normalizeUrl(savedUrl)
        if (saved.isNotBlank() && isValidHttpsUrl(saved) && !isKnownStaleUrl(saved)) {
            return saved
        }
        return defaultAiProxyUrl(buildConfigUrl)
    }

    fun shouldMigrateStoredAiProxyUrl(rawStored: String?): Boolean {
        val stored = normalizeUrl(rawStored)
        if (stored.isBlank()) return false
        return isKnownStaleUrl(stored) || !isValidHttpsUrl(stored)
    }

    fun validateAiWorkerUrlInput(
        raw: String?,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): UrlValidationResult {
        val cleaned = normalizeUrl(raw)
        if (cleaned.isBlank()) {
            return UrlValidationResult(
                isValid = false,
                normalizedUrl = "",
                errorEn = "Enter an AI server address starting with https:// or tap Reset to default.",
                errorUrdu = "https:// se shuru hone wala AI server address likhein ya Reset to default dabayein."
            )
        }
        if (isKnownStaleUrl(cleaned)) {
            return UrlValidationResult(
                isValid = false,
                normalizedUrl = cleaned,
                errorEn = "This local or placeholder address will not work here. Tap Reset to default.",
                errorUrdu = "Yeh local ya placeholder address yahan nahi chalega. Reset to default dabayein."
            )
        }
        val uri = runCatching { URI(cleaned) }.getOrNull()
        val scheme = uri?.scheme?.lowercase().orEmpty()
        val host = uri?.host.orEmpty()
        if (host.isBlank()) {
            return UrlValidationResult(
                isValid = false,
                normalizedUrl = cleaned,
                errorEn = "Please enter a valid web address starting with https://.",
                errorUrdu = "https:// se shuru hone wala sahi web address likhein."
            )
        }
        if (scheme == "http" && !isDebugBuild) {
            return UrlValidationResult(
                isValid = false,
                normalizedUrl = cleaned,
                errorEn = "Please use a secure https:// address instead of http://.",
                errorUrdu = "http:// ki jagah mehfooz https:// address istemal karein."
            )
        }
        if (scheme != "https" && !(isDebugBuild && scheme == "http")) {
            return UrlValidationResult(
                isValid = false,
                normalizedUrl = cleaned,
                errorEn = "Web address must start with https://.",
                errorUrdu = "Web address https:// se shuru hona chahiye."
            )
        }
        return UrlValidationResult(isValid = true, normalizedUrl = cleaned)
    }

    fun isBridgeConfigured(
        raw: String?,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): Boolean {
        val cleaned = normalizeUrl(raw)
        if (cleaned.isBlank()) return false
        if (isKnownStaleUrl(cleaned)) return false
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank() || host.endsWith(".invalid")) return false
        return uri.scheme.equals("https", ignoreCase = true) ||
            (isDebugBuild && uri.scheme.equals("http", ignoreCase = true))
    }

    fun resolveEffectiveBridgeUrl(
        savedUrl: String?,
        buildConfigUrl: String = BuildConfig.WHATSAPP_BRIDGE_URL,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): String {
        val saved = normalizeUrl(savedUrl)
        if (isBridgeConfigured(saved, isDebugBuild)) {
            return saved
        }
        val bc = normalizeUrl(buildConfigUrl)
        if (isBridgeConfigured(bc, isDebugBuild)) {
            return bc
        }
        return ""
    }

    fun validateBridgeUrlInput(
        raw: String?,
        isDebugBuild: Boolean = BuildConfig.DEBUG
    ): UrlValidationResult {
        val cleaned = normalizeUrl(raw)
        if (cleaned.isBlank() || cleaned.lowercase().endsWith(".invalid")) {
            return UrlValidationResult(isValid = true, normalizedUrl = "")
        }
        if (isKnownStaleUrl(cleaned)) {
            return UrlValidationResult(
                isValid = false,
                normalizedUrl = cleaned,
                errorEn = "This local address does not work on phones. Enter your public https:// bridge address.",
                errorUrdu = "Yeh local address phone par nahi chalta. Apna public https:// bridge address likhein."
            )
        }
        val uri = runCatching { URI(cleaned) }.getOrNull()
        val scheme = uri?.scheme?.lowercase().orEmpty()
        val host = uri?.host.orEmpty()
        if (host.isBlank()) {
            return UrlValidationResult(
                isValid = false,
                normalizedUrl = cleaned,
                errorEn = "Please enter a valid bridge address starting with https://.",
                errorUrdu = "https:// se shuru hone wala sahi bridge address likhein."
            )
        }
        if (scheme == "http" && !isDebugBuild) {
            return UrlValidationResult(
                isValid = false,
                normalizedUrl = cleaned,
                errorEn = "Bridge address must use https:// (http:// is only allowed in debug builds).",
                errorUrdu = "Bridge address https:// hona chahiye (http:// sirf debug build mein chalta hai)."
            )
        }
        if (scheme != "https" && !(isDebugBuild && scheme == "http")) {
            return UrlValidationResult(
                isValid = false,
                normalizedUrl = cleaned,
                errorEn = "Bridge address must start with https://.",
                errorUrdu = "Bridge address https:// se shuru hona chahiye."
            )
        }
        return UrlValidationResult(isValid = true, normalizedUrl = cleaned)
    }
}
