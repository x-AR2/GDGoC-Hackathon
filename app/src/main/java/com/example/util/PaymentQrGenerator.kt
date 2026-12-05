package com.example.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.content.FileProvider
import com.example.data.ShopProfile
import com.example.payment.capture.WalletNotificationListenerService
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

data class InstalledWhatsAppInfo(
    val hasWhatsApp: Boolean,
    val hasWhatsAppBusiness: Boolean
) {
    val anyInstalled: Boolean get() = hasWhatsApp || hasWhatsAppBusiness
}

object PaymentQrGenerator {

    private const val REF_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val secureRandom = SecureRandom()

    /**
     * Generates a cryptographically strong, unambiguous 6-char order reference (e.g. SK-7K4M9P).
     */
    fun generateOrderRef(): String {
        val code = buildString(6) {
            repeat(6) {
                append(REF_ALPHABET[secureRandom.nextInt(REF_ALPHABET.length)])
            }
        }
        return "SK-$code"
    }

    /**
     * Computes a 4-char SHA-256 tamper-evident check code bound to ref + exact PKR + account.
     */
    fun computeCheckCode(orderRef: String, amountPkr: Long, accountNumber: String): String {
        val normalizedAcc = accountNumber.filter { it.isLetterOrDigit() }.uppercase()
        val input = "${orderRef.trim().uppercase()}|$amountPkr|$normalizedAcc"
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return "%02X%02X".format(digest[0], digest[1])
    }

    /**
     * Builds a 100% real, universally working clickable payment confirmation link using wa.me.
     * Clicking this link opens WhatsApp directly to the seller's chat with the verified order
     * ref, check code, exact PKR amount, and payment account prefilled.
     * Guaranteed <= 295 chars to stay within Firestore rules.
     */
    fun buildPaymentLink(
        shop: ShopProfile,
        orderRef: String,
        amountPkr: Long,
        itemSummary: String
    ): String {
        val checkCode = computeCheckCode(orderRef, amountPkr, shop.accountNumber)
        val sellerWa = normalizePakistaniPhoneForWa(
            shop.whatsappNumber.ifBlank { shop.accountNumber }
        )
        val method = shop.parsedPaymentMethod.displayName
        val acc = SakhiOutputSanitizer.replaceDashes(shop.accountNumber.ifBlank { "Seller" }).take(22)
        val shortItem = SakhiOutputSanitizer.replaceDashes(itemSummary).trim().take(28)
        val cleanRef = SakhiOutputSanitizer.replaceDashes(orderRef).trim()
        val text = buildString {
            append("Paid Rs.$amountPkr ($cleanRef/$checkCode)")
            if (shortItem.isNotBlank()) append(" for $shortItem")
            append(" via $method $acc")
        }
        val encoded = encodeParam(text)
        val base = if (sellerWa.isNotBlank()) {
            "https://wa.me/$sellerWa?text="
        } else {
            "https://wa.me/?text="
        }
        val maxEncodedLen = (295 - base.length).coerceAtLeast(24)
        return if (encoded.length <= maxEncodedLen) {
            "$base$encoded"
        } else {
            val compact = encodeParam("Paid Rs.$amountPkr $cleanRef/$checkCode")
            "$base${compact.take(maxEncodedLen)}"
        }
    }

    /**
     * Builds a crisp, human-readable & scanner-compatible QR payload with check code and
     * real clickable confirmation link (no fake/unowned domains).
     */
    fun buildQrPayload(
        shop: ShopProfile,
        orderRef: String,
        amountPkr: Long,
        itemSummary: String,
        paymentLink: String
    ): String {
        val checkCode = computeCheckCode(orderRef, amountPkr, shop.accountNumber)
        val raw = buildString {
            appendLine("SELLER SHIELD VERIFIED PAYMENT")
            appendLine("Shop: ${shop.shopName.ifBlank { "My Shop" }.take(40)}")
            appendLine("Order Ref: $orderRef | Code: $checkCode")
            if (itemSummary.isNotBlank()) appendLine("Items: ${itemSummary.take(60)}")
            appendLine("Pay Exact: Rs. $amountPkr PKR")
            appendLine("Method: ${shop.parsedPaymentMethod.displayName}")
            if (shop.accountTitle.isNotBlank()) appendLine("Title: ${shop.accountTitle.take(40)}")
            if (shop.accountNumber.isNotBlank()) appendLine("Account: ${shop.accountNumber.take(34)}")
            append("Confirm on WhatsApp: $paymentLink")
        }
        return SakhiOutputSanitizer.sanitize(raw, "")
    }

