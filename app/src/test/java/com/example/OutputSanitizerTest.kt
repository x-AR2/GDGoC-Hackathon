package com.example

import com.example.util.OutputSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputSanitizerTest {

    @Test
    fun replacesEmAndEnDashesNaturallyWithoutBreakingCurrencyNumbers() {
        assertEquals(
            "PKR 1,500 - paid",
            OutputSanitizer.sanitize("PKR 1,500 \u2013 paid", "")
        )
        assertEquals(
            "Sizes 10-12 available, ready to ship",
            OutputSanitizer.sanitize("Sizes 10\u201312 available \u2014 ready to ship", "")
        )
        assertEquals(
            "Hello! Your parcel is packed.",
            OutputSanitizer.sanitize("Hello!\u2014 Your parcel is packed.", "")
        )
        assertEquals(
            "Order confirmed, Rs. 2,500 total",
            OutputSanitizer.sanitize("Order confirmed\u2015Rs. 2,500 total", "")
        )
    }

    @Test
    fun emptyAllowedListStripsAllEmojiVariantsIncludingSkinTonesFlagsZwjKeycapsAndSelectors() {
        val messy = buildString {
            append("Assalam-o-Alaikum \uD83D\uDE42\uD83C\uDF38 ")
            append("Skin tone \uD83D\uDC4D\uD83C\uDFFD ")
            append("ZWJ family \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66 ")
            append("ZWJ skin tech \uD83D\uDC69\uD83C\uDFFD\u200D\uD83D\uDCBB ")
            append("Flags \uD83C\uDDF5\uD83C\uDDF0 \uD83C\uDDFA\uD83C\uDDF8 ")
            append("Subdivision flag \uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC73\uDB40\uDC63\uDB40\uDC74\uDB40\uDC7F ")
            append("Keycap 1\uFE0F\u20E3 ")
            append("Variation selector \u2764\uFE0F \u2600\uFE0F ")
            append("PKR 1,500 \u2013 paid!")
        }

        val cleaned = OutputSanitizer.sanitize(messy, "")
        assertFalse(cleaned.contains("\u2014"))
        assertFalse(cleaned.contains("\u2013"))
        assertFalse(cleaned.contains("\u200D"))
        assertFalse(cleaned.contains("\uFE0F"))
        assertFalse(cleaned.contains("\u20E3"))
        assertFalse(cleaned.contains("\uD83C\uDFFD"))
        assertFalse(cleaned.contains("\uD83C\uDDF5"))
        assertEquals(
            "Assalam-o-Alaikum Skin tone ZWJ family ZWJ skin tech Flags Subdivision flag Keycap Variation selector PKR 1,500 - paid!",
            cleaned
        )
    }

    @Test
    fun keepsOnlyExplicitlyAllowedEmojisAndPreservesVariationSelectorEquivalence() {
        val input = "Thanks \uD83D\uDE42\uD83C\uDF89 Order ready \uD83C\uDF38\u2764\uFE0F\uD83D\uDC4D\uD83C\uDFFD"
        val cleaned = OutputSanitizer.sanitize(input, "\uD83D\uDE42\uD83C\uDF38\u2764")
        assertTrue(cleaned.contains("\uD83D\uDE42"))
        assertTrue(cleaned.contains("\uD83C\uDF38"))
        assertTrue(cleaned.contains("\u2764"))
        assertFalse(cleaned.contains("\uD83C\uDF89"))
        assertFalse(cleaned.contains("\uD83D\uDC4D"))
        assertFalse(cleaned.contains("\uD83C\uDFFD"))
    }

    @Test
    fun preservesNewlinesAndRomanUrduTextCleanly() {
        val input = "Assalam-o-Alaikum \uD83C\uDF89\nLine 2 \u2014 Rs. 3,500\nLine 3: Shukriya!"
        val cleaned = OutputSanitizer.sanitize(input, "")
        assertEquals(
            "Assalam-o-Alaikum\nLine 2, Rs. 3,500\nLine 3: Shukriya!",
            cleaned
        )
    }

    @Test
    fun extractAllowedEmojisOnlyStripsLettersAndCapsLength() {
        val extracted = OutputSanitizer.extractAllowedEmojisOnly("hello \uD83D\uDE42 abc \uD83C\uDF38 123 \uD83D\uDC4D\uD83C\uDFFD")
        assertEquals("\uD83D\uDE42\uD83C\uDF38\uD83D\uDC4D\uD83C\uDFFD", extracted)
    }
}
