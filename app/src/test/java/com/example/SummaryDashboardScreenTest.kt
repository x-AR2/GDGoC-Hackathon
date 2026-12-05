package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.data.AppLanguage
import com.example.data.CustomerOrder
import com.example.data.FlaggedBuyer
import com.example.data.OrderSource
import com.example.data.OrderStatus
import com.example.data.PaymentCheck
import com.example.data.PaymentVerdict
import com.example.data.ScamReason
import com.example.data.ShopProfile
import com.example.ui.screens.SummaryDashboardScreen
import com.example.ui.theme.SakhiSafeTheme
import com.example.viewmodel.DataUiState
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SummaryDashboardScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `dashboard removes test bot, custom qr, and 100 percent tags and shows analytics graphs`() {
        val sampleOrders = listOf(
            CustomerOrder(
                id = "o1",
                orderRef = "ORD-101",
                customerName = "Ayesha",
                itemNote = "Festive Kurti",
                totalAmount = 3000L,
                paidAmount = 3000L,
                status = OrderStatus.PAID.name,
                source = OrderSource.WHATSAPP_BOT.name,
                createdAt = Timestamp.now()
            )
        )
        val sampleChecks = listOf(
            PaymentCheck(
                id = "c1",
                verdict = PaymentVerdict.SAFE.name,
                expectedAmount = 3000L,
                detectedAmount = 3000L
            )
        )
        composeRule.setContent {
            SakhiSafeTheme {
                SummaryDashboardScreen(
                    language = AppLanguage.ENGLISH,
                    userEmail = "seller@example.com",
                    shopProfileState = DataUiState.Success(ShopProfile(shopName = "Zoya Studio", botActive = true)),
                    ordersState = DataUiState.Success(sampleOrders),
                    checksState = DataUiState.Success(sampleChecks),
                    flaggedState = DataUiState.Success(emptyList()),
                    onOpenVerifyPayment = {},
                    onOpenBotSetup = {},
                    onDeleteCheck = {},
                    onFlagBuyer = { _, _, _, _ -> },
                    onDeleteFlaggedBuyer = {},
                    onSignOutClick = {}
                )
            }
        }

        composeRule.onNodeWithTag("quick_test_bot_button").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_custom_amount_button").assertDoesNotExist()
        composeRule.onNodeWithText("100% Free").assertDoesNotExist()
        composeRule.onNodeWithText("100%").assertDoesNotExist()

        composeRule.onNodeWithTag("summary_dashboard_list")
            .performScrollToNode(hasTestTag("quick_verify_payment_button"))
        composeRule.onNodeWithTag("quick_verify_payment_button").assertIsDisplayed()
        composeRule.onNodeWithTag("summary_dashboard_list")
            .performScrollToNode(hasTestTag("summary_chip_stats"))
        composeRule.onNodeWithTag("summary_chip_stats").assertIsDisplayed()
        composeRule.onNodeWithTag("summary_dashboard_list")
            .performScrollToNode(hasTestTag("dashboard_analytics_section"))
        composeRule.onNodeWithTag("dashboard_analytics_section").assertExists()
        composeRule.onNodeWithTag("analytics_7day_chart_card")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `flagged buyer card displays Unflag button and unflags buyer on click`() {
        var unflaggedBuyerId = ""
        val flagged = listOf(
            FlaggedBuyer(
                id = "f1",
                buyerName = "Tariq Fake",
                phoneNumber = "03001112233",
                reason = ScamReason.FAKE_RECEIPT.name,
                notes = "Sent edited receipt"
            )
        )
        composeRule.setContent {
            SakhiSafeTheme {
                SummaryDashboardScreen(
                    language = AppLanguage.ENGLISH,
                    userEmail = "seller@example.com",
                    shopProfileState = DataUiState.Success(ShopProfile(shopName = "Zoya Studio", botActive = true)),
                    ordersState = DataUiState.Success(emptyList()),
                    checksState = DataUiState.Success(emptyList()),
                    flaggedState = DataUiState.Success(flagged),
                    onOpenVerifyPayment = {},
                    onOpenBotSetup = {},
                    onDeleteCheck = {},
                    onFlagBuyer = { _, _, _, _ -> },
                    onDeleteFlaggedBuyer = { unflaggedBuyerId = it },
                    onSignOutClick = {}
                )
            }
        }

        composeRule.onNodeWithTag("summary_dashboard_list")
            .performScrollToNode(hasTestTag("summary_chip_shield"))
        composeRule.onNodeWithTag("summary_chip_shield").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("summary_dashboard_list")
            .performScrollToNode(hasTestTag("unflag_buyer_button_f1"))
        composeRule.onNodeWithTag("unflag_buyer_button_f1").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals("f1", unflaggedBuyerId)
    }
}