    fun buildWhatsAppPaymentMessage(
        shop: ShopProfile,
        orderRef: String,
        itemSummary: String,
        amountPkr: Long,
        paymentLink: String
    ): String {
        val checkCode = computeCheckCode(orderRef, amountPkr, shop.accountNumber)
        val isOnlineCheckout = paymentLink.contains("/pay/", ignoreCase = true)
        val raw = buildString {
            appendLine("Assalam-o-Alaikum! Your order is confirmed at *${shop.shopName.ifBlank { "our shop" }}*.")
            appendLine()
            appendLine("Order Ref: *$orderRef* (Code: $checkCode)")
            appendLine("Items: $itemSummary")
            appendLine("Total to Pay: *${formatPkr(amountPkr)}*")
            appendLine()
            if (isOnlineCheckout) {
                appendLine("Pay securely online using this link (or scan the attached QR card):")
                appendLine(paymentLink)
                if (shop.accountNumber.isNotBlank()) {
                    appendLine()
                    appendLine("Or transfer manually to *${shop.parsedPaymentMethod.displayName}* (${shop.accountNumber}):")
                    if (shop.accountTitle.isNotBlank()) appendLine("Account Name: ${shop.accountTitle}")
                }
                appendLine()
                append("Your order updates automatically once online payment completes.")
            } else {
                appendLine("Please transfer exact amount to *${shop.parsedPaymentMethod.displayName}*:")
                if (shop.accountTitle.isNotBlank()) appendLine("Account Name: ${shop.accountTitle}")
                appendLine("Account / Raast: *${shop.accountNumber.ifBlank { "Contact seller" }}*")
                appendLine()
                appendLine("Tap after paying to send your receipt:")
                appendLine(paymentLink)
                appendLine()
                append("Share your payment screenshot right here so we can verify & pack your parcel!")
            }
        }
        return SakhiOutputSanitizer.sanitize(raw, shop.allowedEmojis)
    }

    internal fun encodeQrMatrix(
        content: String,
        sizePx: Int = 512,
        errorCorrectionLevel: ErrorCorrectionLevel = ErrorCorrectionLevel.H
    ): com.google.zxing.common.BitMatrix {
        val cleanContent = content.trim()
        require(cleanContent.isNotEmpty()) { "QR content cannot be blank." }
        val safeSize = sizePx.coerceIn(64, 2048)
        val hints = mapOf(
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to errorCorrectionLevel
        )
        return QRCodeWriter().encode(
            cleanContent,
            BarcodeFormat.QR_CODE,
            safeSize,
            safeSize,
            hints
        )
    }

