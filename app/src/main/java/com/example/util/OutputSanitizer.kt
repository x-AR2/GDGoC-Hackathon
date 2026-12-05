package com.example.util

/**
 * Canonical SakhiSafe output sanitizer enforced on EVERY AI-generated string and bot template.
 * 1) Replaces em-dashes and en-dashes (plus figure/horizontal dashes) with natural commas/hyphens.
 * 2) Strips every emoji, pictograph, symbol-emoji, flag, keycap, skin-tone modifier, ZWJ sequence,
 *    tag sequence, and variation selector that is NOT explicitly in the seller's allowedEmojis list.
 *
 * Pure Kotlin (no Android framework dependencies) so it runs directly in fast JVM unit tests.
 */
object OutputSanitizer {

    const val MAX_ALLOWED_EMOJIS_LENGTH = 40

    fun sanitize(rawText: String, allowedEmojis: String = ""): String {
        if (rawText.isEmpty()) return ""
        val allowedSet = parseAllowedEmojiSet(allowedEmojis)
        val dashCleaned = replaceDashes(rawText)
        val emojiFiltered = filterEmojis(dashCleaned, allowedSet)
        return normalizeSpacingPreservingNewlines(emojiFiltered)
    }

    fun extractAllowedEmojisOnly(rawInput: String): String {
        if (rawInput.isBlank()) return ""
        val out = StringBuilder()
        var i = 0
        while (i < rawInput.length) {
            val end = matchEmojiClusterEnd(rawInput, i)
            if (end > i) {
                val cluster = rawInput.substring(i, end)
                if (out.length + cluster.length <= MAX_ALLOWED_EMOJIS_LENGTH) {
                    out.append(cluster)
                }
                i = end
            } else {
                val cp = rawInput.codePointAt(i)
                i += Character.charCount(cp)
            }
        }
        return out.toString()
    }

    internal fun parseAllowedEmojiSet(allowedEmojis: String): Set<String> {
        if (allowedEmojis.isBlank()) return emptySet()
        val set = LinkedHashSet<String>()
        var i = 0
        while (i < allowedEmojis.length) {
            val end = matchEmojiClusterEnd(allowedEmojis, i)
            if (end > i) {
                val cluster = allowedEmojis.substring(i, end)
                set.add(cluster)
                set.add(normalizeEmojiKey(cluster))
                i = end
            } else {
                val cp = allowedEmojis.codePointAt(i)
                i += Character.charCount(cp)
            }
        }
        return set
    }

    internal fun replaceDashes(input: String): String {
        var text = input
        // Em-dash (\u2014) and horizontal bar (\u2015) -> comma (or space if already preceded by punctuation)
        text = text.replace(Regex("""([.!?,])\s*[\u2014\u2015]\s*"""), "$1 ")
        text = text.replace(Regex(""" *\u2014 *"""), ", ")
        text = text.replace(Regex(""" *\u2015 *"""), ", ")
        // En-dash (\u2013): spaced -> " - ", tight (e.g., 100\u2013200) -> "-"
        text = text.replace(Regex(""" *\u2013 *""")) { match ->
            if (match.value.startsWith(' ') || match.value.endsWith(' ')) " - " else "-"
        }
        // Figure dash (\u2012) -> "-"
        text = text.replace("\u2012", "-")
        // Collapse accidental double commas like ",," without inserting spaces into numbers like "1,500"
        text = text.replace(Regex(""",\s*,+"""), ",")
        text = text.replace(Regex(""" +,"""), ",")
        return text
    }

