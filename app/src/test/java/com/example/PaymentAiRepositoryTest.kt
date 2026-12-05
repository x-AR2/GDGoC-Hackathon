package com.example

import com.example.data.AiChatRequest
import com.example.data.AiConnectionTestResult
import com.example.data.AiProvider
import com.example.data.AiProviderResponse
import com.example.data.AiReceiptRequest
import com.example.data.AiSmsRequest
import com.example.data.CatalogProduct
import com.example.data.CheckType
import com.example.data.PaymentAiRepository
import com.example.data.PaymentVerdict
import com.example.data.ShopProfile
import com.example.data.TolerantJsonParser
import com.example.data.VisionUnavailableException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeAiProvider(
    private val chatResponder: suspend (AiChatRequest) -> AiProviderResponse = {
        AiProviderResponse(ok = false, errorMessage = "Unconfigured")
    },
    private val receiptResponder: suspend (AiReceiptRequest) -> AiProviderResponse = {
        AiProviderResponse(ok = false, visionUnavailable = true, errorMessage = "No vision model")
    },
    private val smsResponder: suspend (AiSmsRequest) -> AiProviderResponse = {
        AiProviderResponse(ok = false, errorMessage = "Unconfigured")
    }
) : AiProvider {
    var chatCalls = 0
        private set

    override suspend fun generateChat(request: AiChatRequest): AiProviderResponse {
        chatCalls++
        return chatResponder(request)
    }

    override suspend fun analyzeReceipt(request: AiReceiptRequest): AiProviderResponse =
        receiptResponder(request)

    override suspend fun analyzeSms(request: AiSmsRequest): AiProviderResponse =
        smsResponder(request)

    override suspend fun testConnection(): AiConnectionTestResult =
        AiConnectionTestResult(passed = true, modelUsed = "fake:free", message = "OK")
}

class PaymentAiRepositoryTest {

    @Test
    fun `tolerant json parser extracts json from fences think tags and trailing commas`() {
        val raw = """
            <think>Checking catalogue prices</think>
            Here is your JSON:
            ```json
            {
              "replyText": "Assalam-o-Alaikum! Suit is Rs. 3,500.",
              "orderConfirmed": true,
              "totalAmountPkr": 3500,
            }
            ```
        """.trimIndent()
        val parsed = TolerantJsonParser.parseObject(raw)
        assertNotNull(parsed)
        assertEquals("Assalam-o-Alaikum! Suit is Rs. 3,500.", parsed?.optString("replyText"))
        assertTrue(parsed?.optBoolean("orderConfirmed") == true)
        assertEquals(3500L, parsed?.optLong("totalAmountPkr"))
    }

    @Test
    fun `tolerant json parser returns null on plain prose`() {
        assertNull(TolerantJsonParser.parseObject("Assalam-o-Alaikum, how can I help?"))
    }

    @Test
    fun `empty catalogue returns friendly add products first message without calling ai`() = runTest {
        val provider = FakeAiProvider()
        val repo = PaymentAiRepository(provider)

        val result = repo.generateShopBotReply(
            shopProfile = ShopProfile(shopName = "Ayesha Boutique"),
            catalogue = emptyList(),
            history = emptyList(),
            incomingMessage = "Price?",
            customerName = "Hina"
        )

        assertEquals(0, provider.chatCalls)
        assertFalse(result.orderConfirmed)
        assertTrue(result.replyText.contains("add products", ignoreCase = true))
    }

    @Test
    fun `chat falls back cleanly to plain text when model does not return json`() = runTest {
        val provider = FakeAiProvider(
            chatResponder = {
                AiProviderResponse(
                    ok = true,
                    modelUsed = "nvidia/nemotron-3.5-lightning:free",
                    rawText = "Assalam-o-Alaikum! Pink Lawn Suit Rs. 3,500 ka hai.",
                    parsedJson = null,
                    textFallback = true
                )
            }
        )
        val repo = PaymentAiRepository(provider)
        val products = listOf(CatalogProduct(id = "1", name = "Pink Lawn Suit", pricePkr = 3500L, available = true))

        val result = repo.generateShopBotReply(
            shopProfile = ShopProfile(shopName = "Ayesha Boutique"),
            catalogue = products,
            history = emptyList(),
            incomingMessage = "Pink suit price?",
            customerName = "Hina"
        )

        assertFalse(result.orderConfirmed)
        assertEquals("Assalam-o-Alaikum! Pink Lawn Suit Rs. 3,500 ka hai.", result.replyText)
    }

