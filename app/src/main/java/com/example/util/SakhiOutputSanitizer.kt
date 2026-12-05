package com.example.util

/**
 * Pure-Kotlin output sanitizer enforced on every AI reply and bot template:
 * 1) Replaces em-dashes and en-dashes with commas or hyphens so sentences stay natural.
 * 2) Strips every emoji, pictograph, symbol-emoji, flag, variation selector, keycap, or ZWJ
 *    sequence not present in the seller's allowlist.
 *
 * Zero Android framework dependencies so JVM unit tests and Android runtime behave identically.
 */
object SakhiOutputSanitizer {

    private const val ZWJ = 0x200D
    private const val VS15 = 0xFE0E
    private const val VS16 = 0xFE0F
    private const val COMBINING_KEYCAP = 0x20E3

    fun replaceDashes(text: String): String {
        return text
            .replace(Regex("""\s*[\u2014\u2015]\s*"""), ", ")
            .replace(Regex("""\s+\u2013\s+"""), ", ")
            .replace("\u2013", "-")
    }

    fun sanitize(text: String, allowedEmojis: String = ""): String {
        if (text.isEmpty()) return ""
        val withCleanDashes = replaceDashes(text)
        val allowed = parseAllowedEmojiSet(allowedEmojis)

        val kept = StringBuilder(withCleanDashes.length)
        for (cluster in segmentClusters(withCleanDashes)) {
            if (!isEmojiCluster(cluster)) {
                kept.append(cluster)
            } else if (
                allowed.exact.contains(cluster) ||
                allowed.normalized.contains(normalizeForMatch(cluster))
            ) {
                kept.append(cluster)
            }
        }

        return kept.toString()
            .split('\n')
            .joinToString("\n") { rawLine ->
                rawLine.trimEnd('\r')
                    .replace(Regex("""[ \t]{2,}"""), " ")
                    .replace(Regex("""\s+([,.;!?])"""), "$1")
                    .replace(Regex("""^,\s+"""), "")
                    .trim()
            }
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }

    fun capAllowedEmojis(raw: String, maxChars: Int = 40): String {
        if (raw.isBlank()) return ""
        val out = StringBuilder()
        for (cluster in segmentClusters(raw)) {
            if (isEmojiCluster(cluster)) {
                if (out.length + cluster.length > maxChars) break
                out.append(cluster)
            }
        }
        return out.toString()
    }

    internal fun segmentClusters(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val clusters = ArrayList<String>()
        val len = text.length
        var i = 0

        while (i < len) {
            val start = i
            val firstCp = text.codePointAt(i)
            i += Character.charCount(firstCp)

            // Pair regional indicators (e.g. Pakistan flag U+1F1F5 U+1F1F0) into one cluster.
            if (isRegionalIndicator(firstCp) && i < len) {
                val nextCp = text.codePointAt(i)
                if (isRegionalIndicator(nextCp)) {
                    i += Character.charCount(nextCp)
                }
                clusters.add(text.substring(start, i))
                continue
            }

            // Consume trailing modifiers, variation selectors, keycaps, tag chars, and ZWJ chains.
            while (i < len) {
                val nextCp = text.codePointAt(i)
                if (nextCp == ZWJ) {
                    i += Character.charCount(nextCp)
                    if (i < len) {
                        val joinedCp = text.codePointAt(i)
                        i += Character.charCount(joinedCp)
                    }
                    continue
                }
                if (isClusterContinuation(nextCp)) {
                    i += Character.charCount(nextCp)
                    continue
                }
                break
            }

            clusters.add(text.substring(start, i))
        }
        return clusters
    }

    internal fun isEmojiCluster(cluster: String): Boolean {
        if (cluster.isEmpty()) return false
        var i = 0
        var hasBasePictograph = false
        while (i < cluster.length) {
            val cp = cluster.codePointAt(i)
            val count = Character.charCount(cp)
            when {
                cp == ZWJ -> return true
                cp == VS16 -> return true
                cp == VS15 && cluster.length == count -> return true
                cp == COMBINING_KEYCAP -> return true
                isRegionalIndicator(cp) -> return true
                isEmojiModifier(cp) -> return true
                isPictographicOrSymbolEmoji(cp) -> hasBasePictograph = true
            }
            i += count
        }
        return hasBasePictograph
    }

    private data class AllowedEmojiSet(
        val exact: Set<String>,
        val normalized: Set<String>
    )

    private fun parseAllowedEmojiSet(allowedEmojis: String): AllowedEmojiSet {
        if (allowedEmojis.isBlank()) return AllowedEmojiSet(emptySet(), emptySet())
        val exact = HashSet<String>()
        val normalized = HashSet<String>()
        for (cluster in segmentClusters(allowedEmojis)) {
            if (cluster.isNotBlank() && isEmojiCluster(cluster)) {
                exact.add(cluster)
                normalized.add(normalizeForMatch(cluster))
            }
        }
        return AllowedEmojiSet(exact, normalized)
    }

    private fun normalizeForMatch(cluster: String): String =
        cluster.replace("\uFE0F", "").replace("\uFE0E", "")

    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

    private fun isEmojiModifier(cp: Int): Boolean = cp in 0x1F3FB..0x1F3FF

    private fun isTagChar(cp: Int): Boolean = cp in 0xE0020..0xE007F

    private fun isClusterContinuation(cp: Int): Boolean {
        if (cp == VS15 || cp == VS16 || cp == COMBINING_KEYCAP || isEmojiModifier(cp) || isTagChar(cp)) {
            return true
        }
        val type = Character.getType(cp)
        return type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt()
    }

    private fun isPictographicOrSymbolEmoji(cp: Int): Boolean {
        return when (cp) {
            in 0x1F000..0x1FAFF -> true
            in 0x2600..0x27BF -> true
            in 0x231A..0x231B -> true
            0x2328, 0x23CF -> true
            in 0x23E9..0x23FA -> true
            0x24C2 -> true
            in 0x25AA..0x25AB -> true
            0x25B6, 0x25C0 -> true
            in 0x25FB..0x25FE -> true
            in 0x2B05..0x2B07 -> true
            in 0x2B1B..0x2B1C -> true
            0x2B50, 0x2B55 -> true
            0x3030, 0x303D, 0x3297, 0x3299 -> true
            0x00A9, 0x00AE, 0x203C, 0x2049, 0x2122, 0x2139 -> false
            else -> false
        }
    }
}