    private fun filterEmojis(text: String, allowedSet: Set<String>): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val clusterEnd = matchEmojiClusterEnd(text, i)
            if (clusterEnd > i) {
                val cluster = text.substring(i, clusterEnd)
                if (allowedSet.contains(cluster) || allowedSet.contains(normalizeEmojiKey(cluster))) {
                    out.append(cluster)
                }
                i = clusterEnd
                continue
            }

            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            if (!isStrayEmojiControl(cp)) {
                out.appendCodePoint(cp)
            }
            i += charCount
        }
        return out.toString()
    }

    /**
     * If `text` at index `start` begins an emoji sequence (flag, keycap, single emoji,
     * skin-tone emoji, tag sequence, or ZWJ sequence), returns the exclusive end index;
     * otherwise returns `start`.
     */
    private fun matchEmojiClusterEnd(text: String, start: Int): Int {
        if (start >= text.length) return start
        val cp = text.codePointAt(start)
        val firstLen = Character.charCount(cp)

        // 1. Regional Indicator Flag Pair (e.g., 🇵🇰, 🇺🇸)
        if (isRegionalIndicator(cp)) {
            val nextIdx = start + firstLen
            if (nextIdx < text.length) {
                val nextCp = text.codePointAt(nextIdx)
                if (isRegionalIndicator(nextCp)) {
                    return nextIdx + Character.charCount(nextCp)
                }
            }
            return nextIdx
        }

        // 2. Keycap emoji sequence: [0-9#*] + optional FE0F + 20E3
        if (isKeycapBase(cp)) {
            var idx = start + firstLen
            if (idx < text.length && text.codePointAt(idx) == 0xFE0F) {
                idx += 1
            }
            if (idx < text.length && text.codePointAt(idx) == 0x20E3) {
                return idx + 1
            }
            return start
        }

        // 3. Standard pictograph / symbol emoji (with modifiers, tags, and ZWJ chains)
        if (!isEmojiBase(cp)) return start

        var idx = consumeEmojiModifiersAndTags(text, start + firstLen)

        // Consume chained ZWJ emoji sequences (e.g., 👨‍👩‍👧‍👦, 👩🏽‍💻, 👩‍❤️‍💋‍👩)
        while (idx < text.length && text.codePointAt(idx) == 0x200D) {
            val afterZwj = idx + 1
            if (afterZwj >= text.length) {
                idx = afterZwj
                break
            }
            val joinedCp = text.codePointAt(afterZwj)
            val joinedLen = Character.charCount(joinedCp)
            if (isEmojiBase(joinedCp) || isRegionalIndicator(joinedCp)) {
                idx = consumeEmojiModifiersAndTags(text, afterZwj + joinedLen)
            } else {
                // Consume orphan ZWJ attached to emoji
                idx = afterZwj
                break
            }
        }
        return idx
    }

    private fun consumeEmojiModifiersAndTags(text: String, startIdx: Int): Int {
        var idx = startIdx
        while (idx < text.length) {
            val cp = text.codePointAt(idx)
            val len = Character.charCount(cp)
            if (cp == 0xFE0E || cp == 0xFE0F || isSkinToneModifier(cp) || isTagCharacter(cp) || cp == 0x20E3) {
                idx += len
            } else {
                break
            }
        }
        return idx
    }

    private fun normalizeEmojiKey(cluster: String): String =
        cluster.replace("\uFE0F", "")

    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

    private fun isSkinToneModifier(cp: Int): Boolean = cp in 0x1F3FB..0x1F3FF

    private fun isTagCharacter(cp: Int): Boolean = cp in 0xE0020..0xE007F

    private fun isKeycapBase(cp: Int): Boolean =
        cp in '0'.code..'9'.code || cp == '#'.code || cp == '*'.code

    private fun isStrayEmojiControl(cp: Int): Boolean =
        cp == 0xFE0E || cp == 0xFE0F || cp == 0x200D || cp == 0x20E3 ||
            isSkinToneModifier(cp) || isTagCharacter(cp)

    private fun isEmojiBase(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF || // Emoticons, Pictographs, Transport, Symbols, Supplemental, Extended-A
            cp in 0x2600..0x27BF || // Misc Symbols & Dingbats (☀, ❤, ✨, ✅, ✂, etc.)
            cp in 0x2300..0x23FF || // Misc Technical (⌚, ⏰, ⏩, etc.)
            cp in 0x2B00..0x2BFF || // Misc Symbols and Arrows (⭐, ⭕, ⬜, etc.)
            cp in 0x25A0..0x25FF || // Geometric Shapes (▪, ▶, etc.)
            cp == 0x00A9 || cp == 0x00AE ||
            cp == 0x203C || cp == 0x2049 ||
            cp == 0x2122 || cp == 0x2139 ||
            cp in 0x2194..0x21AA ||
            cp == 0x3030 || cp == 0x303D ||
            cp == 0x3297 || cp == 0x3299

    private fun normalizeSpacingPreservingNewlines(text: String): String {
        return text
            .split("\n")
            .joinToString("\n") { line ->
                line.replace(Regex("""[ \t]{2,}"""), " ")
                    .replace(Regex(""" +([,.;!?])"""), "$1")
                    .trimEnd()
            }
            .trim()
    }
}
