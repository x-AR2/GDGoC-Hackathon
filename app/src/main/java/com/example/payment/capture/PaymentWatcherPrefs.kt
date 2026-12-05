package com.example.payment.capture

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.data.EvidenceSource
import com.example.payment.parser.FakeAlertEvent
import com.example.payment.parser.PaymentParserRegistry
import com.example.payment.parser.RedactedCollectorSample
import com.example.payment.parser.SmsSenderPolicy
import com.example.payment.parser.TextRedactor
import com.example.util.SakhiOutputSanitizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class PaymentWatcherSettings(
    val isPaused: Boolean = true,
    val serviceBound: Boolean = false,
    val customBankPackages: Map<String, String> = emptyMap(),
    val allowlistedSmsSenders: List<String> = SmsSenderPolicy.DEFAULT_OFFICIAL_SENDERS.sorted(),
    val orderExpiryHours: Int = 24,
    val gracePeriodMinutes: Int = 120,
    val sampleCollectorEnabled: Boolean = false,
    val aiFallbackEnabled: Boolean = false,
    val collectorSamples: List<RedactedCollectorSample> = emptyList(),
    val fakeAlertWarnings: List<FakeAlertEvent> = emptyList(),
    val lastCatchupScanMs: Long = 0L
) {
    val allAllowlistedPackages: Set<String>
        get() = (PaymentParserRegistry.DEFAULT_WALLET_PACKAGES + customBankPackages.keys) -
            PaymentWatcherPrefs.BLOCKED_MESSAGING_PACKAGES
}

data class InstalledAppOption(
    val packageName: String,
    val label: String,
    val isFinanceLikely: Boolean
)

enum class WatcherRuntimeStatus {
    ACTIVE_ON,
    PAUSED,
    NEEDS_PERMISSION,
    DISCONNECTED_OFF
}

object PaymentWatcherPrefs {

