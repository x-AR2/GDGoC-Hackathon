package com.example.payment.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.util.PaymentQrGenerator

/**
 * Re-requests NotificationListenerService binding after device reboot or package replacement
 * so wallet payment notifications resume reliably without requiring the seller to reopen Settings.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val appContext = context.applicationContext
            if (!PaymentWatcherPrefs.refresh(appContext).isPaused) {
                PaymentQrGenerator.requestNotificationListenerRebind(appContext)
            }
        }
    }
}
