package com.example.payment.matcher

import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin fuzzy matcher tuned for Pakistani Roman Urdu name spelling variants
 * (e.g. Mohammad/Muhammad/Mohd, Ayesha/Aisha, Fatima/Fatma, Zainab/Zaynab).
 */
object RomanUrduFuzzyMatcher {

    private val COMMON_TOKEN_ALIASES = mapOf(
        "muhammad" to "mohammad",
        "mohammed" to "mohammad",
        "mohd" to "mohammad",
        "md" to "mohammad",
        "m" to "mohammad",
        "ayesha" to "aisha",
        "aysha" to "aisha",
        "aiesha" to "aisha",
        "fatma" to "fatima",
        "fateema" to "fatima",
        "zaynab" to "zainab",
        "zenab" to "zainab",
        "omer" to "umar",
        "umair" to "umair",
        "osman" to "usman",
        "othman" to "usman",
        "heena" to "hina",
        "sanna" to "sana",
        "sarah" to "sara",
        "aly" to "ali",
        "alee" to "ali",
        "belal" to "bilal",
        "khadeeja" to "khadija",
        "khadeja" to "khadija",
        "rehman" to "rahman",
        "ahmad" to "ahmed",
        "syed" to "sayed",
        "sayyid" to "sayed",
        "sheikh" to "shaikh",
        "shekh" to "shaikh"
    )

    private val NON_LETTER_SPACE = Regex("[^a-z\\s]")
    private val MULTI_SPACE = Regex("\\s+")

    fun normalizeRomanUrduName(raw: String): String {
        val cleaned = MULTI_SPACE.replace(NON_LETTER_SPACE.replace(raw.lowercase(), " ").trim(), " ")
        if (cleaned.isBlank()) return ""
        return cleaned.split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { token ->
                val aliased = COMMON_TOKEN_ALIASES[token] ?: token
                phoneticSimplify(aliased)
            }
    }

    private fun phoneticSimplify(token: String): String {
        var s = token
            .replace("ph", "f")
            .replace("kh", "k")
            .replace("gh", "g")
            .replace("dh", "d")
            .replace("th", "t")
            .replace("bh", "b")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("aa", "a")
            .replace("q", "k")
            .replace("z", "s")
            .replace("w", "v")
        // Collapse consecutive duplicate characters
        val sb = StringBuilder(s.length)
        var prev = '\u0000'
        for (ch in s) {
            if (ch != prev) {
                sb.append(ch)
                prev = ch
            }
        }
        return sb.toString()
    }

    fun similarity(aRaw: String, bRaw: String): Float {
        val a = normalizeRomanUrduName(aRaw)
        val b = normalizeRomanUrduName(bRaw)
        if (a.isBlank() || b.isBlank()) return 0f
        if (a == b) return 1f

        val tokensA = a.split(' ').filter { it.isNotBlank() }
        val tokensB = b.split(' ').filter { it.isNotBlank() }

        // If first/distinctive tokens match closely (e.g. "Ali R." vs "Ali Raza")
        val tokenScores = tokensA.map { ta ->
            tokensB.maxOf { tb ->
                if (tb.startsWith(ta) || ta.startsWith(tb)) {
                    val shorter = min(ta.length, tb.length)
                    if (shorter >= 2) 0.9f else 0.75f
                } else {
                    levenshteinRatio(ta, tb)
                }
            }
        }
        val avgTokenSim = tokenScores.average().toFloat()
        val fullStringSim = levenshteinRatio(a.replace(" ", ""), b.replace(" ", ""))
        return max(avgTokenSim, fullStringSim)
    }

    internal fun levenshteinRatio(s1: String, s2: String): Float {
        if (s1 == s2) return 1f
        val maxLen = max(s1.length, s2.length)
        if (maxLen == 0) return 1f
        val dist = levenshteinDistance(s1, s2)
        return (1f - dist.toFloat() / maxLen.toFloat()).coerceIn(0f, 1f)
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }
}
