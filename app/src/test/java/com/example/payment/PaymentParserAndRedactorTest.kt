package com.example.payment

import com.example.data.EvidenceSource
import com.example.data.EvidenceStrength
import com.example.data.ParserConfidence
import com.example.payment.parser.GenericHeuristicPaymentParser
import com.example.payment.parser.PaymentDirection
import com.example.payment.parser.PaymentParserRegistry
import com.example.payment.parser.SmsSenderPolicy
import com.example.payment.parser.TextNormalizerAndHasher
import com.example.payment.parser.TextRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentParserAndRedactorTest {

    private val heuristicParser = GenericHeuristicPaymentParser(
        providerId = "TEST_GENERIC",
        displayProviderName = "Test Wallet",
        id = "test_generic_v1",
        version = 1
    )

    private val fixtureFiles = listOf(
        "easypaisa_notification.txt",
        "easypaisa_sms_3737.txt",
        "jazzcash_notification.txt",
        "jazzcash_sms_8558.txt",
        "sadapay_notification.txt",
        "nayapay_notification.txt",
        "bank_sms_sample.txt"
    )

    @Test
    fun `all fixture files exist and parse cleanly once real samples are pasted`() {
        for (fileName in fixtureFiles) {
            val stream = javaClass.classLoader?.getResourceAsStream("fixtures/$fileName")
            assertNotNull("Missing fixture resource fixtures/$fileName", stream)
            val content = stream!!.bufferedReader().use { it.readText() }
            val lines = content.lines()
            val headerLines = lines.filter { it.startsWith("#") }
            val bodySamples = lines
                .filterNot { it.startsWith("#") }
                .joinToString("\n")
                .split("\n---\n")
                .map { it.trim() }
                .filter { it.isNotBlank() }

            val isPlaceholder = headerLines.any { it.contains("PLACEHOLDER_PASTE_REAL_SAMPLE") }
            if (isPlaceholder && bodySamples.isEmpty()) {
                // Placeholder awaiting user's real Rs. 10 transfer samples
                assertTrue(headerLines.isNotEmpty())
            } else {
                val source = if (fileName.contains("sms")) EvidenceSource.SMS else EvidenceSource.NOTIFICATION
                val senderOrPkg = when {
                    fileName.startsWith("easypaisa_sms") -> "3737"
                    fileName.startsWith("jazzcash_sms") -> "8558"
                    fileName.startsWith("easypaisa") -> PaymentParserRegistry.PKG_EASYPAISA
                    fileName.startsWith("jazzcash") -> PaymentParserRegistry.PKG_JAZZCASH
                    fileName.startsWith("sadapay") -> PaymentParserRegistry.PKG_SADAPAY
                    fileName.startsWith("nayapay") -> PaymentParserRegistry.PKG_NAYAPAY
                    else -> "BANK_SMS"
                }
                for (sample in bodySamples) {
                    val parsed = if (source == EvidenceSource.SMS) {
                        PaymentParserRegistry.getParserForSmsSender(senderOrPkg)
                            .parse(sample, EvidenceSource.SMS, senderOrPkg, 1_700_000_000_000L)
                    } else {
                        PaymentParserRegistry.getParserForPackage(senderOrPkg)
                            .parse(sample, EvidenceSource.NOTIFICATION, senderOrPkg, 1_700_000_000_000L)
                    }
                    assertNotNull("Fixture sample failed to parse in $fileName", parsed)
                    assertTrue(parsed!!.amountPkr > 0L)
                }
            }
        }
    }

    @Test
    fun `registry uses generic fallback and real Play Store packages for all core providers`() {
        val specs = PaymentParserRegistry.allParserSpecs()
        assertEquals(4, specs.size)
        assertTrue(specs.all { !it.usesRealFixtures })
        assertTrue(PaymentParserRegistry.PKG_EASYPAISA == "pk.com.telenor.phoenix")
        assertTrue(PaymentParserRegistry.PKG_JAZZCASH == "com.techlogix.mobilinkcustomer")
        assertTrue(PaymentParserRegistry.PKG_SADAPAY == "com.sadapay")
        assertTrue(PaymentParserRegistry.PKG_NAYAPAY == "com.nayapay.app")
    }

    @Test
    fun `generic parser extracts commas decimals sender tid order ref and returns LOW confidence`() {
        val sample = "You have received Rs. 12,450.50 from Ali Raza (0300-1234567) for SK-7KQ2MX. Trx ID: EP99887766."
        val parsed = heuristicParser.parse(
            rawText = sample,
            source = EvidenceSource.NOTIFICATION,
            senderOrPackage = PaymentParserRegistry.PKG_EASYPAISA,
            receivedAtMs = 1_700_000_000_000L
        )
        assertNotNull(parsed)
        assertEquals(12451L, parsed!!.amountPkr) // Half-up rounding of 12450.50
        assertEquals("12450.50", parsed.amountDecimalFormatted)
        assertEquals("Ali Raza", parsed.senderName)
        assertEquals("0300***4567", parsed.senderPhoneMasked)
        assertEquals("03001234567", parsed.senderPhoneRaw)
        assertEquals("EP99887766", parsed.transactionId)
        assertEquals("SK-7KQ2MX", parsed.extractedOrderRef)
        assertEquals(EvidenceStrength.STRONG, parsed.strength)
        assertEquals(ParserConfidence.LOW, parsed.parserConfidence)
        assertTrue(parsed.requiresFieldReview)
        assertEquals(64, parsed.contentHash.length)
    }

    @Test
    fun `generic parser assigns MEDIUM strength for SMS and WEAK for RECEIPT`() {
        val sample = "PKR 1,500 credited by Zainab Bibi. TID: 11223344."
        val smsParsed = heuristicParser.parse(sample, EvidenceSource.SMS, "3737", 1_700_000_000_000L)
        val receiptParsed = heuristicParser.parse(sample, EvidenceSource.RECEIPT, "receipt", 1_700_000_000_000L)
        assertEquals(EvidenceStrength.MEDIUM, smsParsed?.strength)
        assertEquals(EvidenceStrength.WEAK, receiptParsed?.strength)
    }

    @Test
    fun `negative tests reject OTP promo outgoing and failed messages`() {
        val negativeSamples = listOf(
            "Your OTP verification code is 482910 for Rs. 5,000 transaction. Do not share with anyone.",
            "Win up to Rs. 10,000 cashback offer! Dial *786# to subscribe to promo.",
            "You sent Rs. 3,000 to Muhammad Bilal (03211234567). TID 55443322.",
            "Rs. 2,500 transfer to your wallet failed due to insufficient balance.",
            "Transaction declined and reversed for PKR 1,800."
        )
        for (msg in negativeSamples) {
            val res = heuristicParser.parse(msg, EvidenceSource.NOTIFICATION, "pkg", 1_700_000_000_000L)
            assertNull("Expected null for negative sample: $msg", res)
        }
    }

    @Test
    fun `parser does not backtrack catastrophically on long adversarial input`() {
        val hugeGarbage = "Rs. " + "9".repeat(12_000) + " " + "A".repeat(12_000) + " received"
        val start = System.currentTimeMillis()
        heuristicParser.parse(hugeGarbage, EvidenceSource.SMS, "3737", 1_700_000_000_000L)
        val elapsed = System.currentTimeMillis() - start
        assertTrue("Parser took too long ($elapsed ms)", elapsed < 500L)
    }

    @Test
    fun `sms sender policy accepts 3737 8558 and rejects 03XX or +923XX spoofs with fake alert warning`() {
        val official = SmsSenderPolicy.evaluateIncomingSms(
            rawSender = "3737",
            rawBody = "Rs. 1,500 received TID 123456"
        )
        assertTrue(official.allowedAsEvidence)
        assertFalse(official.triggerFakeAlertWarning)

        val jazzOfficial = SmsSenderPolicy.evaluateIncomingSms(
            rawSender = "8558",
            rawBody = "PKR 2,000 credited to account TID 654321"
        )
        assertTrue(jazzOfficial.allowedAsEvidence)

        val spoofLocal = SmsSenderPolicy.evaluateIncomingSms(
            rawSender = "03001234567",
            rawBody = "EasyPaisa: Rs. 2,500 received in your account. TID 99887766"
        )
        assertFalse(spoofLocal.allowedAsEvidence)
        assertTrue(spoofLocal.isPersonalMobileNumber)
        assertTrue(spoofLocal.triggerFakeAlertWarning)

        val spoofIntl = SmsSenderPolicy.evaluateIncomingSms(
            rawSender = "+923219876543",
            rawBody = "JazzCash Rs. 3,000 credited from buyer TID 445566"
        )
        assertFalse(spoofIntl.allowedAsEvidence)
        assertTrue(spoofIntl.triggerFakeAlertWarning)

        val normalPersonal = SmsSenderPolicy.evaluateIncomingSms(
            rawSender = "03331234567",
            rawBody = "Salam, bhai parcel kab nikle ga?"
        )
        assertFalse(normalPersonal.allowedAsEvidence)
        assertFalse(normalPersonal.triggerFakeAlertWarning)

        val randomPromo = SmsSenderPolicy.evaluateIncomingSms(
            rawSender = "BRAND-SALE",
            rawBody = "Rs. 500 off received on winter collection"
        )
        assertFalse(randomPromo.allowedAsEvidence)
        assertFalse(randomPromo.triggerFakeAlertWarning)
    }

    @Test
    fun `redactor strips names phones IBANs CNICs TIDs and accounts`() {
        val raw = "Dear Ayesha Khan, Rs. 4,500 received from Muhammad Bilal 0300-9876543 " +
            "A/C: 0123456789012 IBAN PK36SCBL0000001123456702 CNIC 35202-1234567-1 TID: TXN987654321."
        val redacted = TextRedactor.redact(raw, knownNames = listOf("Ayesha Khan", "Muhammad Bilal"))

        assertFalse(redacted.contains("Ayesha", ignoreCase = true))
        assertFalse(redacted.contains("Muhammad Bilal", ignoreCase = true))
        assertFalse(redacted.contains("0300-9876543"))
        assertFalse(redacted.contains("TXN987654321"))
        assertFalse(redacted.contains("PK36SCBL0000001123456702"))
        assertFalse(redacted.contains("35202-1234567-1"))
        assertFalse(redacted.contains("0123456789012"))
        assertTrue(redacted.contains("4,500")) // Keeps currency pattern intact for parser design
        assertTrue(redacted.contains("<PHONE>"))
        assertTrue(redacted.contains("<IBAN>"))
        assertTrue(redacted.contains("<CNIC>"))
        assertTrue(redacted.contains("<TID>"))
    }

    @Test
    fun `phone normalizer and sha256 content hash are canonical`() {
        assertEquals("923001234567", TextNormalizerAndHasher.normalizePakistaniPhone("0300-1234567"))
        assertEquals("923001234567", TextNormalizerAndHasher.normalizePakistaniPhone("+92 300 1234567"))
        assertEquals("923001234567", TextNormalizerAndHasher.normalizePakistaniPhone("00923001234567"))
        assertEquals("", TextNormalizerAndHasher.normalizePakistaniPhone("3737"))

        val h1 = TextNormalizerAndHasher.hashRawText("Rs. 1,500   Received  TID: 123")
        val h2 = TextNormalizerAndHasher.hashRawText("  rs. 1,500 received tid: 123 ")
        assertEquals(h1, h2)
        assertEquals(64, h1.length)
        assertEquals(PaymentDirection.INCOMING, heuristicParser.classifyDirection("rs. 1000 received from ali"))
    }
}
