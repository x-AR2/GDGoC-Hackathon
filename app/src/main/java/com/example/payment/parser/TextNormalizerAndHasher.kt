package com.example.payment.parser

import java.security.MessageDigest
import java.util.Locale

object TextNormalizerAndHasher {

    private val MULTI_SPACE_REGEX = Regex("[ \\t\\r\\n]+")
    private val NON_DIGIT_REGEX = Regex("[^0-9]")

    fun normalizeForHash(rawText: String): String {
        val sb = StringBuilder(rawText.length)
        for (ch in rawText) {
            if (!Character.isISOControl(ch) || ch == '\n' || ch == '\t' || ch == ' ') {
                sb.append(ch.lowercaseChar())
            }
        }
        return MULTI_SPACE_REGEX.replace(sb.toString().trim(), " ")
    }

    fun sha256Hex(normalizedText: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalizedText.toByteArray(Charsets.UTF_8))
        val out = StringBuilder(64)
        for (b in digest) {
            out.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        }
        return out.toString()
    }

    fun hashRawText(rawText: String): String = sha256Hex(normalizeForHash(rawText))

    /**
     * Normalizes Pakistani mobile numbers across 03XXXXXXXXX, +923XXXXXXXXX, 923XXXXXXXXX, 3XXXXXXXXX
     * into canonical 923XXXXXXXXX form (12 digits), or returns "" if not a valid PK mobile number.
     */
    fun normalizePakistaniPhone(raw: String): String {
        val digits = NON_DIGIT_REGEX.replace(raw.trim(), "")
        return when {
            digits.startsWith("03") && digits.length == 11 -> "92${digits.drop(1)}"
            digits.startsWith("923") && digits.length == 12 -> digits
            digits.startsWith("00923") && digits.length == 14 -> digits.drop(2)
            digits.startsWith("3") && digits.length == 10 -> "92$digits"
            else -> ""
        }
    }

    /**
     * Returns true when a sender ID or phone resembles a personal Pakistani mobile number
     * (03XX, +923XX, 923XX, or 10-digit 3XXXXXXXXX) rather than an official shortcode or bank ID.
     */
    fun isPersonalPakistaniMobile(sender: String): Boolean {
        val trimmed = sender.trim()
        if (trimmed.isEmpty()) return false
        val hasLetters = trimmed.any { it.isLetter() }
        if (hasLetters) return false
        val digits = NON_DIGIT_REGEX.replace(trimmed, "")
        return (digits.startsWith("03") && digits.length in 10..11) ||
            (digits.startsWith("923") && digits.length in 11..12) ||
            (digits.startsWith("00923") && digits.length in 13..14) ||
            (digits.startsWith("3") && digits.length == 10)
    }

    /**
     * Masks a phone number for privacy before storing in Firestore or showing in logs/collectors.
     * Example: 03001234567 -> 0300***4567, +923001234567 -> 0300***4567.
     */
    fun maskPhone(rawPhone: String): String {
        val canonical = normalizePakistaniPhone(rawPhone)
        if (canonical.length == 12) {
            val local = "0${canonical.drop(2)}" // 03XXXXXXXXX
            return "${local.take(4)}***${local.takeLast(4)}"
        }
        val digits = NON_DIGIT_REGEX.replace(rawPhone, "")
        return when {
            digits.length >= 7 -> "${digits.take(3)}***${digits.takeLast(4)}"
            digits.length >= 4 -> "***${digits.takeLast(2)}"
            else -> ""
        }
    }

    fun normalizeTid(tid: String): String {
        if (tid.isBlank()) return ""
        val sb = StringBuilder(tid.length)
        for (ch in tid) {
            if (ch.isLetterOrDigit()) sb.append(ch.uppercaseChar())
        }
        return sb.toString()
    }
}
