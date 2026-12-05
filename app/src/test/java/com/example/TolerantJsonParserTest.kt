package com.example

import com.example.data.ai.TolerantJsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TolerantJsonParserTest {

    @Test
    fun stripsMarkdownCodeFencesAndExtractsFirstBalancedObject() {
        val raw = """
            Sure, here is the response:
            ```json
            {"replyText":"Assalam-o-Alaikum! Suit is Rs. 3500.","orderConfirmed":false,"totalAmountPkr":0}
            ```
            Hope that helps!
        """.trimIndent()

        val unfenced = TolerantJsonParser.stripCodeFences(raw)
        val extracted = TolerantJsonParser.extractFirstBalancedObject(unfenced)
        assertNotNull(extracted)
        assertEquals(
            """{"replyText":"Assalam-o-Alaikum! Suit is Rs. 3500.","orderConfirmed":false,"totalAmountPkr":0}""",
            extracted
        )
    }

    @Test
    fun repairsTrailingCommasSmartQuotesAndUnescapedNewlines() {
        val raw = "{\u201CreplyText\u201D: \u201COrder\nbooked!\u201D, \u201CorderConfirmed\u201D: true, \u201CtotalAmountPkr\u201D: 2500,}"
        val extracted = TolerantJsonParser.extractFirstBalancedObject(raw)
        assertNotNull(extracted)
        val repaired = TolerantJsonParser.repairCommonJsonIssues(extracted!!)
        assertEquals(
            """{"replyText": "Order\nbooked!", "orderConfirmed": true, "totalAmountPkr": 2500}""",
            repaired
        )
    }

    @Test
    fun returnsNullOnPlainTextAndPreservesCleanFallbackText() {
        val raw = "Assalam-o-Alaikum! We have Lawn Suit for Rs. 3,500."
        assertNull(TolerantJsonParser.extractFirstBalancedObject(raw))
        assertEquals(raw, TolerantJsonParser.stripToPlainText(raw))
    }
}
