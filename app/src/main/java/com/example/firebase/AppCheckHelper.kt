package com.example.firebase

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

/**
 * Ensures [FirebaseApp] is initialized even when [FirebaseApp.initializeApp] cannot locate
 * `google_app_id` via non-transitive R-class lookups (for example in Robolectric unit tests).
 */
fun ensureFirebaseInitialized(context: Context): Boolean {
    if (FirebaseApp.getApps(context).isNotEmpty()) return true
    runCatching { FirebaseApp.initializeApp(context) }
    if (FirebaseApp.getApps(context).isNotEmpty()) return true

    fun readStringRes(name: String): String? {
        val resId = context.resources.getIdentifier(name, "string", context.packageName)
        if (resId == 0) return null
        return runCatching { context.getString(resId) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    val appId = readStringRes("google_app_id") ?: return false
    val apiKey = readStringRes("google_api_key") ?: return false
    val optionsBuilder = FirebaseOptions.Builder()
        .setApplicationId(appId)
        .setApiKey(apiKey)
    readStringRes("project_id")?.let { optionsBuilder.setProjectId(it) }
    readStringRes("gcm_defaultSenderId")?.let { optionsBuilder.setGcmSenderId(it) }
    readStringRes("google_storage_bucket")?.let { optionsBuilder.setStorageBucket(it) }

    return runCatching {
        FirebaseApp.initializeApp(context, optionsBuilder.build())
        FirebaseApp.getApps(context).isNotEmpty()
    }.getOrDefault(false)
}
