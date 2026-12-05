package com.example.payment.capture

import android.content.Context
import android.os.Build
import android.os.PowerManager

enum class PermissionType {
    NOTIFICATION_LISTENER,
    SMS,
    POST_NOTIFICATIONS,
    BATTERY_OPTIMIZATION
}

data class PermissionSnapshot(
    val notificationListenerEnabled: Boolean,
    val smsGranted: Boolean,
    val postNotificationsGranted: Boolean,
    val batteryOptimizationIgnored: Boolean
)

data class RestrictedSettingsGuide(
    val titleEn: String,
    val titleUrdu: String,
    val stepsEn: String,
    val stepsUrdu: String
)

enum class DeniedAction {
    SHOW_SYSTEM_PROMPT,
    OPEN_APP_SETTINGS,
    OPEN_RESTRICTED_SETTINGS_GUIDE
}

object PermissionHelper {

    fun isSamsungOneUiDevice(manufacturer: String = Build.MANUFACTURER, brand: String = Build.BRAND): Boolean {
        val m = manufacturer.lowercase()
        val b = brand.lowercase()
        return m.contains("samsung") || b.contains("samsung")
    }

    fun isSideloadedApp(context: Context): Boolean {
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstallerPackageName(context.packageName)
            }
        }.getOrNull()
        return installer != "com.android.vending"
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    fun needsRestrictedSettingsStep(
        sdkInt: Int,
        isSideloaded: Boolean,
        isSamsungDevice: Boolean
    ): Boolean {
        return sdkInt >= 33 && (isSideloaded || isSamsungDevice)
    }

    fun buildRestrictedSettingsGuide(isSamsungDevice: Boolean): RestrictedSettingsGuide {
        val samsungNoteEn = if (isSamsungDevice) {
            "\n4. On Samsung One UI, if the option stays greyed out, open Phone Settings > Security and privacy > Auto Blocker and turn it off briefly while enabling access."
        } else {
            ""
        }
        val samsungNoteUrdu = if (isSamsungDevice) {
            "\n4. Samsung One UI par agar option band rahe toh Phone Settings > Security and privacy > Auto Blocker ko thoray waqt ke liye OFF karein."
        } else {
            ""
        }
        return RestrictedSettingsGuide(
            titleEn = "Allow Restricted Settings first",
            titleUrdu = "Pehle Restricted Settings Allow Karein",
            stepsEn = "Android 13+ locks Notification Access for directly installed APKs until unlocked:\n" +
                "1. Tap Open App Info below.\n" +
                "2. Tap the three-dot menu at the top right > Allow restricted settings.\n" +
                "3. Return and tap Open Notification Access to switch Seller Shield ON." + samsungNoteEn,
            stepsUrdu = "Android 13+ par direct install APK ke liye Notification Access pehle unlock karna hota hai:\n" +
                "1. Neeche Open App Info dabayein.\n" +
                "2. Upar daayein taraf three-dot menu > Allow restricted settings dabayein.\n" +
                "3. Wapas aa kar Open Notification Access dabayein aur Seller Shield ON karein." + samsungNoteUrdu
        )
    }

    fun shouldOfferOpenSettingsAfterDenial(
        permissionGranted: Boolean,
        denialCount: Int,
        shouldShowRationale: Boolean,
        hasRequestedBefore: Boolean
    ): Boolean {
        if (permissionGranted) return false
        if (hasRequestedBefore && !shouldShowRationale) return true
        if (denialCount >= 1 && !shouldShowRationale) return true
        return denialCount >= 2
    }

    fun evaluateNextDeniedAction(
        type: PermissionType,
        snapshot: PermissionSnapshot,
        sdkInt: Int,
        isSideloaded: Boolean,
        isSamsungDevice: Boolean,
        denialCount: Int,
        shouldShowRationale: Boolean,
        hasRequestedBefore: Boolean
    ): DeniedAction {
        return when (type) {
            PermissionType.NOTIFICATION_LISTENER -> {
                if (!snapshot.notificationListenerEnabled &&
                    needsRestrictedSettingsStep(sdkInt, isSideloaded, isSamsungDevice)
                ) {
                    DeniedAction.OPEN_RESTRICTED_SETTINGS_GUIDE
                } else {
                    DeniedAction.OPEN_APP_SETTINGS
                }
            }
            PermissionType.BATTERY_OPTIMIZATION -> DeniedAction.OPEN_APP_SETTINGS
            PermissionType.SMS -> {
                if (shouldOfferOpenSettingsAfterDenial(
                        permissionGranted = snapshot.smsGranted,
                        denialCount = denialCount,
                        shouldShowRationale = shouldShowRationale,
                        hasRequestedBefore = hasRequestedBefore
                    )
                ) {
                    DeniedAction.OPEN_APP_SETTINGS
                } else {
                    DeniedAction.SHOW_SYSTEM_PROMPT
                }
            }
            PermissionType.POST_NOTIFICATIONS -> {
                if (shouldOfferOpenSettingsAfterDenial(
                        permissionGranted = snapshot.postNotificationsGranted,
                        denialCount = denialCount,
                        shouldShowRationale = shouldShowRationale,
                        hasRequestedBefore = hasRequestedBefore
                    )
                ) {
                    DeniedAction.OPEN_APP_SETTINGS
                } else {
                    DeniedAction.SHOW_SYSTEM_PROMPT
                }
            }
        }
    }
}
