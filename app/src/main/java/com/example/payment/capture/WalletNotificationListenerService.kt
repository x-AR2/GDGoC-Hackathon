package com.example.payment.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.util.PaymentQrGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Wallet-only NotificationListenerService.
 * Strictly listens ONLY to user-enabled wallet and bank app packages (e.g. EasyPaisa, JazzCash,
 * SadaPay, NayaPay, or seller-chosen bank apps) when the watcher switch is ON.
 * Explicitly ignores WhatsApp (com.whatsapp, com.whatsapp.w4b) and every other app.
 */
class WalletNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        PaymentWatcherPrefs.refresh(applicationContext)
        PaymentWatcherPrefs.updateServiceBound(true)
        Log.d(TAG, "WalletNotificationListenerService connected.")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        PaymentWatcherPrefs.updateServiceBound(false)
        if (!PaymentWatcherPrefs.refresh(applicationContext).isPaused) {
            PaymentQrGenerator.requestNotificationListenerRebind(applicationContext)
        }
        Log.w(TAG, "WalletNotificationListenerService disconnected.")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return

        // Hard-block WhatsApp packages: linked-devices bridge handles all WhatsApp communication.
        if (pkg in PaymentWatcherPrefs.BLOCKED_MESSAGING_PACKAGES) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val watcherSettings = PaymentWatcherPrefs.refresh(applicationContext)
        if (watcherSettings.isPaused) return
        if (pkg !in watcherSettings.allAllowlistedPackages) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.joinToString(" ") { it?.toString().orEmpty() }
            .orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val body = listOf(bigText, text, textLines)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()

        if (title.isBlank() && body.isBlank()) return

        val postTime = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val customLabel = watcherSettings.customBankPackages[pkg] ?: "Bank App"
        serviceScope.launch {
            PaymentCaptureCoordinator.ingestFromSource(
                context = applicationContext,
                source = NotificationSource,
                input = RawEvidenceInput.NotificationInput(
                    packageName = pkg,
                    title = title,
                    body = body,
                    receivedAtMs = postTime,
                    customAppLabel = customLabel
                ),
                notifyUser = true
            )
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        PaymentWatcherPrefs.updateServiceBound(false)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WalletNotifListener"
    }
}
