package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.BuildConfig
import com.example.data.AppLanguage
import com.example.data.BridgeConfig
import com.example.data.BridgeLogEvent
import com.example.ui.components.WhatsAppPairingResultBox
import com.example.ui.components.boutiqueAtmosphere
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldBorder
import com.example.ui.theme.SafeEmeraldContainer
import com.example.ui.theme.WarningAmber
import com.example.util.bi
import com.example.viewmodel.AiTestUiState
import com.example.viewmodel.DataUiState
import com.example.whatsapp.BotUrlPolicy
import com.example.whatsapp.BridgeBehaviorConfig
import com.example.whatsapp.BridgeHealthState
import com.example.whatsapp.BridgePairingResult
import com.example.whatsapp.BridgePaymentConfigStatus
import com.example.whatsapp.BridgeStatusSnapshot
import com.example.whatsapp.BridgeTestReplyResult
import androidx.compose.material3.Switch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DeveloperScreen(
    language: AppLanguage,
    aiProxyUrl: String,
    aiTestState: AiTestUiState,
    bridgeUrl: String,
    bridgeHealthState: BridgeHealthState,
    bridgeConfig: BridgeConfig = BridgeConfig(),
    isManualBridgeUrlOverride: Boolean = false,
    bridgeLiveStatus: BridgeStatusSnapshot? = null,
    bridgePairingBusy: Boolean = false,
    bridgePairingResult: BridgePairingResult? = null,
    bridgeLogsState: DataUiState<List<BridgeLogEvent>> = DataUiState.Success(emptyList()),
    bridgeTestReplyBusy: Boolean = false,
    bridgeTestReplyResult: BridgeTestReplyResult? = null,
    whitelistedNumbers: List<String> = emptyList(),
    whitelistBusy: Boolean = false,
    behaviorConfig: BridgeBehaviorConfig = BridgeBehaviorConfig(),
    behaviorBusy: Boolean = false,
    paymentConfigStatus: BridgePaymentConfigStatus? = null,
    paymentConfigBusy: Boolean = false,
    profileBotActive: Boolean = false,
    defaultWhatsappNumber: String = "",
    onTestAiConnection: (String?) -> Unit,
    onSaveAiProxyUrl: (String) -> Unit,
    onResetAiProxyUrl: () -> Unit,
    onSaveBridgeUrl: (String) -> Unit,
    onClearBridgeUrl: () -> Unit,
    onUseAutomaticBridgeUrl: () -> Unit = onClearBridgeUrl,
    onCheckBridgeHealth: () -> Unit,
    onRefreshBridgeStatus: () -> Unit = {},
    onConnectBridge: () -> Unit = {},
    onRequestBridgePairingCode: (String) -> Unit = {},
    onRequestBridgeQr: () -> Unit = {},
    onRefreshBridgeQr: () -> Unit = onRequestBridgeQr,
    onDisconnectBridge: () -> Unit = {},
    onResetBridgeSession: () -> Unit = {},
    onClearBridgePairingResult: () -> Unit = {},
    onSendTestReply: (String) -> Unit = {},
    onClearBridgeLogs: () -> Unit = {},
    onAddWhitelistedNumber: (String) -> Unit = {},
    onRemoveWhitelistedNumber: (String) -> Unit = {},
    onUpdateBotBehavior: (BridgeBehaviorConfig) -> Unit = {},
    onSavePaymentConfig: (String?, String?, String?, String, Boolean) -> Unit = { _, _, _, _, _ -> },
    onShowMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboardManager = LocalClipboardManager.current

    var proxyUrlInput by remember(aiProxyUrl) { mutableStateOf(aiProxyUrl) }
    var aiUrlValidationError by remember { mutableStateOf<String?>(null) }
    var showAiTechnicalDetails by remember { mutableStateOf(false) }

    var bridgeUrlInput by remember(bridgeUrl, isManualBridgeUrlOverride) {
        mutableStateOf(if (isManualBridgeUrlOverride) bridgeUrl else "")
    }
    var bridgeUrlError by remember { mutableStateOf<String?>(null) }
    var showLinkCodeDialog by remember { mutableStateOf(false) }
    var testReplyPhoneInput by remember { mutableStateOf(defaultWhatsappNumber) }
    var whitelistPhoneInput by remember { mutableStateOf("") }
    var botInstructionsInput by remember(behaviorConfig.botInstructions) {
        mutableStateOf(behaviorConfig.botInstructions)
    }
    var dailyCapInput by remember(behaviorConfig.dailyCap, bridgeLiveStatus?.dailyCap) {
        mutableStateOf((bridgeLiveStatus?.dailyCap ?: behaviorConfig.dailyCap).toString())
    }
    var repliesPerMinInput by remember(behaviorConfig.repliesPerMinCap, bridgeLiveStatus?.repliesPerMinCap) {
        mutableStateOf((bridgeLiveStatus?.repliesPerMinCap ?: behaviorConfig.repliesPerMinCap).toString())
    }
    var customerHourlyInput by remember(behaviorConfig.customerHourlyCap, bridgeLiveStatus?.customerHourlyCap) {
        mutableStateOf((bridgeLiveStatus?.customerHourlyCap ?: behaviorConfig.customerHourlyCap).toString())
    }
    var delayMinInput by remember(behaviorConfig.delayMinMs, bridgeLiveStatus?.delayMinMs) {
        mutableStateOf((bridgeLiveStatus?.delayMinMs ?: behaviorConfig.delayMinMs).toString())
    }
    var delayMaxInput by remember(behaviorConfig.delayMaxMs, bridgeLiveStatus?.delayMaxMs) {
        mutableStateOf((bridgeLiveStatus?.delayMaxMs ?: behaviorConfig.delayMaxMs).toString())
    }
    var safepayEnvInput by remember(paymentConfigStatus?.safepayEnv) {
        mutableStateOf(paymentConfigStatus?.safepayEnv ?: "sandbox")
    }
    var safepayDemoEnabledInput by remember(paymentConfigStatus?.demoEnabled) {
        mutableStateOf(paymentConfigStatus?.demoEnabled ?: true)
    }

    val isBridgeConfigured = BotUrlPolicy.isBridgeConfigured(bridgeUrl, BuildConfig.DEBUG)
    val isActivelyPairing = bridgePairingResult?.ok == true && bridgeLiveStatus?.state != "connected"

    LaunchedEffect(lifecycleOwner, bridgeUrl, isActivelyPairing) {
        if (!isBridgeConfigured) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                onRefreshBridgeStatus()
                delay(if (isActivelyPairing) 2_000L else 4_000L)
            }
        }
    }

    val rawLogs = (bridgeLogsState as? DataUiState.Success)?.data ?: emptyList()
    val orderedLogs = remember(rawLogs) { rawLogs.sortedBy { it.ts } }
    val devListState = rememberLazyListState()
    val logListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(orderedLogs.lastOrNull()?.id, orderedLogs.size) {
        if (orderedLogs.isNotEmpty()) {
            logListState.animateScrollToItem(orderedLogs.lastIndex)
        }
    }

    LazyColumn(
        state = devListState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxSize()
            .boutiqueAtmosphere()
            .testTag("developer_screen_list")
    ) {
        // 0. Clean Dev Header + Quick Section Jump Bar
        item {
            val isConnectedHeader = (bridgeLiveStatus?.state ?: "") == "connected"
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.BugReport,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bi(language, "Developer Tools", "Developer Tools"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = bi(
                                    language,
                                    "Bridge, logs, bot limits, AI engine, and Safepay.",
                                    "Bridge, logs, bot limits, AI aur Safepay."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isConnectedHeader) SafeEmerald.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(
                                1.dp,
                                if (isConnectedHeader) SafeEmeraldBorder else MaterialTheme.colorScheme.outlineVariant
                            )
                        ) {
                            Text(
                                text = if (isConnectedHeader) bi(language, "LIVE", "LIVE") else bi(language, "IDLE", "IDLE"),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isConnectedHeader) SafeEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        listOf(
                            bi(language, "Bridge", "Bridge") to 2,
                            bi(language, "Logs", "Logs") to 3,
                            bi(language, "Settings", "Settings") to 5,
                            bi(language, "AI", "AI") to 10,
                            bi(language, "Safepay", "Safepay") to 11
                        ).forEach { (chipLabel, targetIndex) ->
                            FilledTonalButton(
                                onClick = {
                                    coroutineScope.launch {
                                        devListState.animateScrollToItem(targetIndex)
                                    }
                                },
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.heightIn(min = 38.dp)
                            ) {
                                Text(
                                    text = chipLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        // 1. Group Header: WhatsApp Bridge & Logs
        item {
            DevGroupHeader(
                title = bi(language, "WHATSAPP BRIDGE & LOGS", "WHATSAPP BRIDGE AUR LOGS")
            )
        }

        // 2. WhatsApp Bridge Setup & Session Controls (ONLY lives here)
        item {
            val canControlBridge = isBridgeConfigured &&
                bridgeHealthState is BridgeHealthState.Online &&
                !bridgePairingBusy
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .testTag("whatsapp_bridge_section_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Link,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = bi(
                                language,
                                "WhatsApp Bridge Connection",
                                "WhatsApp Bridge Connection"
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Active Bridge URL summary (automatic from Firestore or manual override)
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dev_active_bridge_url_box")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = bi(language, "Active Bridge URL", "Active Bridge URL"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (isManualBridgeUrlOverride) {
                                        bi(language, "Manual override", "Manual override")
                                    } else {
                                        bi(language, "Automatic (Firestore)", "Automatic (Firestore)")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isManualBridgeUrlOverride) WarningAmber else SafeEmerald,
                                    modifier = Modifier.testTag("dev_bridge_url_source_text")
                                )
                            }
                            Text(
                                text = bridgeUrl.ifBlank {
                                    bi(language, "Not published yet", "Abhi publish nahi hua")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("dev_active_bridge_url_text")
                            )
                            val updatedLabel = if (bridgeConfig.updatedAtMs > 0L) {
                                formatDevTimestamp(bridgeConfig.updatedAtMs, language)
                            } else {
                                bi(language, "Not published yet", "Abhi publish nahi hua")
                            }
                            Text(
                                text = bi(
                                    language,
                                    "Updated: $updatedLabel",
                                    "Update waqt: $updatedLabel"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("dev_bridge_config_updated_text")
                            )
                        }
                    }

                    OutlinedTextField(
                        value = bridgeUrlInput,
                        onValueChange = {
                            bridgeUrlInput = it.take(240)
                            bridgeUrlError = null
                        },
                        label = {
                            Text(
                                bi(
                                    language,
                                    "Manual Bridge URL Override (optional)",
                                    "Manual Bridge URL Override (optional)"
                                )
                            )
                        },
                        placeholder = { Text(BotUrlPolicy.DEFAULT_BRIDGE_URL_PLACEHOLDER) },
                        isError = bridgeUrlError != null,
                        supportingText = bridgeUrlError?.let { err ->
                            {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("whatsapp_bridge_url_input")
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                val validation = BotUrlPolicy.validateBridgeUrlInput(
                                    bridgeUrlInput,
                                    BuildConfig.DEBUG
                                )
                                if (!validation.isValid) {
                                    bridgeUrlError = bi(
                                        language,
                                        validation.errorEn ?: "Enter a valid bridge address.",
                                        validation.errorUrdu ?: "Sahi bridge address likhein."
                                    )
                                } else {
                                    bridgeUrlError = null
                                    bridgeUrlInput = validation.normalizedUrl
                                    onSaveBridgeUrl(validation.normalizedUrl)
                                    onShowMessage(
                                        if (validation.normalizedUrl.isBlank()) {
                                            bi(
                                                language,
                                                "Using automatic Firestore bridge URL.",
                                                "Automatic Firestore bridge URL istemal ho raha hai."
                                            )
                                        } else {
                                            bi(
                                                language,
                                                "Manual override saved. Checking /health...",
                                                "Manual override save ho gaya. Check ho raha hai..."
                                            )
                                        }
                                    )
                                }
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("save_bridge_url_button")
                        ) {
                            Text(
                                text = bi(language, "Save Override", "Override Save"),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                bridgeUrlError = null
                                bridgeUrlInput = ""
                                onUseAutomaticBridgeUrl()
                                onShowMessage(
                                    bi(
                                        language,
                                        "Switched back to automatic bridge URL.",
                                        "Automatic bridge URL par wapas a gaye."
                                    )
                                )
                            },
                            enabled = isManualBridgeUrlOverride || bridgeUrlInput.isNotBlank(),
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("dev_use_automatic_url_button")
                        ) {
                            Text(
                                text = bi(language, "Use Auto URL", "Auto URL"),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Bridge Health Banner
                    if (!isBridgeConfigured || bridgeHealthState is BridgeHealthState.NotConfigured) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("bridge_not_configured_card")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = bi(
                                        language,
                                        "Waiting for automatic bridge URL from Firestore (bridge_config/current), or enter a manual override above.",
                                        "Firestore (bridge_config/current) se automatic bridge URL ka intezar hai, ya upar manual override likhein."
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    } else {
                        when (bridgeHealthState) {
                            is BridgeHealthState.Checking -> {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("bridge_checking_card")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.padding(12.dp)
                                    ) {
                                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                        Text(
                                            text = bi(language, "Checking bridge (/health)...", "Bridge check ho raha hai..."),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                }
                            }
                            is BridgeHealthState.Online -> {
                                val live = bridgeLiveStatus
                                val liveState = live?.state ?: "disconnected"
                                val isErrorState = liveState == "error"
                                val isConnectedState = liveState == "connected"
                                val isWaitingState = liveState == "waiting_for_link"
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.background,
                                    border = BorderStroke(
                                        1.dp,
                                        when {
                                            isErrorState -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                                            isWaitingState -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                            else -> SafeEmeraldBorder
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("bridge_online_card")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.padding(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = when {
                                                isErrorState -> Icons.Filled.WarningAmber
                                                isConnectedState -> Icons.Filled.CheckCircle
                                                else -> Icons.Filled.Link
                                            },
                                            contentDescription = null,
                                            tint = when {
                                                isErrorState -> MaterialTheme.colorScheme.error
                                                isWaitingState -> MaterialTheme.colorScheme.primary
                                                else -> SafeEmerald
                                            },
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            val stateTitle = when (liveState) {
                                                "connected" -> bi(language, "WhatsApp Connected", "WhatsApp Connected Hai")
                                                "waiting_for_link" -> bi(language, "Waiting for WhatsApp Link", "WhatsApp Link Ka Intezar Hai")
                                                "error" -> bi(language, "Bridge Session Needs Attention", "Bridge Session Mein Masla Hai")
                                                else -> bi(language, "Bridge online", "Bridge online hai")
                                            }
                                            Text(
                                                text = stateTitle,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = when {
                                                    isErrorState -> MaterialTheme.colorScheme.error
                                                    isWaitingState -> MaterialTheme.colorScheme.primary
                                                    else -> MaterialTheme.colorScheme.onSurface
                                                }
                                            )
                                            if (live != null && live.phoneMasked.isNotBlank()) {
                                                Text(
                                                    text = bi(
                                                        language,
                                                        "Linked phone: ${live.phoneMasked}",
                                                        "Jora hua number: ${live.phoneMasked}"
                                                    ),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.testTag("bridge_phone_masked_text")
                                                )
                                            }
                                        }
                                        TextButton(
                                            onClick = {
                                                onCheckBridgeHealth()
                                                onRefreshBridgeStatus()
                                            },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("dev_refresh_bridge_status_button")
                                        ) {
                                            Text(bi(language, "Recheck", "Check"))
                                        }
                                    }
                                }
                            }
                            is BridgeHealthState.Error -> {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("bridge_error_card")
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(12.dp)
                                    ) {
                                        Text(
                                            text = bi(language, bridgeHealthState.messageEn, bridgeHealthState.messageUrdu),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        TextButton(
                                            onClick = onCheckBridgeHealth,
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("bridge_setup_retry_health_button")
                                        ) {
                                            Text(
                                                text = bi(language, "Retry /health", "Dobara Check Karein"),
                                                color = MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                    }
                                }
                            }
                            BridgeHealthState.NotConfigured -> Unit
                        }
                    }

                    // Pairing Buttons: Link with code & Scan QR
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilledTonalButton(
                            onClick = { showLinkCodeDialog = true },
                            enabled = canControlBridge,
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("bridge_link_with_code_button")
                        ) {
                            Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = bi(language, "Link with code", "Code Se Link"),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onRequestBridgeQr,
                            enabled = canControlBridge,
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("bridge_scan_qr_button")
                        ) {
                            if (bridgePairingBusy) {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(bi(language, "Working...", "Rukein..."), maxLines = 1, softWrap = false)
                            } else {
                                Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = bi(language, "Scan QR", "QR Scan"),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Session Lifecycle Buttons: Connect, Disconnect, Reset session
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = onConnectBridge,
                            enabled = canControlBridge,
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("dev_bridge_connect_button")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(bi(language, "Connect", "Connect"), maxLines = 1, softWrap = false)
                        }

                        OutlinedButton(
                            onClick = onDisconnectBridge,
                            enabled = isBridgeConfigured && !bridgePairingBusy,
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("bridge_disconnect_button")
                        ) {
                            Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(bi(language, "Disconnect", "Disconnect"), maxLines = 1, softWrap = false)
                        }
                    }

                    OutlinedButton(
                        onClick = onResetBridgeSession,
                        enabled = isBridgeConfigured && !bridgePairingBusy,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("dev_bridge_reset_button")
                    ) {
                        Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(bi(language, "Reset Session (Wipe Auth & Relink)", "Session Reset Karein"))
                    }

                    // Active Pairing Code / QR Display
                    bridgePairingResult?.let { pairing ->
                        WhatsAppPairingResultBox(
                            language = language,
                            pairing = pairing,
                            pairingBusy = bridgePairingBusy,
                            onRefreshQr = onRefreshBridgeQr,
                            onDismiss = onClearBridgePairingResult
                        )
                    }
                }
            }
        }

        // 3. Live Bridge Logs Viewer (newest 200 entries from Firestore, auto-scrolling, color-coded)
        item {
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .testTag("dev_bridge_logs_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Terminal,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = bi(language, "Live Bridge Logs", "Live Bridge Logs"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "${orderedLogs.size} / 200",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                val text = formatLogsForClipboard(orderedLogs)
                                clipboardManager.setText(AnnotatedString(text))
                                onShowMessage(
                                    bi(
                                        language,
                                        "Copied ${orderedLogs.size} log entries.",
                                        "${orderedLogs.size} log entries copy ho gayi."
                                    )
                                )
                            },
                            enabled = orderedLogs.isNotEmpty(),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("dev_copy_logs_button")
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(bi(language, "Copy all", "Sab Copy"))
                        }

                        OutlinedButton(
                            onClick = onClearBridgeLogs,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("dev_clear_logs_button")
                        ) {
                            Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(bi(language, "Clear", "Saaf Karein"))
                        }
                    }

                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp)
                    ) {
                        when (bridgeLogsState) {
                            is DataUiState.Loading -> {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                    CircularProgressIndicator(strokeWidth = 2.dp)
                                }
                            }
                            is DataUiState.Error -> {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().padding(14.dp)) {
                                    Text(
                                        text = bridgeLogsState.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = DangerCrimson,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            is DataUiState.Success -> {
                                if (orderedLogs.isEmpty()) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().padding(14.dp)) {
                                        Text(
                                            text = bi(
                                                language,
                                                "No bridge logs yet. Connect the bridge or send a WhatsApp message to see live events here.",
                                                "Abhi koi bridge log nahi hai. Bridge connect karein ya WhatsApp message bhejein."
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                } else {
                                    LazyColumn(
                                        state = logListState,
                                        contentPadding = PaddingValues(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("dev_bridge_logs_list")
                                    ) {
                                        items(orderedLogs, key = { it.id.ifBlank { "${it.ts}_${it.step}_${it.message}" } }) { entry ->
                                            BridgeLogRow(entry = entry)
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Group Header: WhatsApp Settings
        item {
            DevGroupHeader(
                title = bi(language, "WHATSAPP SETTINGS", "WHATSAPP SETTINGS")
            )
        }

        // 5. Live Bridge Telemetry Card (Other WhatsApp Settings)
        item {
            val live = bridgeLiveStatus
            val connState = live?.connectionState ?: "closed"
            val statusCode = live?.lastStatusCode ?: 0
            val connSummary = if (statusCode > 0) "$connState (code $statusCode)" else connState
            val effectiveBotActive = live?.botActive ?: profileBotActive
            val lastIncoming = formatDevTimestamp(live?.lastIncomingAtMs ?: 0L, language)
            val lastReply = formatDevTimestamp(live?.lastReplyAtMs ?: 0L, language)
            val lastError = live?.lastError.orEmpty()

            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .testTag("dev_bridge_telemetry_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = bi(language, "Bridge Live Status", "Bridge Live Status"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(
                            onClick = onRefreshBridgeStatus,
                            enabled = isBridgeConfigured,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(bi(language, "Refresh", "Refresh"))
                        }
                    }

                    TelemetryRow(
                        label = bi(language, "Connection state", "Connection state"),
                        value = connSummary,
                        valueColor = when (connState) {
                            "connected" -> SafeEmerald
                            "connecting" -> WarningAmber
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                    TelemetryRow(
                        label = bi(language, "Active sessions", "Active sessions"),
                        value = "${live?.activeSessions ?: 0}"
                    )
                    TelemetryRow(
                        label = "botActive",
                        value = if (effectiveBotActive) "true" else "false",
                        valueColor = if (effectiveBotActive) SafeEmerald else WarningAmber
                    )
                    TelemetryRow(
                        label = bi(language, "Last incoming message", "Aakhri incoming message"),
                        value = lastIncoming
                    )
                    TelemetryRow(
                        label = bi(language, "Last reply sent", "Aakhri reply bheja"),
                        value = lastReply
                    )
                    TelemetryRow(
                        label = bi(language, "Last error", "Aakhri error"),
                        value = lastError.ifBlank { bi(language, "None", "Koi nahi") },
                        valueColor = if (lastError.isNotBlank()) DangerCrimson else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 5. Unlimited Numbers Whitelist (No Daily/Hourly/Minute Limit)
        item {
            val activeWhitelist = remember(whitelistedNumbers, bridgeLiveStatus?.whitelistedNumbers) {
                if (whitelistedNumbers.isNotEmpty()) whitelistedNumbers
                else bridgeLiveStatus?.whitelistedNumbers.orEmpty()
            }
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .testTag("dev_whitelist_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = null,
                            tint = SafeEmerald,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = bi(language, "Unlimited Numbers Whitelist", "Unlimited Numbers Whitelist"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = bi(
                            language,
                            "Whitelisted numbers bypass daily, per-minute, and per-customer message caps.",
                            "Whitelist kiye gaye numbers par rozana ya hourly message limit nahi lagegi."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = whitelistPhoneInput,
                            onValueChange = { whitelistPhoneInput = it.take(36) },
                            label = { Text(bi(language, "Phone Number or JID", "Number ya JID")) },
                            placeholder = { Text("03001234567") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dev_whitelist_phone_input")
                        )
                        Button(
                            onClick = {
                                val raw = whitelistPhoneInput.trim()
                                if (raw.isNotBlank()) {
                                    onAddWhitelistedNumber(raw)
                                    whitelistPhoneInput = ""
                                }
                            },
                            enabled = !whitelistBusy && whitelistPhoneInput.isNotBlank(),
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            modifier = Modifier
                                .heightIn(min = 54.dp)
                                .testTag("dev_whitelist_add_button")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(bi(language, "Add", "Add"), maxLines = 1, softWrap = false)
                        }
                    }
                    if (activeWhitelist.isEmpty()) {
                        Text(
                            text = bi(
                                language,
                                "No whitelisted numbers added yet.",
                                "Abhi koi number whitelist mein nahi hai."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            activeWhitelist.forEachIndexed { index, num ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.background,
                                    border = BorderStroke(1.dp, SafeEmeraldBorder.copy(alpha = 0.65f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("dev_whitelist_item_$index")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = num,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { onRemoveWhitelistedNumber(num) },
                                            enabled = !whitelistBusy,
                                            modifier = Modifier.testTag("dev_whitelist_remove_$index")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.DeleteOutline,
                                                contentDescription = bi(language, "Remove", "Hatayein"),
                                                tint = DangerCrimson
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. Bot Behavior & Limits Card (live updates without restarting bridge)
        item {
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .testTag("dev_behavior_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Text(
                        text = bi(language, "Bot Behavior & Reply Limits", "Bot Behavior Aur Reply Limits"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = bi(
                            language,
                            "Tweak bot instructions, reply speed, and limits live without restarting the bridge.",
                            "Bot ke rules, reply ki raftaar aur limits bina restart kiye foran badlein."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = botInstructionsInput,
                        onValueChange = { botInstructionsInput = it.take(600) },
                        label = { Text(bi(language, "Custom Bot Instructions", "Bot Instructions")) },
                        placeholder = { Text("e.g. Reply politely in Roman Urdu. Delivery is Rs. 200.") },
                        maxLines = 4,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dev_behavior_instructions_input")
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        listOf(
                            "Roman Urdu" to "Reply in warm Roman Urdu unless the customer uses pure English.",
                            "Short Replies" to "Keep every reply to 1-2 short sentences with clear prices.",
                            "Ask Address" to "Before confirming an order, ask for full name, city, and address."
                        ).forEach { (label, preset) ->
                            FilledTonalButton(
                                onClick = {
                                    botInstructionsInput = if (botInstructionsInput.isBlank()) preset
                                    else if (botInstructionsInput.contains(preset)) botInstructionsInput
                                    else "$botInstructionsInput $preset".take(600)
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("+ $label", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    Text(
                        text = bi(language, "Reply Delay Speed", "Reply Speed"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(
                            listOf("Fast", "0.3-0.9s", "300", "900"),
                            listOf("Balanced", "1-3s", "1000", "3000"),
                            listOf("Safe", "3-8s", "3000", "8000")
                        ).forEach { opt ->
                            val title = opt[0]
                            val sub = opt[1]
                            val minStr = opt[2]
                            val maxStr = opt[3]
                            val selected = delayMinInput == minStr && delayMaxInput == maxStr
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent,
                                border = BorderStroke(
                                    if (selected) 1.5.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .clip(MaterialTheme.shapes.medium)
                                    .clickable(role = Role.Button) {
                                        delayMinInput = minStr
                                        delayMaxInput = maxStr
                                    }
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = dailyCapInput,
                            onValueChange = { dailyCapInput = it.filter { c -> c.isDigit() }.take(4) },
                            label = {
                                Text(
                                    text = bi(language, "Daily", "Daily"),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dev_behavior_daily_cap_input")
                        )
                        OutlinedTextField(
                            value = repliesPerMinInput,
                            onValueChange = { repliesPerMinInput = it.filter { c -> c.isDigit() }.take(3) },
                            label = {
                                Text(
                                    text = bi(language, "Per Min", "Per Min"),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = customerHourlyInput,
                            onValueChange = { customerHourlyInput = it.filter { c -> c.isDigit() }.take(3) },
                            label = {
                                Text(
                                    text = bi(language, "Buyer/Hr", "Buyer/Hr"),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf("250", "500", "1000", "2000").forEach { presetCap ->
                            FilledTonalButton(
                                onClick = { dailyCapInput = presetCap },
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 42.dp)
                            ) {
                                Text(
                                    text = presetCap,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            val dCap = (dailyCapInput.toIntOrNull() ?: 500).coerceIn(1, 5000)
                            val rpm = (repliesPerMinInput.toIntOrNull() ?: 25).coerceIn(1, 120)
                            val chr = (customerHourlyInput.toIntOrNull() ?: 50).coerceIn(1, 500)
                            val dMin = (delayMinInput.toIntOrNull() ?: 3000).coerceIn(0, 30_000)
                            val dMax = (delayMaxInput.toIntOrNull() ?: 8000).coerceIn(dMin, 60_000)
                            onUpdateBotBehavior(
                                BridgeBehaviorConfig(
                                    botInstructions = botInstructionsInput.trim(),
                                    dailyCap = dCap,
                                    repliesPerMinCap = rpm,
                                    customerHourlyCap = chr,
                                    delayMinMs = dMin,
                                    delayMaxMs = dMax
                                )
                            )
                        },
                        enabled = !behaviorBusy,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("dev_save_behavior_button")
                    ) {
                        Text(bi(language, "Save Bot Behavior & Limits", "Bot Behavior Aur Limits Save Karein"))
                    }
                }
            }
        }

        // 7. Send Test Reply Card
        item {
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .testTag("dev_test_reply_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Text(
                        text = bi(language, "Send Test Reply", "Test Reply Bhejein"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = bi(
                            language,
                            "Sends a test WhatsApp message through the bridge to verify outbound delivery.",
                            "Bridge ke zariye test WhatsApp message bhej kar reply check karein."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = testReplyPhoneInput,
                        onValueChange = { testReplyPhoneInput = it.take(24) },
                        label = { Text(bi(language, "Recipient Phone Number", "Recipient Phone Number")) },
                        placeholder = { Text("923001234567") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dev_test_reply_phone_input")
                    )
                    Button(
                        onClick = { onSendTestReply(testReplyPhoneInput) },
                        enabled = !bridgeTestReplyBusy && isBridgeConfigured,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("dev_send_test_reply_button")
                    ) {
                        if (bridgeTestReplyBusy) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(bi(language, "Sending...", "Bhej Raha Hai..."))
                        } else {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(bi(language, "Send test reply", "Test reply bhejein"))
                        }
                    }
                    bridgeTestReplyResult?.let { result ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (result.ok) SafeEmeraldContainer else MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(
                                1.dp,
                                if (result.ok) SafeEmeraldBorder else MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("dev_test_reply_result_banner")
                        ) {
                            Text(
                                text = bi(language, result.messageEn, result.messageUrdu),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (result.ok) SafeEmerald else MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }

        // 9. Group Header: AI & Payment Gateway
        item {
            DevGroupHeader(
                title = bi(language, "AI & PAYMENT GATEWAY", "AI AUR PAYMENT GATEWAY")
            )
        }

        // 10. AI Connection Section (Groq / OpenRouter / Gemini)
        item {
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .testTag("dev_ai_connection_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SmartToy,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = bi(language, "AI Connection", "AI Connection"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = bi(
                            language,
                            "All AI replies & receipt checks run through your Cloudflare Worker using Groq, OpenRouter, and Gemini.",
                            "AI replies aur receipt checking Cloudflare Worker ke zariye Groq, OpenRouter aur Gemini par chalti hai."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = proxyUrlInput,
                        onValueChange = {
                            proxyUrlInput = it.take(240)
                            aiUrlValidationError = null
                        },
                        label = { Text(bi(language, "AI Worker URL", "AI Worker URL")) },
                        placeholder = { Text(BotUrlPolicy.DEFAULT_AI_PROXY_URL) },
                        isError = aiUrlValidationError != null,
                        supportingText = aiUrlValidationError?.let { err ->
                            {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_proxy_url_input")
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                val check = BotUrlPolicy.validateAiWorkerUrlInput(
                                    proxyUrlInput,
                                    BuildConfig.DEBUG
                                )
                                if (!check.isValid) {
                                    aiUrlValidationError = bi(
                                        language,
                                        check.errorEn ?: "Enter a valid https:// address.",
                                        check.errorUrdu ?: "Sahi https:// address likhein."
                                    )
                                } else {
                                    aiUrlValidationError = null
                                    proxyUrlInput = check.normalizedUrl
                                    onSaveAiProxyUrl(check.normalizedUrl)
                                    onShowMessage(bi(language, "AI Worker URL saved.", "AI Worker URL save ho gaya."))
                                }
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("save_ai_proxy_url_button")
                        ) {
                            Text(
                                text = bi(language, "Save URL", "URL Save"),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val defaultUrl = BotUrlPolicy.defaultAiProxyUrl()
                                aiUrlValidationError = null
                                showAiTechnicalDetails = false
                                proxyUrlInput = defaultUrl
                                onResetAiProxyUrl()
                                onShowMessage(
                                    bi(
                                        language,
                                        "AI server address reset to default.",
                                        "AI server address default par reset ho gaya."
                                    )
                                )
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("reset_ai_proxy_url_button")
                        ) {
                            Text(
                                text = bi(language, "Reset Default", "Default Set"),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Button(
                        onClick = {
                            val check = BotUrlPolicy.validateAiWorkerUrlInput(
                                proxyUrlInput,
                                BuildConfig.DEBUG
                            )
                            if (!check.isValid) {
                                aiUrlValidationError = bi(
                                    language,
                                    check.errorEn ?: "Enter a valid https:// address.",
                                    check.errorUrdu ?: "Sahi https:// address likhein."
                                )
                            } else {
                                aiUrlValidationError = null
                                proxyUrlInput = check.normalizedUrl
                                onSaveAiProxyUrl(check.normalizedUrl)
                                onTestAiConnection(check.normalizedUrl)
                            }
                        },
                        enabled = aiTestState !is AiTestUiState.Testing,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("test_ai_connection_button")
                    ) {
                        if (aiTestState is AiTestUiState.Testing) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(bi(language, "Testing AI Connection...", "AI Connection Test Ho Raha Hai..."))
                        } else {
                            Icon(Icons.Filled.SmartToy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(bi(language, "Test AI Connection", "AI Connection Test Karein"))
                        }
                    }

                    if (aiTestState is AiTestUiState.Completed) {
                        val testRes = aiTestState.result
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (testRes.passed) SafeEmeraldContainer else MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(
                                1.dp,
                                if (testRes.passed) SafeEmeraldBorder else MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_test_result_card")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Text(
                                    text = if (testRes.passed) {
                                        bi(
                                            language,
                                            "PASS: Model ${testRes.modelUsed ?: "Groq Qwen"}",
                                            "PASS: Model ${testRes.modelUsed ?: "Groq Qwen"}"
                                        )
                                    } else {
                                        bi(language, "Could not reach AI server", "AI server se rabta nahi ho saka")
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (testRes.passed) SafeEmerald else MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = if (testRes.passed) {
                                        testRes.message
                                    } else {
                                        bi(
                                            language,
                                            "Check your internet. The AI server address is shown above.",
                                            "Apna internet check karein. AI server ka address upar likha hai."
                                        )
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (testRes.passed) SafeEmerald else MaterialTheme.colorScheme.onErrorContainer
                                )
                                val technicalDetail = listOf(testRes.message, testRes.attemptsSummary)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" | ")
                                if (!testRes.passed && technicalDetail.isNotBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clip(MaterialTheme.shapes.small)
                                            .clickable(role = Role.Button) {
                                                showAiTechnicalDetails = !showAiTechnicalDetails
                                            }
                                            .padding(horizontal = 4.dp)
                                            .testTag("toggle_ai_technical_details")
                                    ) {
                                        Icon(
                                            imageVector = if (showAiTechnicalDetails) {
                                                Icons.Filled.ExpandLess
                                            } else {
                                                Icons.Filled.ExpandMore
                                            },
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = if (showAiTechnicalDetails) {
                                                bi(language, "Hide technical details", "Technical details chupayein")
                                            } else {
                                                bi(language, "Show technical details", "Technical details dekhein")
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                    if (showAiTechnicalDetails) {
                                        Text(
                                            text = technicalDetail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
                                            modifier = Modifier.testTag("ai_technical_details_text")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 11. Safepay Gateway & Demo Sandbox Card
        item {
            val activeModeLabel = when (paymentConfigStatus?.activeMode) {
                "safepay_production" -> "Safepay Live"
                "safepay_sandbox" -> "Safepay Sandbox"
                "demo_sandbox" -> "Demo Sandbox Active"
                "manual" -> "Manual Proof Only"
                else -> "Demo Sandbox Active"
            }

            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .testTag("dev_safepay_config_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = bi(language, "Safepay Gateway", "Safepay Gateway"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = SafeEmeraldContainer
                        ) {
                            Text(
                                text = activeModeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = SafeEmerald,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    TelemetryRow(
                        label = bi(language, "Safepay Server Keys", "Safepay Server Keys"),
                        value = if (paymentConfigStatus?.hasSafepayPublicKey == true) {
                            paymentConfigStatus.safepayPublicKeyMasked.ifBlank { "Configured on bridge (.env)" }
                        } else {
                            bi(language, "Demo Sandbox Ready (bridge .env)", "Demo Sandbox Ready")
                        },
                        valueColor = if (paymentConfigStatus?.hasSafepayPublicKey == true) SafeEmerald else MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bi(language, "Allow Demo Sandbox Checkout", "Demo Sandbox Checkout On Rakhein"),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = bi(
                                    language,
                                    "Enables simulated Safepay Visa/Wallet testing (OTP 123456) on non-production links.",
                                    "Sandbox links par test Visa/Wallet demo checkout (OTP 123456) chalu rakhta hai."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = safepayDemoEnabledInput,
                            onCheckedChange = { safepayDemoEnabledInput = it }
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf("sandbox" to "Sandbox", "production" to "Live Production").forEach { (envVal, label) ->
                            val selected = safepayEnvInput == envVal
                            OutlinedButton(
                                onClick = { safepayEnvInput = envVal },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent,
                                    contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                border = BorderStroke(
                                    if (selected) 1.5.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            onSavePaymentConfig(
                                null,
                                null,
                                null,
                                safepayEnvInput,
                                safepayDemoEnabledInput
                            )
                        },
                        enabled = !paymentConfigBusy && isBridgeConfigured,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("dev_save_safepay_button")
                    ) {
                        Text(bi(language, "Save Safepay Mode", "Safepay Mode Save Karein"))
                    }
                }
            }
        }
    }

    if (showLinkCodeDialog) {
        DevBridgePairingCodeDialog(
            language = language,
            initialPhone = defaultWhatsappNumber,
            onDismiss = { showLinkCodeDialog = false },
            onConfirm = { phone ->
                showLinkCodeDialog = false
                onRequestBridgePairingCode(phone)
            }
        )
    }
}

@Composable
private fun DevGroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 680.dp)
            .padding(top = 6.dp, start = 4.dp)
    )
}

@Composable
private fun TelemetryRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(0.44f)
                .padding(end = 10.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = valueColor,
            modifier = Modifier.weight(0.56f)
        )
    }
}

@Composable
private fun BridgeLogRow(entry: BridgeLogEvent) {
    val levelUpper = entry.level.trim().uppercase(Locale.US).ifBlank { "INFO" }
    val levelColor = when (levelUpper) {
        "ERROR" -> DangerCrimson
        "WARN" -> WarningAmber
        else -> SafeEmerald
    }
    val timeStr = remember(entry.ts) {
        if (entry.ts > 0L) {
            SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.ts))
        } else {
            "--:--:--"
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = timeStr,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "[$levelUpper]",
                style = MaterialTheme.typography.labelSmall,
                color = levelColor,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            if (entry.step.isNotBlank()) {
                Text(
                    text = entry.step,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (entry.jid.isNotBlank()) {
                Text(
                    text = entry.jid,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        Text(
            text = entry.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun DevBridgePairingCodeDialog(
    language: AppLanguage,
    initialPhone: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var phone by remember { mutableStateOf(initialPhone) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = bi(language, "Link with code", "Code Se Link Karein"),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = bi(
                        language,
                        "Enter your shop WhatsApp number (with country code, e.g. 923001234567).",
                        "Apna WhatsApp number country code ke sath likhein (maslan 923001234567)."
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it.take(24); error = null },
                    label = { Text(bi(language, "WhatsApp Number *", "WhatsApp Number *")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!error.isNullOrBlank()) {
                    Text(
                        text = error!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val digits = phone.filter(Char::isDigit)
                    if (digits.length < 10) {
                        error = bi(language, "Enter a valid phone number.", "Sahi phone number likhein.")
                    } else {
                        onConfirm(digits)
                    }
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(bi(language, "Get Code", "Code Lein"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(bi(language, "Cancel", "Mansookh"))
            }
        }
    )
}

private fun formatDevTimestamp(tsMs: Long, language: AppLanguage): String {
    if (tsMs <= 0L) return bi(language, "Never", "Kabhi nahi")
    return SimpleDateFormat("HH:mm:ss (dd MMM)", Locale.getDefault()).format(Date(tsMs))
}

private fun formatLogsForClipboard(logs: List<BridgeLogEvent>): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    return logs.joinToString("\n") { e ->
        val ts = if (e.ts > 0L) fmt.format(Date(e.ts)) else "0000-00-00 00:00:00"
        val lvl = e.level.uppercase(Locale.US).ifBlank { "INFO" }
        val jidPart = if (e.jid.isNotBlank()) " [${e.jid}]" else ""
        "$ts [$lvl] ${e.step}$jidPart: ${e.message}"
    }
}
