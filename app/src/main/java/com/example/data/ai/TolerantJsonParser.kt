package com.example.data.ai

import org.json.JSONObject

/**
 * Tolerant JSON parser for OpenRouter free models that may wrap JSON in markdown fences,
 * prepend prose, use smart quotes, include trailing commas, or emit unescaped newlines.
 */
object TolerantJsonParser {

    fun parseFirstJsonObject(raw: String): JSONObject? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null

        val withoutFences = stripCodeFences(trimmed)

        // Attempt 1: direct parse
        runCatching { return JSONObject(withoutFences) }

        // Attempt 2: extract first balanced { ... } block
        val extracted = extractFirstBalancedObject(withoutFences) ?: return null
        runCatching { return JSONObject(extracted) }

        // Attempt 3: repair common LLM JSON errors and re-parse
        val repaired = repairCommonJsonIssues(extracted)
        return runCatching { JSONObject(repaired) }.getOrNull()
    }

    /**
     * Cleans raw free-model text when falling back to plain text if JSON parsing fails.
     */
    fun stripToPlainText(raw: String): String {
        val cleaned = stripCodeFences(raw).trim()
        return cleaned
            .replace(Regex("""^\s*\{.*"replyText"\s*:\s*"([^"]+)".*\}\s*$""", RegexOption.DOT_MATCHES_ALL), "$1")
            .trim()
    }

    internal fun stripCodeFences(input: String): String {
        val fenceRegex = Regex("""```(?:json|JSON)?\s*([\s\S]*?)```""")
        val match = fenceRegex.find(input)
        return if (match != null) {
            match.groupValues[1].trim()
        } else {
            input.replace("```json", "", ignoreCase = true)
                .replace("```", "")
                .trim()
        }
    }

    internal fun extractFirstBalancedObject(input: String): String? {
        val start = input.indexOf('{')
        if (start < 0) return null

        var depth = 0
        var inString = false
        var escaped = false

        for (i in start until input.length) {
            val ch = input[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return input.substring(start, i + 1)
                        }
                    }
                }
            }
        }

        // If truncated slightly without closing brace, append missing braces for repair attempt
        return if (depth in 1..4) {
            input.substring(start) + "}".repeat(depth)
        } else {
            null
        }
    }

    internal fun repairCommonJsonIssues(input: String): String {
        // Normalize curly quotes to straight quotes
        val normalizedQuotes = input
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')

        // Escape raw newlines/tabs inside JSON string literals
        val escapedBuilder = StringBuilder(normalizedQuotes.length + 16)
        var inString = false
        var escaped = false
        for (ch in normalizedQuotes) {
            if (inString) {
                if (escaped) {
                    escapedBuilder.append(ch)
                    escaped = false
                } else if (ch == '\\') {
                    escapedBuilder.append(ch)
                    escaped = true
                } else if (ch == '"') {
                    escapedBuilder.append(ch)
                    inString = false
                } else if (ch == '\n') {
                    escapedBuilder.append("\\n")
                } else if (ch == '\r') {
                    // skip raw CR inside strings
                } else if (ch == '\t') {
                    escapedBuilder.append("\\t")
                } else {
                    escapedBuilder.append(ch)
                }
            } else {
                if (ch == '"') inString = true
                escapedBuilder.append(ch)
            }
        }

        // Remove trailing commas before } or ]
        return escapedBuilder.toString()
            .replace(Regex(""",\s*([}\]])"""), "$1")
    }
}
