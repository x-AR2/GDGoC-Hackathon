package com.example.whatsapp

import android.content.Context
import com.example.data.CatalogProduct
import com.example.data.PaymentMethod
import com.example.data.ShopProfile
import com.example.util.SakhiOutputSanitizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class WhatsAppBridgeStatus(
    val serviceBound: Boolean = false,
    val lastSender: String = "",
    val lastReplyPreview: String = "",
    val lastOrderRef: String = "",
    val lastReplyAtMs: Long = 0L,
    val totalAutoReplies: Int = 0,
    val todayAutoReplies: Int = 0,
    val dailyReplyCap: Int = WhatsAppGuardrails.DEFAULT_DAILY_CAP,
    val todayDateKey: String = "",
    val guardrailWarning: String = "",
    val lastError: String = ""
)

object BotLocalCache {
    private const val PREFS_NAME = "sakhisafe_bot_cache"
    private const val KEY_OWNER_UID = "owner_uid"
    private const val KEY_PROFILE = "shop_profile_json"
    private const val KEY_CATALOGUE = "catalogue_json"
    private const val KEY_LAST_SENDER = "bridge_last_sender"
    private const val KEY_LAST_REPLY = "bridge_last_reply"
    private const val KEY_LAST_ORDER_REF = "bridge_last_order_ref"
    private const val KEY_LAST_REPLY_AT = "bridge_last_reply_at"
    private const val KEY_TOTAL_REPLIES = "bridge_total_replies"
    private const val KEY_DAILY_DATE = "bridge_daily_date"
    private const val KEY_DAILY_REPLIES = "bridge_daily_replies"
    private const val KEY_DAILY_CAP = "bridge_daily_cap"
    private const val KEY_SENDER_DAILY_COUNTS = "bridge_sender_daily_counts"
    private const val KEY_GUARDRAIL_WARNING = "bridge_guardrail_warning"
    private const val KEY_LAST_ERROR = "bridge_last_error"
    private const val KEY_AI_PROXY_URL = "ai_proxy_url"
    private const val KEY_BRIDGE_URL = "bridge_url"
    private const val KEY_SAFETY_NOTICE_ACCEPTED = "safety_notice_accepted"
    private const val KEY_SENT_STATUS_NOTICES = "sent_order_status_notices_json"

    private val _bridgeStatus = MutableStateFlow(WhatsAppBridgeStatus())
    val bridgeStatus: StateFlow<WhatsAppBridgeStatus> = _bridgeStatus.asStateFlow()

    fun refreshBridgeStatus(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = WhatsAppGuardrails.utcDateKey(nowMs)
        val storedDate = prefs.getString(KEY_DAILY_DATE, "").orEmpty()
        val dailyCap = WhatsAppGuardrails.clampDailyCap(
            prefs.getInt(KEY_DAILY_CAP, WhatsAppGuardrails.DEFAULT_DAILY_CAP)
        )
        val todayReplies = if (storedDate == today) prefs.getInt(KEY_DAILY_REPLIES, 0) else 0
        val current = _bridgeStatus.value
        _bridgeStatus.value = current.copy(
            lastSender = prefs.getString(KEY_LAST_SENDER, "").orEmpty(),
            lastReplyPreview = prefs.getString(KEY_LAST_REPLY, "").orEmpty(),
            lastOrderRef = prefs.getString(KEY_LAST_ORDER_REF, "").orEmpty(),
            lastReplyAtMs = prefs.getLong(KEY_LAST_REPLY_AT, 0L),
            totalAutoReplies = prefs.getInt(KEY_TOTAL_REPLIES, 0),
            todayAutoReplies = todayReplies,
            dailyReplyCap = dailyCap,
            todayDateKey = today,
            guardrailWarning = prefs.getString(KEY_GUARDRAIL_WARNING, "").orEmpty(),
            lastError = prefs.getString(KEY_LAST_ERROR, "").orEmpty()
        )
    }

    fun updateServiceBound(bound: Boolean) {
        _bridgeStatus.value = _bridgeStatus.value.copy(serviceBound = bound)
    }

