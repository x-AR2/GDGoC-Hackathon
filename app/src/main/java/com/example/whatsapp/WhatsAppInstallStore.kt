package com.example.whatsapp

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class WhatsAppInstallState(
    val installId: String = "",
    val bridgeUrl: String = "",
    val sessionId: String = "",
    val pairedUid: String = "",
    val pairedPhoneMasked: String = "",
    val pairedAtMs: Long = 0L,
    val fcmToken: String = "",
    val lastHeartbeatAtMs: Long = 0L
)

/**
 * Stores per-install WhatsApp setup & pairing state exclusively in [Context.getNoBackupFilesDir].
 * Android Auto Backup and D2D transfer never restore files from noBackupFilesDir, so reinstalling
 * the app cleanly resets WhatsApp setup while keeping cloud shop/order records intact.
 */
object WhatsAppInstallStore {

    private const val TAG = "WhatsAppInstallStore"
    private const val FILE_NAME = "sakhisafe_wa_setup.json"
    private val lock = Any()

    private fun storeFile(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, FILE_NAME)

    fun readState(context: Context): WhatsAppInstallState {
        synchronized(lock) {
            val file = storeFile(context)
            if (!file.exists()) {
                val fresh = WhatsAppInstallState(installId = UUID.randomUUID().toString())
                writeLocked(file, fresh)
                return fresh
            }
            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
            val parsed = fromJson(raw)
            if (parsed != null && parsed.installId.isNotBlank()) {
                return parsed
            }
            val fresh = (parsed ?: WhatsAppInstallState()).copy(
                installId = parsed?.installId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            )
            writeLocked(file, fresh)
            return fresh
        }
    }

    fun getOrCreateInstallId(context: Context): String = readState(context).installId

    fun readBridgeUrl(context: Context): String {
        val url = readState(context).bridgeUrl.trim()
        return if (url.isBlank() || BotUrlPolicy.isKnownStaleUrl(url)) "" else url
    }

    fun saveBridgeUrl(context: Context, url: String) {
        val normalized = BotUrlPolicy.validateBridgeUrlInput(url).normalizedUrl
        updateState(context) { current ->
            current.copy(bridgeUrl = normalized)
        }
    }

    fun hasConfiguredSetupForUid(context: Context, uid: String): Boolean {
        val state = readState(context)
        return isSetupPresentForUid(state, uid)
    }

    fun markPaired(
        context: Context,
        uid: String,
        sessionId: String,
        phoneMasked: String,
        nowMs: Long = System.currentTimeMillis()
    ) {
        updateState(context) { current ->
            current.copy(
                pairedUid = uid.trim(),
                sessionId = sessionId.trim().ifBlank { current.sessionId },
                pairedPhoneMasked = phoneMasked.trim(),
                pairedAtMs = if (current.pairedAtMs > 0L) current.pairedAtMs else nowMs,
                lastHeartbeatAtMs = nowMs
            )
        }
    }

    fun markHeartbeatSent(
        context: Context,
        fcmToken: String = "",
        nowMs: Long = System.currentTimeMillis()
    ) {
        updateState(context) { current ->
            current.copy(
                fcmToken = fcmToken.trim().ifBlank { current.fcmToken },
                lastHeartbeatAtMs = nowMs
            )
        }
    }

    fun saveFcmToken(context: Context, fcmToken: String) {
        val clean = fcmToken.trim()
        if (clean.isBlank()) return
        updateState(context) { current ->
            current.copy(fcmToken = clean)
        }
    }

    fun resetSetup(context: Context, rotateInstallId: Boolean = true): WhatsAppInstallState {
        synchronized(lock) {
            val existing = runCatching {
                val f = storeFile(context)
                if (f.exists()) fromJson(f.readText(Charsets.UTF_8)) else null
            }.getOrNull()
            val nextId = if (rotateInstallId) {
                UUID.randomUUID().toString()
            } else {
                existing?.installId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            }
            val cleared = WhatsAppInstallState(installId = nextId)
            writeLocked(storeFile(context), cleared)
            return cleared
        }
    }

    suspend fun tryRefreshFcmTokenReflectively(context: Context): String {
        val existing = readState(context).fcmToken
        val fetched = runCatching {
            val clazz = Class.forName("com.google.firebase.messaging.FirebaseMessaging")
            val getInstance = clazz.getMethod("getInstance")
            val instance = getInstance.invoke(null) ?: return@runCatching ""
            val getToken = clazz.getMethod("getToken")
            @Suppress("UNCHECKED_CAST")
            val task = getToken.invoke(instance) as? Task<String> ?: return@runCatching ""
            task.await().orEmpty().trim()
        }.getOrNull().orEmpty()
        if (fetched.isNotBlank() && fetched != existing) {
            saveFcmToken(context, fetched)
            return fetched
        }
        return fetched.ifBlank { existing }
    }

    private fun updateState(
        context: Context,
        transform: (WhatsAppInstallState) -> WhatsAppInstallState
    ): WhatsAppInstallState {
        synchronized(lock) {
            val file = storeFile(context)
            val current = if (file.exists()) {
                fromJson(runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty())
                    ?: WhatsAppInstallState(installId = UUID.randomUUID().toString())
            } else {
                WhatsAppInstallState(installId = UUID.randomUUID().toString())
            }
            val safeCurrent = if (current.installId.isBlank()) {
                current.copy(installId = UUID.randomUUID().toString())
            } else {
                current
            }
            val updated = transform(safeCurrent)
            writeLocked(file, updated)
            return updated
        }
    }

    private fun writeLocked(file: File, state: WhatsAppInstallState) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(toJson(state), Charsets.UTF_8)
        }.onFailure { err ->
            Log.w(TAG, "Failed writing noBackup WhatsApp setup file: ${err.message}")
        }
    }

    fun toJson(state: WhatsAppInstallState): String {
        return JSONObject().apply {
            put("installId", state.installId)
            put("bridgeUrl", state.bridgeUrl)
            put("sessionId", state.sessionId)
            put("pairedUid", state.pairedUid)
            put("pairedPhoneMasked", state.pairedPhoneMasked)
            put("pairedAtMs", state.pairedAtMs)
            put("fcmToken", state.fcmToken)
            put("lastHeartbeatAtMs", state.lastHeartbeatAtMs)
        }.toString()
    }

    fun fromJson(raw: String?): WhatsAppInstallState? {
        val trimmed = raw.orEmpty().trim()
        if (trimmed.isBlank() || !trimmed.startsWith("{")) return null
        return runCatching {
            val obj = JSONObject(trimmed)
            WhatsAppInstallState(
                installId = obj.optString("installId", "").trim(),
                bridgeUrl = obj.optString("bridgeUrl", "").trim(),
                sessionId = obj.optString("sessionId", "").trim(),
                pairedUid = obj.optString("pairedUid", "").trim(),
                pairedPhoneMasked = obj.optString("pairedPhoneMasked", "").trim(),
                pairedAtMs = obj.optLong("pairedAtMs", 0L).coerceAtLeast(0L),
                fcmToken = obj.optString("fcmToken", "").trim(),
                lastHeartbeatAtMs = obj.optLong("lastHeartbeatAtMs", 0L).coerceAtLeast(0L)
            )
        }.getOrNull()
    }

    fun isSetupPresentForUid(state: WhatsAppInstallState, currentUid: String): Boolean {
        val uid = currentUid.trim()
        if (uid.isBlank()) return false
        val hasBridge = BotUrlPolicy.isBridgeConfigured(state.bridgeUrl, isDebugBuild = true)
        return hasBridge && (state.pairedUid.isBlank() || state.pairedUid == uid)
    }
}
