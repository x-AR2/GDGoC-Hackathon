package com.example

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.data.CustomerOrder
import com.example.data.FlaggedBuyer
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.ScamReason
import com.example.data.ShopProfile
import com.example.payment.capture.PaymentWatcherSettings
import com.example.payment.capture.WalletNotificationListenerService
import com.example.payment.matcher.MatchEvaluation
import com.example.payment.matcher.MatchOutcomeType
import com.example.ui.screens.PaymentsScreen
import com.example.ui.theme.SakhiSafeTheme
import com.example.viewmodel.DataUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PaymentsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `permission button shows when permissions missing and hides when all granted`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", "")

        composeRule.setContent {
            SakhiSafeTheme {
                PaymentsScreen(
                    language = AppLanguage.ENGLISH,
                    shopProfile = ShopProfile(),
                    ordersState = DataUiState.Success(emptyList()),
                    evidenceState = DataUiState.Success(emptyList()),
                    watcherSettings = PaymentWatcherSettings(),
                    isScanningSms = false,
                    evaluateMatch = { MatchEvaluation(MatchOutcomeType.NO_MATCH, emptyList()) },
                    onPullRefreshScan = {},
                    onTogglePause = {},
                    onOpenEvidenceConfirm = {},
                    onOpenVerifyPayment = {},
                    onCreateManualOrder = { _, _, _, _, _ -> },
                    onRecordOrderPayment = { _, _ -> },
                    onDeleteOrder = {},
                    onMarkOrderDisputed = {},
                    onDismissFakeAlert = {},
                    onOpenKeepRunning = {},
                    onOpenPermissionsPrivacy = {},
                    onOpenDetectorSettings = {},
                    onShowMessage = {}
                )
            }
        }

        composeRule.onNodeWithTag("payments_list")
            .performScrollToNode(hasTestTag("open_permissions_button"))
        composeRule.onNodeWithTag("open_permissions_button").assertIsDisplayed()
        composeRule.onNodeWithTag("payments_list")
            .performScrollToNode(hasTestTag("payments_tab_orders"))
        composeRule.onNodeWithTag("payments_tab_orders").performClick()
        composeRule.onNodeWithTag("payments_list")
            .performScrollToNode(hasTestTag("new_manual_order_button"))
        composeRule.onNodeWithTag("new_manual_order_button").assertIsDisplayed()
    }

    @Test
    fun `permission button is removed once listener, sms, and notification permissions are granted`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val flat = ComponentName(app, WalletNotificationListenerService::class.java).flattenToString()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", flat)
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.POST_NOTIFICATIONS
        )

        composeRule.setContent {
            SakhiSafeTheme {
                PaymentsScreen(
                    language = AppLanguage.ENGLISH,
                    shopProfile = ShopProfile(),
                    ordersState = DataUiState.Success(listOf(CustomerOrder(id = "ord1", customerName = "Ayesha", totalAmount = 2000L))),
                    evidenceState = DataUiState.Success(emptyList()),
                    watcherSettings = PaymentWatcherSettings(serviceBound = true),
                    isScanningSms = false,
                    evaluateMatch = { MatchEvaluation(MatchOutcomeType.NO_MATCH, emptyList()) },
                    onPullRefreshScan = {},
                    onTogglePause = {},
                    onOpenEvidenceConfirm = {},
                    onOpenVerifyPayment = {},
                    onCreateManualOrder = { _, _, _, _, _ -> },
                    onRecordOrderPayment = { _, _ -> },
                    onDeleteOrder = {},
                    onMarkOrderDisputed = {},
                    onDismissFakeAlert = {},
                    onOpenKeepRunning = {},
                    onOpenPermissionsPrivacy = {},
                    onOpenDetectorSettings = {},
                    onShowMessage = {}
                )
            }
        }

        composeRule.onNodeWithTag("open_permissions_button").assertDoesNotExist()
        composeRule.onNodeWithTag("payments_list")
            .performScrollToNode(hasTestTag("open_keep_running_button"))
        composeRule.onNodeWithTag("open_keep_running_button").assertIsDisplayed()
        composeRule.onNodeWithTag("payments_list")
            .performScrollToNode(hasTestTag("open_detector_settings_button"))
        composeRule.onNodeWithTag("open_detector_settings_button").assertIsDisplayed()
    }

    @Test
    fun `red-flagged order and flagged buyer display Unflag buttons in orders tab`() {
        var unflaggedOrderId = ""
        var unflaggedBuyerId = ""
        val redOrder = CustomerOrder(
            id = "ord_flag",
            orderRef = "ORD-FLAG",
            customerName = "Bilal",
            totalAmount = 2500L,
            status = OrderStatus.DISPUTED.name,
            trustLevel = OrderTrustLevel.RED_FLAG.name
        )
        val flagged = listOf(
            FlaggedBuyer(
                id = "flag1",
                buyerName = "Bilal Scammer",
                phoneNumber = "03005556677",
                reason = ScamReason.FAKE_SMS.name
            )
        )
        composeRule.setContent {
            SakhiSafeTheme {
                PaymentsScreen(
                    language = AppLanguage.ENGLISH,
                    shopProfile = ShopProfile(),
                    ordersState = DataUiState.Success(listOf(redOrder)),
                    evidenceState = DataUiState.Success(emptyList()),
                    watcherSettings = PaymentWatcherSettings(serviceBound = true),
                    isScanningSms = false,
                    evaluateMatch = { MatchEvaluation(MatchOutcomeType.NO_MATCH, emptyList()) },
                    onPullRefreshScan = {},
                    onTogglePause = {},
                    onOpenEvidenceConfirm = {},
                    onOpenVerifyPayment = {},
                    onCreateManualOrder = { _, _, _, _, _ -> },
                    onRecordOrderPayment = { _, _ -> },
                    onDeleteOrder = {},
                    onMarkOrderDisputed = {},
                    onDismissFakeAlert = {},
                    onOpenKeepRunning = {},
                    onOpenPermissionsPrivacy = {},
                    onOpenDetectorSettings = {},
                    onShowMessage = {},
                    flaggedBuyers = flagged,
                    onUnflagBuyer = { unflaggedBuyerId = it },
                    onUnflagOrder = { unflaggedOrderId = it.id }
                )
            }
        }

        composeRule.onNodeWithTag("payments_list")
            .performScrollToNode(hasTestTag("payments_tab_orders"))
        composeRule.onNodeWithTag("payments_tab_orders").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("payments_list")
            .performScrollToNode(hasTestTag("order_unflag_button_ord_flag"))
        composeRule.onNodeWithTag("order_unflag_button_ord_flag").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("ord_flag", unflaggedOrderId)

        composeRule.onNodeWithTag("payments_list")
            .performScrollToNode(hasTestTag("payments_unflag_buyer_button_flag1"))
        composeRule.onNodeWithTag("payments_unflag_buyer_button_flag1").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("flag1", unflaggedBuyerId)
    }
}