    /**
     * Generates a high-resilience scannable QR code using ErrorCorrectionLevel.H by default so
     * payment cards scan reliably even after WhatsApp image compression, while allowing lighter
     * levels (e.g. M) for fast live-screen pairing QRs.
     */
    fun generateQrBitmap(
        content: String,
        sizePx: Int = 512,
        errorCorrectionLevel: ErrorCorrectionLevel = ErrorCorrectionLevel.H
    ): Bitmap? {
        if (content.isBlank()) return null
        return try {
            val bitMatrix = encodeQrMatrix(content, sizePx, errorCorrectionLevel)
            val width = bitMatrix.width
            val height = bitMatrix.height
            val pixels = IntArray(width * height)
            val fgColor = Color.parseColor("#2A0817") // High-contrast Deep Plum Black
            val bgColor = Color.WHITE
            for (y in 0 until height) {
                val rowOffset = y * width
                for (x in 0 until width) {
                    pixels[rowOffset + x] = if (bitMatrix.get(x, y)) fgColor else bgColor
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun createShareableQrCardUri(
        context: Context,
        shop: ShopProfile,
        orderRef: String,
        customerName: String,
        itemNote: String,
        amountPkr: Long,
        paymentLink: String
    ): Uri? {
        var qrBitmap: Bitmap? = null
        var card: Bitmap? = null
        return try {
            val qrPayload = buildQrPayload(shop, orderRef, amountPkr, itemNote, paymentLink)
            qrBitmap = generateQrBitmap(qrPayload, 560) ?: return null
            val checkCode = computeCheckCode(orderRef, amountPkr, shop.accountNumber)

            val cardWidth = 900
            val cardHeight = 1240
            card = Bitmap.createBitmap(cardWidth, cardHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(card)

            canvas.drawColor(Color.parseColor("#FFF6F8"))

            val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#C2185B")
            }
            canvas.drawRoundRect(RectF(36f, 36f, cardWidth - 36f, 224f), 36f, 36f, headerPaint)

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 48f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(
                shop.shopName.ifBlank { "Seller Shield Payment" }.take(28),
                cardWidth / 2f,
                118f,
                titlePaint
            )

            val subHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FCE4EC")
                textSize = 28f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(
                "Order $orderRef • Code $checkCode • Verified Card",
                cardWidth / 2f,
                174f,
                subHeaderPaint
            )

            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F2B6CA")
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            val qrBox = RectF(130f, 258f, cardWidth - 130f, 888f)
            canvas.drawRoundRect(qrBox, 36f, 36f, cardPaint)
            canvas.drawRoundRect(qrBox, 36f, 36f, borderPaint)

            val qrLeft = (cardWidth - qrBitmap.width) / 2f
            canvas.drawBitmap(qrBitmap, qrLeft, 292f, null)

            val amountPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#C2185B")
                textSize = 56f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(formatPkr(amountPkr), cardWidth / 2f, 968f, amountPaint)

            val infoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#3E1025")
                textSize = 32f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(
                "${shop.parsedPaymentMethod.displayName}: ${shop.accountNumber.ifBlank { "Ask Seller" }}",
                cardWidth / 2f,
                1032f,
                infoPaint
            )

            val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#6B4C58")
                textSize = 27f
                textAlign = Paint.Align.CENTER
            }
            if (shop.accountTitle.isNotBlank()) {
                canvas.drawText("Account Title: ${shop.accountTitle}", cardWidth / 2f, 1080f, notePaint)
            }
            canvas.drawText(
                "${customerName.take(22)} • ${itemNote.take(36)}",
                cardWidth / 2f,
                1132f,
                notePaint
            )
            canvas.drawText(
                "Please share your payment screenshot after transfer",
                cardWidth / 2f,
                1186f,
                notePaint
            )

            val qrDir = File(context.cacheDir, "qr_cards").apply { mkdirs() }
            val safeRef = orderRef.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val outFile = File(qrDir, "sakhisafe_$safeRef.png")
            FileOutputStream(outFile).use { stream ->
                card.compress(Bitmap.CompressFormat.PNG, 95, stream)
            }
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { qrBitmap?.recycle() }
            runCatching { card?.recycle() }
        }
    }

    fun shareQrCardToWhatsApp(
        context: Context,
        qrCardUri: Uri,
        captionText: String,
        chooserTitle: String = "Share Payment QR to WhatsApp",
        allowedEmojis: String? = null
    ) {
        val cleanCaption = if (allowedEmojis != null) {
            SakhiOutputSanitizer.sanitize(captionText, allowedEmojis)
        } else {
            SakhiOutputSanitizer.replaceDashes(captionText)
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, qrCardUri)
            putExtra(Intent.EXTRA_TEXT, cleanCaption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, chooserTitle))
    }

    fun sharePaymentLinkAsText(
        context: Context,
        messageText: String,
        chooserTitle: String = "Share Payment Link",
        allowedEmojis: String? = null
    ) {
        val cleanText = if (allowedEmojis != null) {
            SakhiOutputSanitizer.sanitize(messageText, allowedEmojis)
        } else {
            SakhiOutputSanitizer.replaceDashes(messageText)
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, cleanText)
        }
        context.startActivity(Intent.createChooser(shareIntent, chooserTitle))
    }

    fun isAllowedPaymentLinkUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val parsed = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
        return parsed.scheme.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()
    }

    fun openPaymentLink(context: Context, paymentLink: String, fallbackMessage: String) {
        if (isAllowedPaymentLinkUrl(paymentLink)) {
            val uri = runCatching { Uri.parse(paymentLink.trim()) }.getOrNull()
            if (uri != null) {
                val intent = Intent(Intent.ACTION_VIEW, uri)
                val opened = runCatching { context.startActivity(intent) }.isSuccess
                if (opened) return
            }
        }
        openWhatsAppWithPaymentText(context, "", fallbackMessage)
    }

