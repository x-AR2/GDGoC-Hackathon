package com.example.payment.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Receives incoming SMS broadcasts on sideloaded devices and delegates ONLY allowlisted
 * official shortcodes/bank senders (plus fake-alert detection for personal 03XX senders)
 * to in-memory parsing. Raw SMS text is never logged or persisted.
 */
class PaymentSmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val appContext = context.applicationContext
        if (PaymentWatcherPrefs.refresh(appContext).isPaused) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        // Reassemble multi-part SMS by sender in memory only
        val grouped = LinkedHashMap<String, Pair<StringBuilder, Long>>()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress ?: sms.originatingAddress ?: continue
            val body = sms.displayMessageBody ?: sms.messageBody ?: ""
            val ts = sms.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
            val entry = grouped[sender]
            if (entry == null) {
                grouped[sender] = StringBuilder(body) to ts
            } else {
                entry.first.append(body)
            }
        }
        if (grouped.isEmpty()) return

        val settings = PaymentWatcherPrefs.refresh(appContext)
        if (settings.isPaused) return
        val allowlisted = settings.allowlistedSmsSenders
            .map { com.example.payment.parser.SmsSenderPolicy.normalizeSenderId(it) }
            .toSet()

        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                for ((sender, pair) in grouped) {
                    PaymentCaptureCoordinator.ingestFromSource(
                        context = appContext,
                        source = SmsSource,
                        input = RawEvidenceInput.SmsInput(
                            senderId = sender,
                            body = pair.first.toString(),
                            receivedAtMs = pair.second,
                            allowlistedSenders = allowlisted
                        ),
                        notifyUser = true
                    )
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