    @Test
    fun `confirmed order reconciles exact total from catalogue instead of trusting ai total`() = runTest {
        val raw = """
            {
              "replyText": "Order booked!",
              "orderConfirmed": true,
              "orderedItems": [{"productName": "Pink Lawn Suit", "quantity": 2}],
              "orderedItemsSummary": "2x Pink Lawn Suit",
              "totalAmountPkr": 500,
              "customerNameDetected": "Hina"
            }
        """.trimIndent()
        val parsed = TolerantJsonParser.parseObject(raw)
        val provider = FakeAiProvider(
            chatResponder = {
                AiProviderResponse(ok = true, modelUsed = "test:free", rawText = raw, parsedJson = parsed)
            }
        )
        val repo = PaymentAiRepository(provider)
        val products = listOf(CatalogProduct(id = "1", name = "Pink Lawn Suit", pricePkr = 3500L, available = true))

        val result = repo.generateShopBotReply(
            shopProfile = ShopProfile(shopName = "Ayesha Boutique"),
            catalogue = products,
            history = emptyList(),
            incomingMessage = "Confirm 2 pink suits",
            customerName = "Hina"
        )

        assertTrue(result.orderConfirmed)
        assertEquals(7000L, result.totalAmountPkr)
        assertEquals("2x Pink Lawn Suit", result.orderedItemsSummary)
    }

    @Test
    fun `sms verifier enforces personal 03XX sender scam alert even if model says SAFE`() = runTest {
        val raw = """
            {
              "verdict": "SAFE",
              "detectedAmount": 3500,
              "provider": "EasyPaisa",
              "senderName": "Ali",
              "senderPhone": "03001234567",
              "transactionId": "TID123456",
              "summaryEn": "Looks okay.",
              "summaryUrdu": "Theek hai.",
              "redFlags": [],
              "recipientMatchesSeller": true
            }
        """.trimIndent()
        val parsed = TolerantJsonParser.parseObject(raw)
        val provider = FakeAiProvider(
            smsResponder = {
                AiProviderResponse(ok = true, modelUsed = "test:free", rawText = raw, parsedJson = parsed)
            }
        )
        val repo = PaymentAiRepository(provider)

        val res = repo.analyzePaymentSms(
            smsText = "You have received Rs 3500 from Ali TID123456",
            senderNumber = "03001234567",
            expectedAmountPkr = 3500L,
            customerName = "Ali"
        )

        assertEquals(PaymentVerdict.SCAM_ALERT, res.verdict)
        assertTrue(res.redFlags.any { it.contains("personal mobile", ignoreCase = true) })
    }

    @Test
    fun `sms verifier enforces shortfall incomplete and recipient mismatch scam alert`() = runTest {
        val repo = PaymentAiRepository(FakeAiProvider())
        val mismatchJson = TolerantJsonParser.parseObject(
            """
            {
              "verdict": "SAFE",
              "detectedAmount": 3500,
              "provider": "JazzCash",
              "transactionId": "TID999",
              "recipientMatchesSeller": false
            }
            """.trimIndent()
        )!!
        val mismatchResult = repo.buildAnalysisResultFromJson(
            json = mismatchJson,
            checkType = CheckType.SCREENSHOT,
            expectedAmountPkr = 3500L,
            fallbackName = "Sara",
            fallbackPhone = "",
            linkedOrderId = null
        )
        assertEquals(PaymentVerdict.SCAM_ALERT, mismatchResult.verdict)

        val shortJson = TolerantJsonParser.parseObject(
            """
            {
              "verdict": "SAFE",
              "detectedAmount": 1500,
              "provider": "JazzCash",
              "transactionId": "TID888",
              "recipientMatchesSeller": true
            }
            """.trimIndent()
        )!!
        val shortResult = repo.buildAnalysisResultFromJson(
            json = shortJson,
            checkType = CheckType.SMS,
            expectedAmountPkr = 3500L,
            fallbackName = "Sara",
            fallbackPhone = "8558",
            linkedOrderId = null
        )
        assertEquals(PaymentVerdict.INCOMPLETE, shortResult.verdict)
        assertEquals(2000L, shortResult.shortfallAmount)
    }

    @Test
    fun `vision unavailable exception contract works`() {
        val ex = VisionUnavailableException("No free vision model available right now.")
        assertTrue(ex.message!!.contains("vision", ignoreCase = true))
    }

    @Test
    fun `chat falls back cleanly to catalogue quote and books explicit confirmations when ai fails`() = runTest {
        val provider = FakeAiProvider(
            chatResponder = {
                AiProviderResponse(ok = false, httpStatus = 429, errorMessage = "Rate limited")
            }
        )
        val repo = PaymentAiRepository(provider)
        val products = listOf(CatalogProduct(id = "1", name = "Pink Lawn Suit", pricePkr = 3500L, available = true))

        val quote = repo.generateShopBotReply(
            shopProfile = ShopProfile(shopName = "Ayesha Boutique"),
            catalogue = products,
            history = emptyList(),
            incomingMessage = "Pink suit price?",
            customerName = "Hina"
        )
        assertFalse(quote.orderConfirmed)
        assertTrue(quote.replyText.contains("Pink Lawn Suit"))
        assertTrue(quote.replyText.contains("3500"))

        val confirmed = repo.generateShopBotReply(
            shopProfile = ShopProfile(shopName = "Ayesha Boutique"),
            catalogue = products,
            history = emptyList(),
            incomingMessage = "Yes, confirm 2x Pink Lawn Suit",
            customerName = "Hina"
        )
        assertTrue(confirmed.orderConfirmed)
        assertEquals("2x Pink Lawn Suit", confirmed.orderedItemsSummary)
        assertEquals(7000L, confirmed.totalAmountPkr)
    }
}
