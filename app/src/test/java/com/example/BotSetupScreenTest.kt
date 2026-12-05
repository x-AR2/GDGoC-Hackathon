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
import com.example.data.ShopProfile
import com.example.ui.screens.BotSetupScreen
import com.example.ui.theme.SakhiSafeTheme
import com.example.viewmodel.DataUiState
import com.example.whatsapp.BridgeHealthState
import com.example.whatsapp.BridgeStatusSnapshot
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BotSetupScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun scrollToTag(tag: String) {
        composeRule.onNodeWithTag("bot_setup_list").performScrollToNode(hasTestTag(tag))
        composeRule.onNodeWithTag(tag).performScrollTo()
    }

    @Test
    fun `scan QR option is available in BotSetupScreen while dev-only controls stay absent`() {
        var scanQrClicked = false
        composeRule.setContent {
            SakhiSafeTheme(darkTheme = false) {
                BotSetupScreen(
                    language = AppLanguage.ENGLISH,
                    shopProfileState = DataUiState.Success(ShopProfile()),
                    catalogueState = DataUiState.Success(emptyList()),
                    bridgeHealthState = BridgeHealthState.Online("sakhisafe-whatsapp-bridge"),
                    bridgeLiveStatus = null,
                    canScanQr = true,
                    onRequestBridgeQr = { scanQrClicked = true },
                    onSaveShopProfile = { _, _, _, _, _, _, _, _ -> },
                    onToggleBotActive = {},
                    onAddProduct = { _, _, _, _ -> },
                    onToggleProductAvailability = { _, _ -> },
                    onDeleteProduct = {},
                    onShowMessage = {}
                )
            }
        }

        scrollToTag("whatsapp_section_card")
        composeRule.onNodeWithTag("whatsapp_bridge_url_input").assertDoesNotExist()
        composeRule.onNodeWithTag("bridge_link_with_code_button").assertDoesNotExist()
        composeRule.onNodeWithTag("bridge_disconnect_button").assertDoesNotExist()
        composeRule.onNodeWithTag("open_live_bot_chat_button").assertDoesNotExist()
        composeRule.onNodeWithTag("ai_proxy_url_input").assertDoesNotExist()

        scrollToTag("bot_connection_status_badge")
        composeRule.onNodeWithTag("bot_connection_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("Bot not connected").assertIsDisplayed()

        scrollToTag("bridge_scan_qr_button")
        composeRule.onNodeWithTag("bridge_scan_qr_button").assertIsDisplayed().performClick()
        assertTrue(scanQrClicked)

        scrollToTag("bridge_live_reply_meter")
        composeRule.onNodeWithTag("bridge_live_reply_meter").assertIsDisplayed()
    }

    @Test
    fun `whatsapp section shows Bot connected status, hides Scan QR once linked, and keeps bot switch and limit meter`() {
        var botToggled = false
        composeRule.setContent {
            SakhiSafeTheme(darkTheme = false) {
                BotSetupScreen(
                    language = AppLanguage.ENGLISH,
                    shopProfileState = DataUiState.Success(
                        ShopProfile(shopName = "Ayesha Boutique", accountNumber = "03001234567", botActive = false)
                    ),
                    catalogueState = DataUiState.Success(emptyList()),
                    bridgeHealthState = BridgeHealthState.Online("sakhisafe-whatsapp-bridge"),
                    bridgeLiveStatus = BridgeStatusSnapshot(
                        state = "connected",
                        connectionState = "connected",
                        phoneMasked = "+92******4567",
                        repliesToday = 4,
                        dailyCap = 35,
                        lastError = "",
                        installMatched = true
                    ),
                    canScanQr = true,
                    onSaveShopProfile = { _, _, _, _, _, _, _, _ -> },
                    onToggleBotActive = { botToggled = true },
                    onAddProduct = { _, _, _, _ -> },
                    onToggleProductAvailability = { _, _ -> },
                    onDeleteProduct = {},
                    onShowMessage = {}
                )
            }
        }

        scrollToTag("bot_connection_status_badge")
        composeRule.onNodeWithText("Bot connected").assertIsDisplayed()
        composeRule.onNodeWithText("+92******4567").assertIsDisplayed()

        composeRule.onNodeWithTag("whatsapp_bridge_url_input").assertDoesNotExist()
        composeRule.onNodeWithTag("bridge_link_with_code_button").assertDoesNotExist()
        composeRule.onNodeWithTag("bridge_scan_qr_button").assertDoesNotExist()
        composeRule.onNodeWithTag("bridge_disconnect_button").assertDoesNotExist()

        scrollToTag("bot_active_switch")
        composeRule.onNodeWithTag("bot_active_switch").performClick()
        assertTrue(botToggled)

        scrollToTag("bridge_live_reply_meter")
        composeRule.onNodeWithTag("bridge_live_reply_meter").assertIsDisplayed()
        composeRule.onNodeWithText("4 / 35").performScrollTo().assertIsDisplayed()
    }
}
