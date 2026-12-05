package com.example.payment.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.example.data.SakhiFirestoreRepository
import com.example.whatsapp.BotLocalCache
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Catch-up scanner for the last 48 hours of SMS inbox messages.
 * Invoked on app open (when READ_SMS is granted) and on Payments pull-to-refresh.
 * Only parses allowlisted senders (and flags personal-number scam attempts), never storing raw text.
 */
object SmsInboxScanner {

    private const val FORTY_EIGHT_HOURS_MS = 48L * 3600_000L
    private const val MAX_SCAN_ROWS = 250

    fun hasReadSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun hasReceiveSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun hasPostNotificationsPermission(context: Context): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    suspend fun scanLast48Hours(
        context: Context,
        notifyNewMatches: Boolean = true
    ): CaptureBatchSummary = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val settings = PaymentWatcherPrefs.refresh(appContext)
        if (settings.isPaused) return@withContext CaptureBatchSummary()
        if (!hasReadSmsPermission(appContext)) return@withContext CaptureBatchSummary()

        val uid = Firebase.auth.currentUser?.uid ?: return@withContext CaptureBatchSummary()
        val cachedOwner = BotLocalCache.readOwnerUid(appContext)
        if (cachedOwner.isNotBlank() && cachedOwner != uid) return@withContext CaptureBatchSummary()

        val cutoffMs = System.currentTimeMillis() - FORTY_EIGHT_HOURS_MS
        val repo = SakhiFirestoreRepository(appContext)
        val (existingEvidence, orders) = runCatching {
            repo.fetchEvidenceAndOrdersOnce(uid)
        }.getOrElse {
            return@withContext CaptureBatchSummary()
        }
        val evidenceCache = existingEvidence.toMutableList()

        var newCount = 0
        var fakeCount = 0

        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )
        val selection = "${Telephony.Sms.DATE} >= ?"
        val selectionArgs = arrayOf(cutoffMs.toString())
        val sortOrder = "${Telephony.Sms.DATE} DESC"

        runCatching {
            appContext.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                if (addrIdx < 0 || bodyIdx < 0 || dateIdx < 0) return@use

                var scanned = 0
                val allowlisted = settings.allowlistedSmsSenders
                    .map { com.example.payment.parser.SmsSenderPolicy.normalizeSenderId(it) }
                    .toSet()
                while (cursor.moveToNext() && scanned < MAX_SCAN_ROWS) {
                    scanned++
                    val address = cursor.getString(addrIdx).orEmpty()
                    val body = cursor.getString(bodyIdx).orEmpty()
                    val dateMs = cursor.getLong(dateIdx)
                    if (address.isBlank() || body.isBlank()) continue

                    val outcome = PaymentCaptureCoordinator.ingestFromSource(
                        context = appContext,
                        source = SmsSource,
                        input = RawEvidenceInput.SmsInput(
                            senderId = address,
                            body = body,
                            receivedAtMs = dateMs,
                            allowlistedSenders = allowlisted
                        ),
                        existingEvidenceCache = evidenceCache,
                        existingOrdersCache = orders,
                        notifyUser = notifyNewMatches
                    )
                    when {
                        outcome.isFakeAlert -> fakeCount += 1
                        outcome.changed -> newCount += 1
                    }
                }
            }
        }

        PaymentWatcherPrefs.recordCatchupScanTime(appContext)
        CaptureBatchSummary(
            newEvidenceCount = newCount,
            fakeAlertCount = fakeCount
        )
    }
}