    val BLOCKED_MESSAGING_PACKAGES = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b"
    )

    private const val PREFS_NAME = "sakhisafe_payment_watcher"
    private const val KEY_PAUSED = "watcher_paused"
    private const val KEY_CUSTOM_BANK_PACKAGES = "custom_bank_packages_json"
    private const val KEY_SMS_SENDERS = "allowlisted_sms_senders_json"
    private const val KEY_ORDER_EXPIRY_HOURS = "order_expiry_hours"
    private const val KEY_GRACE_MINUTES = "grace_period_minutes"
    private const val KEY_SAMPLE_COLLECTOR_ON = "sample_collector_enabled"
    private const val KEY_AI_FALLBACK_ON = "ai_fallback_enabled"
    private const val KEY_COLLECTOR_SAMPLES = "collector_samples_json"
    private const val KEY_FAKE_ALERTS = "fake_alerts_json"
    private const val KEY_LAST_SMS_SCAN_MS = "last_sms_catchup_ms"

    private const val MAX_SAMPLES = 30
    private const val MAX_FAKE_ALERTS = 15

    private val _settings = MutableStateFlow(PaymentWatcherSettings())
    val settings: StateFlow<PaymentWatcherSettings> = _settings.asStateFlow()

    @Volatile
    private var serviceBoundFlag: Boolean = false

    fun refresh(context: Context): PaymentWatcherSettings {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val loaded = PaymentWatcherSettings(
            isPaused = prefs.getBoolean(KEY_PAUSED, true),
            serviceBound = serviceBoundFlag,
            customBankPackages = parsePackageMap(prefs.getString(KEY_CUSTOM_BANK_PACKAGES, null)),
            allowlistedSmsSenders = parseSmsSenders(prefs.getString(KEY_SMS_SENDERS, null)),
            orderExpiryHours = prefs.getInt(KEY_ORDER_EXPIRY_HOURS, 24).coerceIn(1, 168),
            gracePeriodMinutes = prefs.getInt(KEY_GRACE_MINUTES, 120).coerceIn(0, 1440),
            sampleCollectorEnabled = prefs.getBoolean(KEY_SAMPLE_COLLECTOR_ON, false),
            aiFallbackEnabled = prefs.getBoolean(KEY_AI_FALLBACK_ON, false),
            collectorSamples = parseSamples(prefs.getString(KEY_COLLECTOR_SAMPLES, null)),
            fakeAlertWarnings = parseFakeAlerts(prefs.getString(KEY_FAKE_ALERTS, null)),
            lastCatchupScanMs = prefs.getLong(KEY_LAST_SMS_SCAN_MS, 0L)
        )
        _settings.value = loaded
        return loaded
    }

    fun updateServiceBound(bound: Boolean) {
        serviceBoundFlag = bound
        _settings.value = _settings.value.copy(serviceBound = bound)
    }

    fun setPaused(context: Context, paused: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PAUSED, paused)
            .commit()
        refresh(context)
    }

    fun setSampleCollectorEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SAMPLE_COLLECTOR_ON, enabled)
            .commit()
        refresh(context)
    }

    fun setAiFallbackEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AI_FALLBACK_ON, enabled)
            .commit()
        refresh(context)
    }

    fun setOrderExpiryHours(context: Context, hours: Int) {
        val safe = hours.coerceIn(1, 168)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_ORDER_EXPIRY_HOURS, safe)
            .commit()
        refresh(context)
    }

    fun setGracePeriodMinutes(context: Context, minutes: Int) {
        val safe = minutes.coerceIn(0, 1440)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_GRACE_MINUTES, safe)
            .commit()
        refresh(context)
    }

    fun toggleCustomBankPackage(context: Context, packageName: String, appLabel: String, enabled: Boolean) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isBlank() ||
            cleanPkg in PaymentParserRegistry.DEFAULT_WALLET_PACKAGES ||
            cleanPkg in BLOCKED_MESSAGING_PACKAGES
        ) {
            return
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = parsePackageMap(prefs.getString(KEY_CUSTOM_BANK_PACKAGES, null)).toMutableMap()
        if (enabled) {
            map[cleanPkg] = SakhiOutputSanitizer.replaceDashes(appLabel).trim().ifBlank { cleanPkg }.take(40)
        } else {
            map.remove(cleanPkg)
        }
        val json = JSONObject().apply {
            map.entries.take(30).forEach { (k, v) -> put(k, v) }
        }
        prefs.edit().putString(KEY_CUSTOM_BANK_PACKAGES, json.toString()).commit()
        refresh(context)
    }

    fun addAllowlistedSmsSender(context: Context, senderId: String): Boolean {
        val normalized = SmsSenderPolicy.normalizeSenderId(senderId).take(24)
        if (normalized.length < 3) return false
        if (com.example.payment.parser.TextNormalizerAndHasher.isPersonalPakistaniMobile(normalized)) {
            return false
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val list = parseSmsSenders(prefs.getString(KEY_SMS_SENDERS, null)).toMutableList()
        if (normalized !in list) {
            list.add(normalized)
            saveSmsSenders(prefs, list)
            refresh(context)
        }
        return true
    }

    fun removeAllowlistedSmsSender(context: Context, senderId: String) {
        val normalized = SmsSenderPolicy.normalizeSenderId(senderId)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = parseSmsSenders(prefs.getString(KEY_SMS_SENDERS, null))
            .filterNot { it == normalized }
            .ifEmpty { SmsSenderPolicy.DEFAULT_OFFICIAL_SENDERS.sorted() }
        saveSmsSenders(prefs, updated)
        refresh(context)
    }

    fun resetDefaultSmsSenders(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        saveSmsSenders(prefs, SmsSenderPolicy.DEFAULT_OFFICIAL_SENDERS.sorted())
        refresh(context)
    }

    private fun saveSmsSenders(prefs: android.content.SharedPreferences, list: List<String>) {
        val arr = JSONArray().apply { list.take(30).forEach { put(it) } }
        prefs.edit().putString(KEY_SMS_SENDERS, arr.toString()).commit()
    }

    /**
     * Defense-in-depth: ALWAYS redacts raw text before persisting to the local sample collector.
     * No-op when sampleCollectorEnabled is false.
     */
    fun addCollectorSampleIfEnabled(
        context: Context,
        source: EvidenceSource,
        provider: String,
        packageOrSender: String,
        rawText: String,
        knownNames: List<String>,
        capturedAtMs: Long = System.currentTimeMillis()
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_SAMPLE_COLLECTOR_ON, false)) return
        val redacted = TextRedactor.redact(rawText, knownNames)
            .replace("\r", " ")
            .trim()
            .take(500)
        if (redacted.isBlank()) return

        val current = parseSamples(prefs.getString(KEY_COLLECTOR_SAMPLES, null)).toMutableList()
        if (current.any { it.redactedText == redacted && it.packageOrSender == packageOrSender }) {
            return
        }
        current.add(
            0,
            RedactedCollectorSample(
                id = UUID.randomUUID().toString(),
                source = source,
                provider = provider.take(40),
                packageOrSender = packageOrSender.take(60),
                redactedText = redacted,
                capturedAtMs = capturedAtMs
            )
        )
        val trimmed = current.take(MAX_SAMPLES)
        saveSamples(prefs, trimmed)
        refresh(context)
    }

    fun deleteCollectorSample(context: Context, sampleId: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val filtered = parseSamples(prefs.getString(KEY_COLLECTOR_SAMPLES, null))
            .filterNot { it.id == sampleId }
        saveSamples(prefs, filtered)
        refresh(context)
    }

    fun clearCollectorSamples(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_COLLECTOR_SAMPLES).commit()
        refresh(context)
    }

    fun exportCollectorSamplesTxt(context: Context): Uri? {
        val samples = refresh(context).collectorSamples
        if (samples.isEmpty()) return null
        return runCatching {
            val dir = File(context.cacheDir, "sample_exports").apply { mkdirs() }
            val outFile = File(dir, "sakhisafe_payment_samples.txt")
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            val content = buildString {
                appendLine("# SakhiSafe Redacted Payment Samples")
                appendLine("# Names, phone numbers, accounts, CNICs, IBANs, and TIDs were redacted locally.")
                appendLine("# Check once before sharing to confirm no personal info remains.")
                appendLine()
                samples.forEachIndexed { idx, s ->
                    appendLine("--- Sample ${idx + 1} ---")
                    appendLine("Source: ${s.source.name}")
                    appendLine("Provider: ${s.provider}")
                    appendLine("PackageOrSender: ${s.packageOrSender}")
                    appendLine("Time: ${fmt.format(Date(s.capturedAtMs))}")
                    appendLine("Text: ${s.redactedText}")
                    appendLine()
                }
            }
            outFile.writeText(content, Charsets.UTF_8)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        }.getOrNull()
    }

    fun addFakeAlertWarning(context: Context, event: FakeAlertEvent) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = parseFakeAlerts(prefs.getString(KEY_FAKE_ALERTS, null)).toMutableList()
        if (current.any {
                it.maskedSender == event.maskedSender &&
                    kotlin.math.abs(it.receivedAtMs - event.receivedAtMs) < 30_000L
            }
        ) {
            return
        }
        current.add(0, event)
        val arr = JSONArray()
        current.take(MAX_FAKE_ALERTS).forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("maskedSender", item.maskedSender)
                    put("receivedAtMs", item.receivedAtMs)
                    put("summaryEn", item.summaryEn)
                    put("summaryUrdu", item.summaryUrdu)
                }
            )
        }
        prefs.edit().putString(KEY_FAKE_ALERTS, arr.toString()).commit()
        refresh(context)
    }

    fun dismissFakeAlertWarning(context: Context, id: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val filtered = parseFakeAlerts(prefs.getString(KEY_FAKE_ALERTS, null)).filterNot { it.id == id }
        val arr = JSONArray()
        filtered.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("maskedSender", item.maskedSender)
                    put("receivedAtMs", item.receivedAtMs)
                    put("summaryEn", item.summaryEn)
                    put("summaryUrdu", item.summaryUrdu)
                }
            )
        }
        prefs.edit().putString(KEY_FAKE_ALERTS, arr.toString()).commit()
        refresh(context)
    }

    fun recordCatchupScanTime(context: Context, timestampMs: Long = System.currentTimeMillis()) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_SMS_SCAN_MS, timestampMs)
            .apply()
        refresh(context)
    }

    fun clearLocalEvidenceAndWarnings(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_FAKE_ALERTS)
            .remove(KEY_COLLECTOR_SAMPLES)
            .remove(KEY_LAST_SMS_SCAN_MS)
            .commit()
        refresh(context)
    }

    fun clearAll(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        refresh(context)
    }

    fun resolveRuntimeStatus(
        context: Context,
        listenerEnabled: Boolean,
        hasSmsReceiveOrReadPermission: Boolean,
        settings: PaymentWatcherSettings
    ): WatcherRuntimeStatus {
        return when {
            settings.isPaused -> WatcherRuntimeStatus.PAUSED
            !listenerEnabled && !hasSmsReceiveOrReadPermission -> WatcherRuntimeStatus.NEEDS_PERMISSION
            !listenerEnabled -> WatcherRuntimeStatus.NEEDS_PERMISSION
            !settings.serviceBound -> WatcherRuntimeStatus.DISCONNECTED_OFF
            else -> WatcherRuntimeStatus.ACTIVE_ON
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M &&
            !PermissionHelper.isIgnoringBatteryOptimizations(context)
        ) {
            val directIntent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                android.net.Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(directIntent) }.isSuccess) {
                return
            }
        }
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (!opened) {
            com.example.util.PaymentQrGenerator.openAppDetailsSettings(context)
        }
    }

    fun openWalletApp(
        context: Context,
        providerName: String,
        customBankPackages: Map<String, String> = _settings.value.customBankPackages
    ): Boolean {
        val lower = providerName.lowercase()
        val candidatePackages = buildList {
            when {
                lower.contains("easypaisa") -> add(PaymentParserRegistry.PKG_EASYPAISA)
                lower.contains("jazz") -> add(PaymentParserRegistry.PKG_JAZZCASH)
                lower.contains("sada") -> add(PaymentParserRegistry.PKG_SADAPAY)
                lower.contains("naya") -> add(PaymentParserRegistry.PKG_NAYAPAY)
            }
            customBankPackages.entries
                .filter { (_, label) -> label.isNotBlank() && lower.contains(label.lowercase()) }
                .forEach { add(it.key) }
            addAll(PaymentParserRegistry.DEFAULT_WALLET_PACKAGES)
            addAll(customBankPackages.keys)
        }.distinct()

        val pm = context.packageManager
        for (pkg in candidatePackages) {
            val launch = pm.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launch != null && runCatching { context.startActivity(launch) }.isSuccess) {
                return true
            }
        }
        return false
    }

    fun getInstalledLaunchableApps(context: Context): List<InstalledAppOption> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())

        val financeHints = listOf(
            "bank", "pay", "wallet", "meezan", "hbl", "ubl", "alfalah", "mcb",
            "faysal", "habib", "allied", "askari", "js", "alflah", "raast", "zindigi", "ubank"
        )

        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName ||
                    pkg in PaymentParserRegistry.DEFAULT_WALLET_PACKAGES ||
                    pkg in BLOCKED_MESSAGING_PACKAGES
                ) {
                    return@mapNotNull null
                }
                val label = info.loadLabel(pm).toString().trim().ifBlank { pkg }
                val hay = "${pkg.lowercase()} ${label.lowercase()}"
                val isFinance = financeHints.any { hay.contains(it) }
                InstalledAppOption(packageName = pkg, label = label, isFinanceLikely = isFinance)
            }
            .distinctBy { it.packageName }
            .sortedWith(compareByDescending<InstalledAppOption> { it.isFinanceLikely }.thenBy { it.label })
    }

    private fun saveSamples(prefs: android.content.SharedPreferences, items: List<RedactedCollectorSample>) {
        val arr = JSONArray()
        items.take(MAX_SAMPLES).forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("source", s.source.name)
                    put("provider", s.provider)
                    put("packageOrSender", s.packageOrSender)
                    put("redactedText", s.redactedText)
                    put("capturedAtMs", s.capturedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_COLLECTOR_SAMPLES, arr.toString()).commit()
    }

    private fun parsePackageMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k !in BLOCKED_MESSAGING_PACKAGES) {
                        put(k, obj.optString(k, k))
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun parseSmsSenders(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return SmsSenderPolicy.DEFAULT_OFFICIAL_SENDERS.sorted()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx -> SmsSenderPolicy.normalizeSenderId(arr.optString(idx, "")) }
                .filter { it.isNotBlank() }
                .ifEmpty { SmsSenderPolicy.DEFAULT_OFFICIAL_SENDERS.sorted() }
        }.getOrDefault(SmsSenderPolicy.DEFAULT_OFFICIAL_SENDERS.sorted())
    }

    private fun parseSamples(raw: String?): List<RedactedCollectorSample> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val o = arr.getJSONObject(idx)
                RedactedCollectorSample(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    source = EvidenceSource.fromRaw(o.optString("source", "SMS")),
                    provider = o.optString("provider", ""),
                    packageOrSender = o.optString("packageOrSender", ""),
                    redactedText = o.optString("redactedText", ""),
                    capturedAtMs = o.optLong("capturedAtMs", 0L)
                )
            }.filter { it.redactedText.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun parseFakeAlerts(raw: String?): List<FakeAlertEvent> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val o = arr.getJSONObject(idx)
                FakeAlertEvent(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    maskedSender = o.optString("maskedSender", ""),
                    receivedAtMs = o.optLong("receivedAtMs", 0L),
                    summaryEn = o.optString("summaryEn", ""),
                    summaryUrdu = o.optString("summaryUrdu", "")
                )
            }
        }.getOrDefault(emptyList())
    }
}
