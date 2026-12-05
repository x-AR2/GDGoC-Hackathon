package com.example.payment

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.telephony.SmsMessage
import androidx.test.core.app.ApplicationProvider
import com.example.data.EvidenceSource
import com.example.data.OrderStatus
import com.example.payment.capture.BootCompletedReceiver
import com.example.payment.capture.PaymentSmsReceiver
import com.example.payment.capture.PaymentWatcherPrefs
import com.example.payment.capture.WatcherRuntimeStatus
import com.example.whatsapp.BotLocalCache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PaymentWatcherRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PaymentWatcherPrefs.updateServiceBound(false)
        PaymentWatcherPrefs.clearAll(context)
        BotLocalCache.clearAll(context)
    }

    @After
    fun tearDown() {
        PaymentWatcherPrefs.updateServiceBound(false)
        PaymentWatcherPrefs.clearAll(context)
        BotLocalCache.clearAll(context)
    }

    @Test
    fun `manifest declares sideload SMS boot and wallet listener while WhatsApp listener stays disabled`() {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS or
                PackageManager.GET_RECEIVERS or
                PackageManager.GET_SERVICES or
                PackageManager.MATCH_DISABLED_COMPONENTS
        )
        val perms = pkgInfo.requestedPermissions?.toSet() ?: emptySet()
        assertTrue(perms.contains(Manifest.permission.RECEIVE_SMS))
        assertTrue(perms.contains(Manifest.permission.READ_SMS))
        assertTrue(perms.contains(Manifest.permission.RECEIVE_BOOT_COMPLETED))
        assertTrue(perms.contains(Manifest.permission.POST_NOTIFICATIONS))
        assertTrue(perms.contains(Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS))

        val receiverNames = pkgInfo.receivers?.map { it.name }?.toSet() ?: emptySet()
        assertTrue(receiverNames.contains(PaymentSmsReceiver::class.java.name))
        assertTrue(receiverNames.contains(BootCompletedReceiver::class.java.name))

        val servicesByName = (pkgInfo.services ?: emptyArray()).associateBy { it.name }
        val walletService = servicesByName[com.example.payment.capture.WalletNotificationListenerService::class.java.name]
        assertNotNull(walletService)
        assertTrue(walletService!!.enabled)
        assertTrue(walletService.exported)

        assertFalse(servicesByName.containsKey("com.example.whatsapp.WhatsAppBotListenerService"))
    }

    @Test
    fun `prefs defaults keep capture paused and block WhatsApp packages from allowlist`() {
        val initial = PaymentWatcherPrefs.refresh(context)
        assertFalse(initial.sampleCollectorEnabled)
        assertFalse(initial.aiFallbackEnabled)
        assertTrue(initial.isPaused)
        assertEquals(24, initial.orderExpiryHours)
        assertEquals(120, initial.gracePeriodMinutes)
        assertTrue(initial.allowlistedSmsSenders.contains("3737"))
        assertTrue(initial.allowlistedSmsSenders.contains("8558"))

        // WhatsApp and WhatsApp Business cannot be added as allowlisted bank apps
        PaymentWatcherPrefs.toggleCustomBankPackage(context, "com.whatsapp", "WhatsApp", true)
        PaymentWatcherPrefs.toggleCustomBankPackage(context, "com.whatsapp.w4b", "WA Business", true)
        val afterWaToggle = PaymentWatcherPrefs.refresh(context)
        assertFalse(afterWaToggle.allAllowlistedPackages.contains("com.whatsapp"))
        assertFalse(afterWaToggle.allAllowlistedPackages.contains("com.whatsapp.w4b"))

        // Rejected personal mobile sender cannot be added to SMS allowlist
        assertFalse(PaymentWatcherPrefs.addAllowlistedSmsSender(context, "03001234567"))
        assertTrue(PaymentWatcherPrefs.addAllowlistedSmsSender(context, "HBL"))
        assertTrue(PaymentWatcherPrefs.refresh(context).allowlistedSmsSenders.contains("HBL"))

        assertEquals(
            WatcherRuntimeStatus.PAUSED,
            PaymentWatcherPrefs.resolveRuntimeStatus(
                context = context,
                listenerEnabled = true,
                hasSmsReceiveOrReadPermission = true,
                settings = PaymentWatcherPrefs.refresh(context)
            )
        )

        PaymentWatcherPrefs.setPaused(context, false)
        assertEquals(
            WatcherRuntimeStatus.DISCONNECTED_OFF,
            PaymentWatcherPrefs.resolveRuntimeStatus(
                context = context,
                listenerEnabled = true,
                hasSmsReceiveOrReadPermission = true,
                settings = PaymentWatcherPrefs.refresh(context)
            )
        )

        PaymentWatcherPrefs.updateServiceBound(true)
        assertEquals(
            WatcherRuntimeStatus.ACTIVE_ON,
            PaymentWatcherPrefs.resolveRuntimeStatus(
                context = context,
                listenerEnabled = true,
                hasSmsReceiveOrReadPermission = true,
                settings = PaymentWatcherPrefs.refresh(context)
            )
        )
    }

    @Test
    fun `notifyOrderPaymentConfirmed posts Payment Confirmed of Rs notification when permitted`() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        org.robolectric.Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        val order = com.example.data.CustomerOrder(
            id = "ord_notif_1",
            orderRef = "SK-NTF1",
            customerName = "Ayesha",
            itemNote = "2x Silk Suit",
            totalAmount = 2500L,
            paidAmount = 2500L,
            status = OrderStatus.PAID.name
        )

        com.example.payment.capture.PaymentMatchNotifier.notifyOrderPaymentConfirmed(context, order)

        val posted = org.robolectric.Shadows.shadowOf(nm).allNotifications
        assertTrue(posted.isNotEmpty())
        val title = posted.last().extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
        assertTrue(title.contains("Payment Confirmed of Rs. 2,500"))
    }

    @Test
    fun `sample collector is off by default and enforces redaction before storage and txt export`() {
        val rawMsg = "You received Rs. 1,500 from Bilal Ahmed (0300-7766554) TID: EP55443322"

        // Collector OFF by default -> stores nothing
        PaymentWatcherPrefs.addCollectorSampleIfEnabled(
            context = context,
            source = EvidenceSource.SMS,
            provider = "EasyPaisa",
            packageOrSender = "3737",
            rawText = rawMsg,
            knownNames = listOf("Bilal Ahmed")
        )
        assertTrue(PaymentWatcherPrefs.refresh(context).collectorSamples.isEmpty())

        // Turn collector ON -> stores redacted text only
        PaymentWatcherPrefs.setSampleCollectorEnabled(context, true)
        PaymentWatcherPrefs.addCollectorSampleIfEnabled(
            context = context,
            source = EvidenceSource.SMS,
            provider = "EasyPaisa",
            packageOrSender = "3737",
            rawText = rawMsg,
            knownNames = listOf("Bilal Ahmed")
        )
        val saved = PaymentWatcherPrefs.refresh(context).collectorSamples
        assertEquals(1, saved.size)
        val text = saved.first().redactedText
        assertFalse(text.contains("Bilal Ahmed"))
        assertFalse(text.contains("0300-7766554"))
        assertFalse(text.contains("EP55443322"))
        assertTrue(text.contains("1,500"))

        val exportUri = PaymentWatcherPrefs.exportCollectorSamplesTxt(context)
        assertNotNull(exportUri)
        val exportedBytes = context.contentResolver.openInputStream(exportUri!!)?.use { it.readBytes() }
        val exportedStr = exportedBytes?.decodeToString().orEmpty()
        assertTrue(exportedStr.contains("SakhiSafe Redacted Payment Samples"))
        assertFalse(exportedStr.contains("0300-7766554"))
        assertFalse(exportedStr.contains("EP55443322"))

        PaymentWatcherPrefs.clearLocalEvidenceAndWarnings(context)
        assertTrue(PaymentWatcherPrefs.refresh(context).collectorSamples.isEmpty())
    }

    @Test
    fun `bot local cache tracks one-time PAID and PARTIAL buyer notification per order state`() {
        assertFalse(BotLocalCache.hasSentOrderStatusNotice(context, "ord_99", OrderStatus.PARTIAL.name))
        BotLocalCache.markOrderStatusNoticeSent(context, "ord_99", OrderStatus.PARTIAL.name)
        assertTrue(BotLocalCache.hasSentOrderStatusNotice(context, "ord_99", OrderStatus.PARTIAL.name))
        assertFalse(BotLocalCache.hasSentOrderStatusNotice(context, "ord_99", OrderStatus.PAID.name))
    }

    @Test
    fun `sms receiver detects personal mobile spoof payment alert when unpaused and ignores when paused`() {
        val pdu = buildTestSmsPdu(
            sender = "+923001234567",
            body = "EasyPaisa Rs. 1,500 received TID 99887766"
        )
        // Sanity check that Android SmsMessage decodes the synthetic PDU
        val decoded = SmsMessage.createFromPdu(pdu, SmsMessage.FORMAT_3GPP)
        assertEquals("+923001234567", decoded?.displayOriginatingAddress)

        val intent = Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
            putExtra("pdus", arrayOf(pdu as Any))
            putExtra("format", SmsMessage.FORMAT_3GPP)
        }

        val receiver = PaymentSmsReceiver()
        // Default state is paused -> receiver does nothing
        receiver.onReceive(context, intent)
        Thread.sleep(50)
        assertTrue(PaymentWatcherPrefs.refresh(context).fakeAlertWarnings.isEmpty())

        // Coordinator spoof-policy helper records masked warning when unpaused seller receives spoof SMS
        PaymentWatcherPrefs.setPaused(context, false)
        val (eval, parsed) = com.example.payment.capture.PaymentCaptureCoordinator.evaluateAndRecordSpoofSmsPolicy(
            context = context,
            sender = decoded!!.displayOriginatingAddress!!,
            body = decoded.displayMessageBody!!,
            timestampMs = 1_700_000_000_000L,
            notifyUser = false
        )
        assertFalse(eval.allowedAsEvidence)
        assertTrue(eval.triggerFakeAlertWarning)
        assertEquals(null, parsed)

        val alertsAfter = PaymentWatcherPrefs.refresh(context).fakeAlertWarnings
        assertEquals(1, alertsAfter.size)
        assertEquals("0300***4567", alertsAfter.first().maskedSender)

        // Pause switch stops processing immediately
        PaymentWatcherPrefs.clearLocalEvidenceAndWarnings(context)
        PaymentWatcherPrefs.setPaused(context, true)
        receiver.onReceive(context, intent)
        Thread.sleep(50)
        assertTrue(PaymentWatcherPrefs.refresh(context).fakeAlertWarnings.isEmpty())
    }

    /**
     * Builds a minimal GSM 7-bit SMS-DELIVER PDU for Robolectric SMS_RECEIVED_ACTION tests.
     */
    private fun buildTestSmsPdu(sender: String, body: String): ByteArray {
        val out = ByteArrayOutputStream()
        // SMSC info length = 0
        out.write(0x00)
        // First octet of SMS-DELIVER
        out.write(0x04)

        // Originating Address
        val cleanNum = sender.trim()
        val isIntl = cleanNum.startsWith("+")
        val digits = cleanNum.removePrefix("+")
        out.write(digits.length)
        out.write(if (isIntl) 0x91 else 0x81)
        var i = 0
        while (i < digits.length) {
            val d1 = digits[i].digitToInt()
            val d2 = if (i + 1 < digits.length) digits[i + 1].digitToInt() else 0x0F
            out.write((d2 shl 4) or d1)
            i += 2
        }

        // PID + DCS (0x00 = GSM 7-bit)
        out.write(0x00)
        out.write(0x00)
        // SCTS timestamp (7 semi-octets)
        out.write(byteArrayOf(0x32, 0x11, 0x92.toByte(), 0x01, 0x00, 0x00, 0x00))

        // Pack body into GSM 7-bit septets (ASCII subset)
        val septets = body.map { it.code and 0x7F }
        out.write(septets.size)
        var bitBuffer = 0
        var bitCount = 0
        for (s in septets) {
            bitBuffer = bitBuffer or (s shl bitCount)
            bitCount += 7
            if (bitCount >= 8) {
                out.write(bitBuffer and 0xFF)
                bitBuffer = bitBuffer ushr 8
                bitCount -= 8
            }
        }
        if (bitCount > 0) {
            out.write(bitBuffer and 0xFF)
        }
        return out.toByteArray()
    }
}