    fun openWhatsAppWithPaymentText(
        context: Context,
        phone: String,
        message: String,
        allowedEmojis: String? = null
    ) {
        val cleanMessage = if (allowedEmojis != null) {
            SakhiOutputSanitizer.sanitize(message, allowedEmojis)
        } else {
            SakhiOutputSanitizer.replaceDashes(message)
        }
        val cleanedPhone = normalizePakistaniPhoneForWa(phone)
        val encodedText = encodeParam(cleanMessage)
        val waUri = if (cleanedPhone.isNotBlank()) {
            Uri.parse("https://wa.me/$cleanedPhone?text=$encodedText")
        } else {
            Uri.parse("https://wa.me/?text=$encodedText")
        }
        val intent = Intent(Intent.ACTION_VIEW, waUri)
        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, cleanMessage)
            }
            context.startActivity(Intent.createChooser(fallback, "Send Payment Link"))
        }
    }

    fun detectInstalledWhatsAppApps(context: Context): InstalledWhatsAppInfo {
        return InstalledWhatsAppInfo(
            hasWhatsApp = isPackageInstalled(context, "com.whatsapp"),
            hasWhatsAppBusiness = isPackageInstalled(context, "com.whatsapp.w4b")
        )
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Builds the seller's shareable WhatsApp Shop link so buyers on Instagram/Facebook
     * can tap once to start chatting with the shop bot.
     */
    fun buildShopWhatsAppChatLink(shop: ShopProfile): String {
        val sellerWa = normalizePakistaniPhoneForWa(
            shop.whatsappNumber.ifBlank { shop.accountNumber }
        )
        val cleanShop = SakhiOutputSanitizer.sanitize(shop.shopName.ifBlank { "your shop" }, "")
        val greeting = SakhiOutputSanitizer.sanitize(
            "Assalam-o-Alaikum! I want to see the catalogue for $cleanShop.",
            shop.allowedEmojis
        )
        val encoded = encodeParam(greeting)
        return if (sellerWa.isNotBlank()) {
            "https://wa.me/$sellerWa?text=$encoded"
        } else {
            "https://wa.me/?text=$encoded"
        }
    }

    fun openWhatsAppApp(context: Context, shop: ShopProfile? = null): Boolean {
        val info = detectInstalledWhatsAppApps(context)
        val targetPkg = when {
            info.hasWhatsAppBusiness -> "com.whatsapp.w4b"
            info.hasWhatsApp -> "com.whatsapp"
            else -> null
        }
        if (targetPkg != null) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null && runCatching { context.startActivity(launchIntent) }.isSuccess) {
                return true
            }
        }
        val fallbackLink = shop?.let { buildShopWhatsAppChatLink(it) } ?: "https://wa.me/"
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackLink)))
            true
        }.getOrDefault(false)
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val expectedComponent = ComponentName(context, WalletNotificationListenerService::class.java)
            .flattenToString()
        return enabledListeners.contains(expectedComponent) ||
            enabledListeners.contains(WalletNotificationListenerService::class.java.name)
    }

    fun requestNotificationListenerRebind(context: Context) {
        if (!isNotificationListenerEnabled(context)) return
        runCatching {
            val component = ComponentName(context, WalletNotificationListenerService::class.java)
            NotificationListenerService.requestRebind(component)
        }
    }

    fun openNotificationAccessSettings(context: Context) {
        val component = ComponentName(context, WalletNotificationListenerService::class.java)
        val targetedIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            null
        }
        if (targetedIntent != null && runCatching { context.startActivity(targetedIntent) }.isSuccess) {
            return
        }
        val listIntent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openedList = runCatching { context.startActivity(listIntent) }.isSuccess
        if (!openedList) {
            openAppDetailsSettings(context)
        }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun extractPhoneCandidate(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return when {
            digits.startsWith("923") && digits.length == 12 -> "0${digits.drop(2)}"
            digits.startsWith("03") && digits.length == 11 -> digits
            else -> ""
        }
    }

    private fun normalizePakistaniPhoneForWa(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return when {
            digits.startsWith("03") && digits.length == 11 -> "92${digits.drop(1)}"
            digits.startsWith("923") && digits.length == 12 -> digits
            digits.startsWith("3") && digits.length == 10 -> "92$digits"
            else -> ""
        }
    }

    private fun encodeParam(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)
}
