package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.data.AppLanguage
import com.example.data.BridgeLogEvent
import com.example.ui.components.DevPasscodeDialog
import com.example.ui.screens.DeveloperScreen
import com.example.ui.theme.SakhiSafeTheme
import com.example.viewmodel.AiTestUiState
import com.example.viewmodel.DataUiState
import com.example.whatsapp.BridgeHealthState
import com.example.whatsapp.BridgeStatusSnapshot
import com.example.whatsapp.BridgeTestReplyResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeveloperScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun scrollToTag(tag: String) {
        composeRule.onNodeWithTag("developer_screen_list").performScrollToNode(hasTestTag(tag))
        composeRule.onNodeWithTag(tag).performScrollTo()
    }

    @Test
    fun `dev screen renders bridge controls, telemetry, test reply, and live logs`() {
        var connectClicked = false
        var disconnectClicked = false
        var resetClicked = false
        var clearedLogs = false
        var sentPhone = ""

        val sampleLogs = listOf(
            BridgeLogEvent(
                id = "e1",
                ts = 1700000100000L,
                level = "info",
                step = "upsert_received",
                message = "Incoming message preview=\"Assalam\"",
                jid = "***4567"
            ),
            BridgeLogEvent(
                id = "e2",
                ts = 1700000102000L,
                level = "info",
                step = "reply_sent",
                message = "Reply sent to ***4567",
                jid = "***4567"
            )
        )

        composeRule.setContent {
            SakhiSafeTheme(darkTheme = true) {
                DeveloperScreen(
                    language = AppLanguage.ENGLISH,
                    aiProxyUrl = "https://worker.example.com",
                    aiTestState = AiTestUiState.Idle,
                    bridgeUrl = "https://bridge.example.com",
                    bridgeHealthState = BridgeHealthState.Online("sakhisafe-whatsapp-bridge"),
                    bridgeLiveStatus = BridgeStatusSnapshot(
                        state = "connected",
                        connectionState = "connected",
                        lastStatusCode = 200,
                        activeSessions = 1,
                        lastIncomingAtMs = 1700000100000L,
                        lastReplyAtMs = 1700000102000L,
                        botActive = true,
                        phoneMasked = "+92******4567",
                        repliesToday = 2,
                        dailyCap = 35,
                        lastError = ""
                    ),
                    bridgeLogsState = DataUiState.Success(sampleLogs),
                    bridgeTestReplyResult = BridgeTestReplyResult(
                        ok = true,
                        targetJidMasked = "***4567",
                        messageEn = "Test reply sent to ***4567.",
                        messageUrdu = "Test reply ***4567 par bhej diya gaya."
                    ),
                    profileBotActive = true,
                    onTestAiConnection = {},
                    onSaveAiProxyUrl = {},
                    onResetAiProxyUrl = {},
                    onSaveBridgeUrl = {},
                    onClearBridgeUrl = {},
                    onCheckBridgeHealth = {},
                    onConnectBridge = { connectClicked = true },
                    onDisconnectBridge = { disconnectClicked = true },
                    onResetBridgeSession = { resetClicked = true },
                    onSendTestReply = { sentPhone = it },
                    onClearBridgeLogs = { clearedLogs = true }
                )
            }
        }

        scrollToTag("dev_bridge_connect_button")
        composeRule.onNodeWithTag("dev_bridge_connect_button").assertIsEnabled().performClick()
        assertTrue(connectClicked)

        scrollToTag("bridge_disconnect_button")
        composeRule.onNodeWithTag("bridge_disconnect_button").assertIsEnabled().performClick()
        assertTrue(disconnectClicked)

        scrollToTag("dev_bridge_reset_button")
        composeRule.onNodeWithTag("dev_bridge_reset_button").assertIsEnabled().performClick()
        assertTrue(resetClicked)

        scrollToTag("dev_bridge_telemetry_card")
        composeRule.onNodeWithText("connected (code 200)").assertIsDisplayed()
        composeRule.onNodeWithText("true").assertIsDisplayed()

        scrollToTag("dev_test_reply_phone_input")
        composeRule.onNodeWithTag("dev_test_reply_phone_input").performTextInput("923001234567")
        scrollToTag("dev_send_test_reply_button")
        composeRule.onNodeWithTag("dev_send_test_reply_button").performClick()
        assertEquals("923001234567", sentPhone)

        scrollToTag("dev_bridge_logs_card")
        composeRule.onNodeWithText("2 / 200").assertIsDisplayed()
        scrollToTag("dev_copy_logs_button")
        composeRule.onNodeWithTag("dev_copy_logs_button").assertIsEnabled()
        scrollToTag("dev_clear_logs_button")
        composeRule.onNodeWithTag("dev_clear_logs_button").performClick()
        composeRule.waitForIdle()
        assertTrue(clearedLogs)
    }

    @Test
    fun `bridge not configured shows info card in DeveloperScreen`() {
        composeRule.setContent {
            SakhiSafeTheme(darkTheme = true) {
                DeveloperScreen(
                    language = AppLanguage.ENGLISH,
                    aiProxyUrl = "https://worker.example.com",
                    aiTestState = AiTestUiState.Idle,
                    bridgeUrl = "",
                    bridgeHealthState = BridgeHealthState.NotConfigured,
                    onTestAiConnection = {},
                    onSaveAiProxyUrl = {},
                    onResetAiProxyUrl = {},
                    onSaveBridgeUrl = {},
                    onClearBridgeUrl = {},
                    onCheckBridgeHealth = {}
                )
            }
        }

        scrollToTag("bridge_not_configured_card")
        composeRule.onNodeWithTag("bridge_not_configured_card").assertIsDisplayed()
    }

    @Test
    fun `dev screen shows active URL, updatedAt, and Use automatic URL clears manual override`() {
        var usedAutomatic = false
        composeRule.setContent {
            SakhiSafeTheme(darkTheme = true) {
                DeveloperScreen(
                    language = AppLanguage.ENGLISH,
                    aiProxyUrl = "https://worker.example.com",
                    aiTestState = AiTestUiState.Idle,
                    bridgeUrl = "https://manual-override.trycloudflare.com",
                    bridgeHealthState = BridgeHealthState.Online("sakhisafe-whatsapp-bridge"),
                    bridgeConfig = com.example.data.BridgeConfig(
                        id = "current",
                        url = "https://auto-live.trycloudflare.com",
                        updatedAt = com.google.firebase.Timestamp(1700000100L, 0)
                    ),
                    isManualBridgeUrlOverride = true,
                    onTestAiConnection = {},
                    onSaveAiProxyUrl = {},
                    onResetAiProxyUrl = {},
                    onSaveBridgeUrl = {},
                    onClearBridgeUrl = {},
                    onUseAutomaticBridgeUrl = { usedAutomatic = true },
                    onCheckBridgeHealth = {}
                )
            }
        }

        scrollToTag("dev_active_bridge_url_box")
        composeRule.onNodeWithTag("dev_bridge_url_source_text").assertIsDisplayed()
        composeRule.onNodeWithTag("dev_active_bridge_url_text").assertIsDisplayed()
        composeRule.onNodeWithTag("dev_bridge_config_updated_text").assertIsDisplayed()
        scrollToTag("dev_use_automatic_url_button")
        composeRule.onNodeWithTag("dev_use_automatic_url_button").assertIsEnabled().performClick()
        assertTrue(usedAutomatic)
    }

    @Test
    fun `dev passcode dialog unlocks only on secret code Ghost and dev whitelist card manages numbers`() {
        var unlocked = false
        composeRule.setContent {
            SakhiSafeTheme(darkTheme = true) {
                DevPasscodeDialog(
                    language = AppLanguage.ENGLISH,
                    onUnlockSuccess = { unlocked = true },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("dev_passcode_input").performTextInput("wrong")
        composeRule.onNodeWithTag("dev_passcode_submit_button").performClick()
        composeRule.onNodeWithTag("dev_passcode_error_text").assertIsDisplayed()
        assertTrue(!unlocked)

        // Reset rule by testing DeveloperScreen whitelist card + exact passcode unlock behavior separately below
    }

    @Test
    fun `dev passcode dialog unlocks with Ghost and whitelist card adds and removes numbers`() {
        var unlockedState = false
        var addedNumber = ""
        var removedNumber = ""
        composeRule.setContent {
            var unlocked by remember { mutableStateOf(false) }
            SakhiSafeTheme(darkTheme = true) {
                if (!unlocked) {
                    DevPasscodeDialog(
                        language = AppLanguage.ENGLISH,
                        onUnlockSuccess = {
                            unlocked = true
                            unlockedState = true
                        },
                        onDismiss = {}
                    )
                } else {
                    DeveloperScreen(
                        language = AppLanguage.ENGLISH,
                        aiProxyUrl = "https://worker.example.com",
                        aiTestState = AiTestUiState.Idle,
                        bridgeUrl = "https://bridge.example.com",
                        bridgeHealthState = BridgeHealthState.Online("sakhisafe-whatsapp-bridge"),
                        whitelistedNumbers = listOf("923001234567@s.whatsapp.net"),
                        onTestAiConnection = {},
                        onSaveAiProxyUrl = {},
                        onResetAiProxyUrl = {},
                        onSaveBridgeUrl = {},
                        onClearBridgeUrl = {},
                        onCheckBridgeHealth = {},
                        onAddWhitelistedNumber = { addedNumber = it },
                        onRemoveWhitelistedNumber = { removedNumber = it }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("dev_passcode_input").performTextInput("Ghost")
        composeRule.onNodeWithTag("dev_passcode_submit_button").performClick()
        composeRule.waitForIdle()
        assertTrue(unlockedState)

        scrollToTag("dev_whitelist_card")
        scrollToTag("dev_whitelist_item_0")
        composeRule.onNodeWithTag("dev_whitelist_item_0").assertIsDisplayed()
        scrollToTag("dev_whitelist_phone_input")
        composeRule.onNodeWithTag("dev_whitelist_phone_input").performTextInput("03219876543")
        composeRule.waitForIdle()
        scrollToTag("dev_whitelist_add_button")
        composeRule.onNodeWithTag("dev_whitelist_add_button").performClick()
        composeRule.waitForIdle()
        assertEquals("03219876543", addedNumber)

        scrollToTag("dev_whitelist_remove_0")
        composeRule.onNodeWithTag("dev_whitelist_remove_0").performClick()
        composeRule.waitForIdle()
        assertEquals("923001234567@s.whatsapp.net", removedNumber)
    }

    @Test
    fun `dev screen behavior card updates custom instructions and daily cap`() {
        var savedBehavior: com.example.whatsapp.BridgeBehaviorConfig? = null
        composeRule.setContent {
            SakhiSafeTheme(darkTheme = true) {
                DeveloperScreen(
                    language = AppLanguage.ENGLISH,
                    aiProxyUrl = "https://worker.example.com",
                    aiTestState = AiTestUiState.Idle,
                    bridgeUrl = "https://bridge.example.com",
                    bridgeHealthState = BridgeHealthState.Online("sakhisafe-whatsapp-bridge"),
                    onTestAiConnection = {},
                    onSaveAiProxyUrl = {},
                    onResetAiProxyUrl = {},
                    onSaveBridgeUrl = {},
                    onClearBridgeUrl = {},
                    onCheckBridgeHealth = {},
                    onUpdateBotBehavior = { savedBehavior = it }
                )
            }
        }

        scrollToTag("dev_behavior_card")
        scrollToTag("dev_behavior_instructions_input")
        composeRule.onNodeWithTag("dev_behavior_instructions_input").performTextInput("Free delivery over 5000")
        composeRule.waitForIdle()
        scrollToTag("dev_save_behavior_button")
        composeRule.onNodeWithTag("dev_save_behavior_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Free delivery over 5000", savedBehavior?.botInstructions)
    }

    @Test
    fun `dev screen Safepay gateway card hides AI chain and saves Safepay mode without asking for keys`() {
        var savedPubKey: String? = "unchanged"
        var savedEnv = ""
        composeRule.setContent {
            SakhiSafeTheme(darkTheme = true) {
                DeveloperScreen(
                    language = AppLanguage.ENGLISH,
                    aiProxyUrl = "https://worker.example.com",
                    aiTestState = AiTestUiState.Idle,
                    bridgeUrl = "https://bridge.example.com",
                    bridgeHealthState = BridgeHealthState.Online("sakhisafe-whatsapp-bridge"),
                    paymentConfigStatus = com.example.whatsapp.BridgePaymentConfigStatus(
                        activeMode = "safepay_sandbox",
                        safepayEnv = "sandbox",
                        demoEnabled = true,
                        hasSafepayPublicKey = true,
                        safepayPublicKeyMasked = "sec_62...8bdb",
                        aiProviders = listOf("openrouter", "gemini")
                    ),
                    onTestAiConnection = {},
                    onSaveAiProxyUrl = {},
                    onResetAiProxyUrl = {},
                    onSaveBridgeUrl = {},
                    onClearBridgeUrl = {},
                    onCheckBridgeHealth = {},
                    onSavePaymentConfig = { pub, _, _, env, _ ->
                        savedPubKey = pub
                        savedEnv = env
                    }
                )
            }
        }

        scrollToTag("dev_safepay_config_card")
        composeRule.onNodeWithText("sec_62...8bdb").assertIsDisplayed()
        composeRule.onNodeWithText("Active AI chain").assertDoesNotExist()
        composeRule.onNodeWithTag("dev_safepay_public_key_input").assertDoesNotExist()
        scrollToTag("dev_save_safepay_button")
        composeRule.onNodeWithTag("dev_save_safepay_button").performClick()
        composeRule.waitForIdle()
        assertEquals(null, savedPubKey)
        assertEquals("sandbox", savedEnv)
    }
}

