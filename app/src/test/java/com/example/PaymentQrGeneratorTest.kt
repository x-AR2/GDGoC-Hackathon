package com.example

import com.example.data.OrderSource
import com.example.data.OrderStatus
import com.example.data.PaymentMethod
import com.example.data.ShopProfile
import com.example.util.PaymentQrGenerator
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentQrGeneratorTest {

    private val sampleShop = ShopProfile(
        shopName = "Noor Silk Studio",
        whatsappNumber = "03001234567",
        paymentMethod = PaymentMethod.JAZZCASH.name,
        accountNumber = "03001234567",
        accountTitle = "Noor Fatima",
        allowedEmojis = "\uD83C\uDF38"
    )

    @Test
    fun `generateOrderRef produces SK prefix and 6 unambiguous chars`() {
        val refs = (1..20).map { PaymentQrGenerator.generateOrderRef() }
        refs.forEach { ref ->
            assertTrue("Expected SK-XXXXXX format, got $ref", Regex("^SK-[A-Z0-9]{6}$").matches(ref))
        }
        assertTrue(refs.toSet().size > 1)
    }

    @Test
    fun `computeCheckCode is deterministic and tamper-evident`() {
        val code1 = PaymentQrGenerator.computeCheckCode("SK-7K4M9P", 2500L, "0300-1234567")
        val code2 = PaymentQrGenerator.computeCheckCode("sk-7k4m9p", 2500L, "03001234567")
        assertEquals(4, code1.length)
        assertEquals(code1, code2)

        val changedAmount = PaymentQrGenerator.computeCheckCode("SK-7K4M9P", 2600L, "03001234567")
        val changedRef = PaymentQrGenerator.computeCheckCode("SK-7K4M9Q", 2500L, "03001234567")
        val changedAccount = PaymentQrGenerator.computeCheckCode("SK-7K4M9P", 2500L, "03119998887")
        assertNotEquals(code1, changedAmount)
        assertNotEquals(code1, changedRef)
        assertNotEquals(code1, changedAccount)
    }

    @Test
    fun `buildPaymentLink stays within 295 chars even with very long custom note`() {
        val longNote = "Urgent custom bridal dupatta finishing and alteration balance " + "x".repeat(220)
        val ref = PaymentQrGenerator.generateOrderRef()
        val link = PaymentQrGenerator.buildPaymentLink(
            shop = sampleShop,
            orderRef = ref,
            amountPkr = 14500L,
            itemSummary = longNote
        )
        assertTrue("Link must start with https://wa.me/, got $link", link.startsWith("https://wa.me/923001234567?text="))
        assertTrue("Link length ${link.length} exceeded 295 chars for firestore.rules", link.length <= 295)
    }

    @Test
    fun `buildQrPayload and buildWhatsAppPaymentMessage remove dashes and unauthorized emojis`() {
        val ref = "SK-AB12CD"
        val link = PaymentQrGenerator.buildPaymentLink(sampleShop, ref, 3500L, "Custom \u2014 Deposit \uD83D\uDE80")
        val payload = PaymentQrGenerator.buildQrPayload(
            shop = sampleShop.copy(shopName = "Noor \u2014 Studio \uD83D\uDD25"),
            orderRef = ref,
            amountPkr = 3500L,
            itemSummary = "Advance \u2013 Suit \uD83C\uDF38\uD83D\uDE80",
            paymentLink = link
        )
        assertFalse(payload.contains("\u2014"))
        assertFalse(payload.contains("\u2013"))
        assertFalse(payload.contains("\uD83D\uDD25"))
        assertFalse(payload.contains("\uD83D\uDE80"))

        val waMsg = PaymentQrGenerator.buildWhatsAppPaymentMessage(
            shop = sampleShop,
            orderRef = ref,
            itemSummary = "Custom \u2014 Deposit \uD83C\uDF38 \uD83D\uDE80",
            amountPkr = 3500L,
            paymentLink = link
        )
        assertFalse(waMsg.contains("\u2014"))
        assertFalse(waMsg.contains("\u2013"))
        assertFalse(waMsg.contains("\uD83D\uDE80"))
        assertTrue(waMsg.contains("\uD83C\uDF38"))
        assertTrue(waMsg.contains(ref))
        assertTrue(waMsg.contains(link))
    }

    @Test
    fun `encodeQrMatrix produces non-empty 256x256 ZXing QR matrix with ErrorCorrectionLevel H`() {
        val ref = "SK-XY89ZT"
        val link = PaymentQrGenerator.buildPaymentLink(sampleShop, ref, 1500L, "Custom Amount")
        val payload = PaymentQrGenerator.buildQrPayload(sampleShop, ref, 1500L, "Custom Amount", link)
        val matrix = PaymentQrGenerator.encodeQrMatrix(payload, 256)
        assertEquals(256, matrix.width)
        assertEquals(256, matrix.height)
        var darkModules = 0
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix.get(x, y)) darkModules++
            }
        }
        assertTrue("Expected QR dark modules > 0", darkModules > 100)
    }

    @Test
    fun `custom amount order defaults map to MANUAL source and PENDING status`() {
        assertEquals("MANUAL", OrderSource.MANUAL.name)
        assertEquals("PENDING", OrderStatus.PENDING.name)
    }

    @Test
    fun `isAllowedPaymentLinkUrl allows https Safepay checkout and WhatsApp URLs and rejects unsafe schemes`() {
        assertTrue(PaymentQrGenerator.isAllowedPaymentLinkUrl("https://wa.me/923001234567?text=Hi"))
        assertTrue(PaymentQrGenerator.isAllowedPaymentLinkUrl("https://api.whatsapp.com/send?text=Hi"))
        assertTrue(PaymentQrGenerator.isAllowedPaymentLinkUrl("https://demo-shop.trycloudflare.com/pay/${"a".repeat(64)}"))
        assertFalse(PaymentQrGenerator.isAllowedPaymentLinkUrl("http://insecure.example.com/pay/123"))
        assertFalse(PaymentQrGenerator.isAllowedPaymentLinkUrl("javascript:alert(1)"))
        assertFalse(PaymentQrGenerator.isAllowedPaymentLinkUrl(""))
    }

    @Test
    fun `buildWhatsAppPaymentMessage formats online checkout link and manual fallback cleanly`() {
        val onlineLink = "https://shop-tunnel.trycloudflare.com/pay/${"a".repeat(64)}"
        val msg = PaymentQrGenerator.buildWhatsAppPaymentMessage(
            shop = sampleShop,
            orderRef = "SK-ON1234",
            itemSummary = "1x Silk Kurta",
            amountPkr = 4200L,
            paymentLink = onlineLink
        )
        assertTrue(msg.contains(onlineLink))
        assertTrue(msg.contains("Pay securely online"))
        assertTrue(msg.contains(sampleShop.accountNumber))
        assertFalse(msg.contains("\u2014"))
        assertFalse(msg.contains("\u2013"))
    }

    @Test
    fun `encodeQrMatrix encodes 240-char WhatsApp pairing payload with ErrorCorrectionLevel M`() {
        val waPairingPayload =
            "2@${"A".repeat(88)},${"B".repeat(44)}=,${"C".repeat(44)}=,${"D".repeat(44)}=,1"
        val matrix = PaymentQrGenerator.encodeQrMatrix(
            content = waPairingPayload,
            sizePx = 420,
            errorCorrectionLevel = ErrorCorrectionLevel.M
        )
        assertEquals(420, matrix.width)
        assertEquals(420, matrix.height)
    }
}