    fun readDailyReplyCap(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WhatsAppGuardrails.clampDailyCap(
            prefs.getInt(KEY_DAILY_CAP, WhatsAppGuardrails.DEFAULT_DAILY_CAP)
        )
    }

    fun saveDailyReplyCap(context: Context, cap: Int, nowMs: Long = System.currentTimeMillis()) {
        val safeCap = WhatsAppGuardrails.clampDailyCap(cap)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_DAILY_CAP, safeCap)
            .putString(KEY_GUARDRAIL_WARNING, "")
            .apply()
        refreshBridgeStatus(context, nowMs)
    }

    fun resetDailyQuotaForToday(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val today = WhatsAppGuardrails.utcDateKey(nowMs)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DAILY_DATE, today)
            .putInt(KEY_DAILY_REPLIES, 0)
            .putString(KEY_SENDER_DAILY_COUNTS, "{}")
            .putString(KEY_GUARDRAIL_WARNING, "")
            .putString(KEY_LAST_ERROR, "")
            .apply()
        refreshBridgeStatus(context, nowMs)
    }

    fun evaluateAutoReplyGuardrail(
        context: Context,
        senderKey: String,
        hasAvailableProducts: Boolean,
        lastSenderReplyAtMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): GuardrailEvalResult {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = WhatsAppGuardrails.utcDateKey(nowMs)
        val storedDate = prefs.getString(KEY_DAILY_DATE, "").orEmpty()
        val todayReplies = if (storedDate == today) prefs.getInt(KEY_DAILY_REPLIES, 0) else 0
        val dailyCap = WhatsAppGuardrails.clampDailyCap(
            prefs.getInt(KEY_DAILY_CAP, WhatsAppGuardrails.DEFAULT_DAILY_CAP)
        )
        val senderCounts = if (storedDate == today) {
            parseSenderCounts(prefs.getString(KEY_SENDER_DAILY_COUNTS, null))
        } else {
            emptyMap()
        }
        val senderTodayCount = senderCounts[senderKey] ?: 0

        return WhatsAppGuardrails.evaluateAutoReply(
            hasAvailableProducts = hasAvailableProducts,
            todayAutoReplies = todayReplies,
            dailyReplyCap = dailyCap,
            senderTodayCount = senderTodayCount,
            lastSenderReplyAtMs = lastSenderReplyAtMs,
            nowMs = nowMs
        )
    }

    fun recordGuardrailNotice(context: Context, notice: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = SakhiOutputSanitizer.sanitize(notice, "").trim().take(180)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GUARDRAIL_WARNING, clean)
            .apply()
        refreshBridgeStatus(context, nowMs)
    }

    fun recordAutoReplySuccess(
        context: Context,
        sender: String,
        senderKey: String,
        replyPreview: String,
        orderRef: String = "",
        nowMs: Long = System.currentTimeMillis()
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nextCount = prefs.getInt(KEY_TOTAL_REPLIES, 0) + 1
        val today = WhatsAppGuardrails.utcDateKey(nowMs)
        val storedDate = prefs.getString(KEY_DAILY_DATE, "").orEmpty()
        val nextTodayCount = if (storedDate == today) prefs.getInt(KEY_DAILY_REPLIES, 0) + 1 else 1
        val dailyCap = WhatsAppGuardrails.clampDailyCap(
            prefs.getInt(KEY_DAILY_CAP, WhatsAppGuardrails.DEFAULT_DAILY_CAP)
        )

        val senderMap = if (storedDate == today) {
            parseSenderCounts(prefs.getString(KEY_SENDER_DAILY_COUNTS, null)).toMutableMap()
        } else {
            mutableMapOf()
        }
        val safeKey = senderKey.ifBlank { sender }.take(60)
        senderMap[safeKey] = (senderMap[safeKey] ?: 0) + 1
        val senderJson = JSONObject().apply {
            senderMap.entries.take(100).forEach { (k, v) -> put(k, v) }
        }.toString()

        val warnAt = ((dailyCap * 4) + 4) / 5
        val warning = when {
            nextTodayCount >= dailyCap ->
                "Daily free-tier guardrail reached ($nextTodayCount/$dailyCap replies today)."
            nextTodayCount >= warnAt ->
                "Approaching daily free-tier guardrail ($nextTodayCount/$dailyCap auto-replies today)."
            else -> ""
        }

        val cleanPreview = SakhiOutputSanitizer.replaceDashes(replyPreview)
            .replace("\n", " ")
            .trim()
            .take(120)

        prefs.edit()
            .putString(KEY_LAST_SENDER, sender.take(60))
            .putString(KEY_LAST_REPLY, cleanPreview)
            .putString(KEY_LAST_ORDER_REF, orderRef.take(30))
            .putLong(KEY_LAST_REPLY_AT, nowMs)
            .putInt(KEY_TOTAL_REPLIES, nextCount)
            .putString(KEY_DAILY_DATE, today)
            .putInt(KEY_DAILY_REPLIES, nextTodayCount)
            .putString(KEY_SENDER_DAILY_COUNTS, senderJson)
            .putString(KEY_GUARDRAIL_WARNING, warning)
            .putString(KEY_LAST_ERROR, "")
            .apply()

        _bridgeStatus.value = _bridgeStatus.value.copy(
            serviceBound = true,
            lastSender = sender.take(60),
            lastReplyPreview = cleanPreview,
            lastOrderRef = orderRef.take(30),
            lastReplyAtMs = nowMs,
            totalAutoReplies = nextCount,
            todayAutoReplies = nextTodayCount,
            dailyReplyCap = dailyCap,
            todayDateKey = today,
            guardrailWarning = warning,
            lastError = ""
        )
    }

    fun recordAutoReplyError(context: Context, errorMessage: String) {
        val clean = SakhiOutputSanitizer.sanitize(errorMessage, "").trim().take(180)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_ERROR, clean)
            .apply()
        _bridgeStatus.value = _bridgeStatus.value.copy(lastError = clean)
    }

    private fun parseSenderCounts(raw: String?): Map<String, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, obj.optInt(k, 0))
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun saveOwnerUid(context: Context, uid: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_OWNER_UID, uid)
            .commit()
    }

    fun readOwnerUid(context: Context): String {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_OWNER_UID, "")
            .orEmpty()
    }

    fun saveAiProxyUrl(context: Context, url: String) {
        val cleaned = url.trim().trimEnd('/').take(240)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_AI_PROXY_URL, cleaned)
            .commit()
    }

    fun readAiProxyUrl(context: Context): String {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_AI_PROXY_URL, "")
            .orEmpty()
    }

    fun migrateStaleUrlsIfNeeded(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawAi = prefs.getString(KEY_AI_PROXY_URL, "").orEmpty()
        val rawBridge = prefs.getString(KEY_BRIDGE_URL, "").orEmpty()
        val editor = prefs.edit()
        var dirty = false

        if (BotUrlPolicy.shouldMigrateStoredAiProxyUrl(rawAi)) {
            editor.putString(KEY_AI_PROXY_URL, BotUrlPolicy.defaultAiProxyUrl())
            dirty = true
        }
        // Clear any legacy SharedPreferences bridge URL so reinstall/restore cannot resurrect it
        if (rawBridge.isNotBlank()) {
            editor.remove(KEY_BRIDGE_URL)
            dirty = true
        }
        if (dirty) {
            editor.commit()
        }
        val storedInNoBackup = WhatsAppInstallStore.readBridgeUrl(context)
        if (storedInNoBackup.isNotBlank() && !BotUrlPolicy.isBridgeConfigured(storedInNoBackup)) {
            WhatsAppInstallStore.saveBridgeUrl(context, "")
        }
    }

    fun saveBridgeUrl(context: Context, url: String) {
        val validation = BotUrlPolicy.validateBridgeUrlInput(url)
        val normalized = if (validation.isValid) validation.normalizedUrl else ""
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_BRIDGE_URL)
            .commit()
        WhatsAppInstallStore.saveBridgeUrl(context, normalized)
    }

    fun readBridgeUrl(context: Context): String {
        return WhatsAppInstallStore.readBridgeUrl(context)
    }

    fun saveSafetyNoticeAccepted(context: Context, accepted: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SAFETY_NOTICE_ACCEPTED, accepted)
            .commit()
    }

    fun readSafetyNoticeAccepted(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SAFETY_NOTICE_ACCEPTED, false)
    }

    fun hasSentOrderStatusNotice(context: Context, orderId: String, status: String): Boolean {
        if (orderId.isBlank() || status.isBlank()) return false
        val key = "${orderId}_$status"
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SENT_STATUS_NOTICES, null) ?: return false
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).any { arr.optString(it) == key }
        }.getOrDefault(false)
    }

    fun markOrderStatusNoticeSent(context: Context, orderId: String, status: String) {
        if (orderId.isBlank() || status.isBlank()) return
        val key = "${orderId}_$status"
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = runCatching {
            val arr = JSONArray(prefs.getString(KEY_SENT_STATUS_NOTICES, "[]") ?: "[]")
            MutableList(arr.length()) { idx -> arr.optString(idx) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList()).toMutableList()
        if (key !in existing) {
            existing.add(0, key)
        }
        val arr = JSONArray().apply { existing.take(100).forEach { put(it) } }
        prefs.edit().putString(KEY_SENT_STATUS_NOTICES, arr.toString()).commit()
    }

    fun clearAll(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        WhatsAppInstallStore.resetSetup(context, rotateInstallId = true)
        _bridgeStatus.value = WhatsAppBridgeStatus(serviceBound = _bridgeStatus.value.serviceBound)
    }

    fun saveProfile(context: Context, profile: ShopProfile) {
        val json = JSONObject().apply {
            put("shopName", profile.shopName)
            put("whatsappNumber", profile.whatsappNumber)
            put("paymentMethod", profile.paymentMethod)
            put("accountTitle", profile.accountTitle)
            put("accountNumber", profile.accountNumber)
            put("greetingMessage", profile.greetingMessage)
            put("allowedEmojis", profile.allowedEmojis)
            put("botActive", profile.botActive)
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROFILE, json.toString())
            .commit()
    }

    fun readProfile(context: Context): ShopProfile {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PROFILE, null) ?: return ShopProfile()
        return runCatching {
            val json = JSONObject(raw)
            ShopProfile(
                shopName = json.optString("shopName", ""),
                whatsappNumber = json.optString("whatsappNumber", ""),
                paymentMethod = json.optString("paymentMethod", PaymentMethod.EASYPAISA.name),
                accountTitle = json.optString("accountTitle", ""),
                accountNumber = json.optString("accountNumber", ""),
                greetingMessage = json.optString("greetingMessage", ""),
                allowedEmojis = json.optString("allowedEmojis", ""),
                botActive = json.optBoolean("botActive", false)
            )
        }.getOrDefault(ShopProfile())
    }

    fun saveCatalogue(context: Context, products: List<CatalogProduct>) {
        val arr = JSONArray()
        products.forEach { product ->
            arr.put(
                JSONObject().apply {
                    put("id", product.id)
                    put("name", product.name)
                    put("pricePkr", product.pricePkr)
                    put("category", product.category)
                    put("description", product.description)
                    put("available", product.available)
                }
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CATALOGUE, arr.toString())
            .commit()
    }

    fun readCatalogue(context: Context): List<CatalogProduct> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CATALOGUE, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { index ->
                val obj = arr.getJSONObject(index)
                CatalogProduct(
                    id = obj.optString("id", ""),
                    name = obj.optString("name", ""),
                    pricePkr = obj.optLong("pricePkr", 0L),
                    category = obj.optString("category", ""),
                    description = obj.optString("description", ""),
                    available = obj.optBoolean("available", true)
                )
            }
        }.getOrDefault(emptyList())
    }
}
