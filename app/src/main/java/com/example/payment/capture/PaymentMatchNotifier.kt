package com.example.payment.capture

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.CustomerOrder
import com.example.data.PaymentEvidence
import com.example.payment.matcher.MatchEvaluation
import com.example.payment.matcher.MatchOutcomeType
import com.example.util.SakhiOutputSanitizer
import com.example.util.formatPkr

object PaymentMatchNotifier {

    const val CHANNEL_ID = "sakhi_payment_matches"
    const val EXTRA_CONFIRM_EVIDENCE_ID = "extra_confirm_evidence_id"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.payment_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.payment_channel_desc)
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Posts a local notification prompting the seller to open the confirmation sheet.
     * Never marks PAID directly from notification actions.
     */
    fun notifyMatch(
        context: Context,
        evidence: PaymentEvidence,
        evaluation: MatchEvaluation
    ) {
        if (!canPostNotifications(context)) return

        ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val senderPart = evidence.senderName.ifBlank {
            evidence.senderPhoneMasked.ifBlank { evidence.provider.ifBlank { "Buyer" } }
        }
        val amt = formatPkr(evidence.amountPkr)
        val firstCandidate = evaluation.candidates.firstOrNull()?.order

        val (title, body) = when (evaluation.outcome) {
            MatchOutcomeType.MATCHED -> {
                val ref = firstCandidate?.orderRef ?: "pending order"
                "$amt from $senderPart may match $ref" to
                    "Tap to review source (${evidence.strength}) and confirm payment."
            }
            MatchOutcomeType.AMBIGUOUS -> {
                "$amt from $senderPart matches ${evaluation.candidates.size} orders" to
                    "Tap to pick the right order before marking PAID."
            }
            MatchOutcomeType.PARTIAL -> {
                val ref = firstCandidate?.orderRef ?: "order"
                "Partial $amt received for $ref" to
                    "Remaining ${formatPkr(evaluation.shortfallAfterPkr)}. Tap to confirm."
            }
            MatchOutcomeType.OVERPAID -> {
                val ref = firstCandidate?.orderRef ?: "order"
                "$amt received for $ref (+${formatPkr(evaluation.overpaidDiffPkr)})" to
                    "Tap to review overpayment before marking PAID."
            }
            MatchOutcomeType.RED_FLAG -> {
                "Alert: check $amt payment carefully" to
                    evaluation.redFlagReason.ifBlank { "Tap to inspect red flag in Payments." }
            }
            MatchOutcomeType.NO_MATCH -> {
                "$amt ${evidence.provider} alert received" to
                    "Tap to link this payment to an order."
            }
            MatchOutcomeType.DUPLICATE -> return
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_CONFIRM_EVIDENCE_ID, evidence.id)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            evidence.id.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(SakhiOutputSanitizer.replaceDashes(title))
            .setContentText(SakhiOutputSanitizer.replaceDashes(body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(SakhiOutputSanitizer.replaceDashes(body)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(evidence.id.hashCode(), notification)
    }

    fun notifyOrderPaymentConfirmed(context: Context, order: CustomerOrder) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val amountPkr = order.paidAmount.takeIf { it > 0L } ?: order.totalAmount
        val amt = formatPkr(amountPkr)
        val refLabel = order.orderRef.ifBlank { order.id }.ifBlank { "Order" }
        val buyerLabel = order.customerName.ifBlank { "Customer" }
        val itemLabel = order.itemNote.ifBlank { "Order items" }

        val title = SakhiOutputSanitizer.replaceDashes("Payment Confirmed of $amt")
        val body = SakhiOutputSanitizer.replaceDashes(
            "Order $refLabel ($itemLabel) from $buyerLabel is confirmed PAID."
        )

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val notificationId = ("paid_${order.id.ifBlank { refLabel }}").hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(notificationId, notification)
    }

    fun notifyFakeSmsWarning(context: Context, maskedSender: String) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            maskedSender.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Fake payment SMS alert from $maskedSender")
            .setContentText("Personal mobile numbers are never real wallet alerts. Do not ship.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        manager.notify(("fake_$maskedSender").hashCode(), notification)
    }
}
