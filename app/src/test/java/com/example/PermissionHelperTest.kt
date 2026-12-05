package com.example

import com.example.payment.capture.DeniedAction
import com.example.payment.capture.PermissionHelper
import com.example.payment.capture.PermissionSnapshot
import com.example.payment.capture.PermissionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionHelperTest {

    @Test
    fun `isSamsungOneUiDevice detects samsung manufacturer or brand`() {
        assertTrue(PermissionHelper.isSamsungOneUiDevice(manufacturer = "samsung", brand = "samsung"))
        assertTrue(PermissionHelper.isSamsungOneUiDevice(manufacturer = "Samsung", brand = "Galaxy"))
        assertFalse(PermissionHelper.isSamsungOneUiDevice(manufacturer = "Google", brand = "google"))
        assertFalse(PermissionHelper.isSamsungOneUiDevice(manufacturer = "Xiaomi", brand = "Redmi"))
    }

    @Test
    fun `needsRestrictedSettingsStep triggers on Android 13 plus for sideloaded or Samsung devices`() {
        assertTrue(PermissionHelper.needsRestrictedSettingsStep(sdkInt = 33, isSideloaded = true, isSamsungDevice = false))
        assertTrue(PermissionHelper.needsRestrictedSettingsStep(sdkInt = 34, isSideloaded = false, isSamsungDevice = true))
        assertFalse(PermissionHelper.needsRestrictedSettingsStep(sdkInt = 32, isSideloaded = true, isSamsungDevice = true))
        assertFalse(PermissionHelper.needsRestrictedSettingsStep(sdkInt = 34, isSideloaded = false, isSamsungDevice = false))
    }

    @Test
    fun `buildRestrictedSettingsGuide contains bilingual Allow restricted settings and Auto Blocker guidance`() {
        val samsungGuide = PermissionHelper.buildRestrictedSettingsGuide(isSamsungDevice = true)
        assertTrue(samsungGuide.stepsEn.contains("Allow restricted settings"))
        assertTrue(samsungGuide.stepsEn.contains("Auto Blocker"))
        assertTrue(samsungGuide.stepsUrdu.contains("Allow restricted settings"))
        assertTrue(samsungGuide.stepsUrdu.contains("Auto Blocker"))
        assertFalse(samsungGuide.stepsEn.contains("\u2014"))
        assertFalse(samsungGuide.stepsUrdu.contains("\u2014"))
    }

    @Test
    fun `shouldOfferOpenSettingsAfterDenial detects permanent denial and repeated denials`() {
        assertFalse(
            PermissionHelper.shouldOfferOpenSettingsAfterDenial(
                permissionGranted = true,
                denialCount = 3,
                shouldShowRationale = false,
                hasRequestedBefore = true
            )
        )
        assertFalse(
            PermissionHelper.shouldOfferOpenSettingsAfterDenial(
                permissionGranted = false,
                denialCount = 1,
                shouldShowRationale = true,
                hasRequestedBefore = true
            )
        )
        assertTrue(
            PermissionHelper.shouldOfferOpenSettingsAfterDenial(
                permissionGranted = false,
                denialCount = 1,
                shouldShowRationale = false,
                hasRequestedBefore = true
            )
        )
        assertTrue(
            PermissionHelper.shouldOfferOpenSettingsAfterDenial(
                permissionGranted = false,
                denialCount = 2,
                shouldShowRationale = true,
                hasRequestedBefore = true
            )
        )
    }

    @Test
    fun `evaluateNextDeniedAction routes notification listener and permanently denied SMS accurately`() {
        val snapshot = PermissionSnapshot(
            notificationListenerEnabled = false,
            smsGranted = false,
            postNotificationsGranted = false,
            batteryOptimizationIgnored = false
        )
        assertEquals(
            DeniedAction.OPEN_RESTRICTED_SETTINGS_GUIDE,
            PermissionHelper.evaluateNextDeniedAction(
                type = PermissionType.NOTIFICATION_LISTENER,
                snapshot = snapshot,
                sdkInt = 34,
                isSideloaded = true,
                isSamsungDevice = true,
                denialCount = 0,
                shouldShowRationale = false,
                hasRequestedBefore = false
            )
        )
        assertEquals(
            DeniedAction.OPEN_APP_SETTINGS,
            PermissionHelper.evaluateNextDeniedAction(
                type = PermissionType.SMS,
                snapshot = snapshot,
                sdkInt = 34,
                isSideloaded = true,
                isSamsungDevice = true,
                denialCount = 1,
                shouldShowRationale = false,
                hasRequestedBefore = true
            )
        )
        assertEquals(
            DeniedAction.SHOW_SYSTEM_PROMPT,
            PermissionHelper.evaluateNextDeniedAction(
                type = PermissionType.SMS,
                snapshot = snapshot,
                sdkInt = 34,
                isSideloaded = true,
                isSamsungDevice = true,
                denialCount = 0,
                shouldShowRationale = true,
                hasRequestedBefore = false
            )
        )
    }
}
