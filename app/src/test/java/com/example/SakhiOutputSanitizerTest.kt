package com.example

import com.example.util.SakhiOutputSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SakhiOutputSanitizerTest {

    @Test
    fun replacesEmDashesAndEnDashesNaturally() {
        assertEquals(
            "PKR 1,500, paid",
            SakhiOutputSanitizer.sanitize("PKR 1,500 \u2013 paid", "")
        )
        assertEquals(
            "Hello, welcome to Ayesha Boutique!",
            SakhiOutputSanitizer.sanitize("Hello \u2014 welcome to Ayesha Boutique!", "")
        )
        assertEquals(
            "Rs. 1,500-2,000",
            SakhiOutputSanitizer.sanitize("Rs. 1,500\u20132,000", "")
        )
    }

    @Test
    fun stripsAllTrickyEmojisWhenAllowlistEmpty() {
        val dirty =
            "Salam \uD83C\uDF38! Confirm \uD83D\uDC4D\uD83C\uDFFD order \uD83C\uDDF5\uD83C\uDDF0 " +
                "family \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67 1\uFE0F\u20E3 item \u2764\uFE0F \u2728"
        val cleaned = SakhiOutputSanitizer.sanitize(dirty, "")
        assertEquals("Salam! Confirm order family item", cleaned)
        assertFalse(cleaned.contains("\u200D"))
        assertFalse(cleaned.contains("\uFE0F"))
        assertFalse(cleaned.contains("\u20E3"))
    }

    @Test
    fun preservesOnlySellerAllowedEmojisAndNormalizesPunctuationSpacing() {
        val dirty = "Assalam-o-Alaikum \uD83D\uDE42\uD83C\uDF38! Order confirmed \uD83D\uDE80\uD83C\uDF89 \uD83D\uDC4D\uD83C\uDFFD"
        val cleaned = SakhiOutputSanitizer.sanitize(dirty, "\uD83D\uDE42\uD83C\uDF38")
        assertEquals("Assalam-o-Alaikum \uD83D\uDE42\uD83C\uDF38! Order confirmed", cleaned)
    }

    @Test
    fun enforcesExactSkinToneAndZwjMatchAgainstAllowlist() {
        val input = "Hi \uD83D\uDC4D \uD83D\uDC4D\uD83C\uDFFD \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67 \uD83D\uDC69"
        assertEquals("Hi \uD83D\uDC4D", SakhiOutputSanitizer.sanitize(input, "\uD83D\uDC4D"))
        assertEquals(
            "Hi \uD83D\uDC4D\uD83C\uDFFD \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67",
            SakhiOutputSanitizer.sanitize(input, "\uD83D\uDC4D\uD83C\uDFFD\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67")
        )
    }

    @Test
    fun capAllowedEmojisNeverSplitsSurrogatePairOrZwjSequence() {
        val raw = "\uD83D\uDE42\uD83C\uDF38\uD83D\uDC4D\uD83C\uDFFD\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val capped = SakhiOutputSanitizer.capAllowedEmojis(raw, maxChars = 6)
        // 🙂 (2) + 🌸 (2) = 4; 👍🏽 (4) would exceed 6 so it stops cleanly at 🌸
        assertEquals("\uD83D\uDE42\uD83C\uDF38", capped)
    }
}
