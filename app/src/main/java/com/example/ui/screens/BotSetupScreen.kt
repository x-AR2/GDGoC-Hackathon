package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.AppLanguage
import com.example.data.CatalogProduct
import com.example.data.PaymentMethod
import com.example.data.ShopProfile
import com.example.ui.components.InlineErrorBanner
import com.example.ui.components.SakhiEmptyStateCard
import com.example.ui.components.StepNumberBadge
import com.example.ui.components.WhatsAppPairingResultBox
import com.example.ui.components.boutiqueAtmosphere
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.MintOnDarkBanner
import com.example.ui.theme.RoseSilkEnd
import com.example.ui.theme.RoseSilkMid
import com.example.ui.theme.RoseSilkStart
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldBorder
import com.example.ui.theme.WarningAmber
import com.example.util.bi
import com.example.util.formatPkr
import com.example.viewmodel.DataUiState
import com.example.whatsapp.BotLocalCache
import com.example.whatsapp.BridgeHealthState
import com.example.whatsapp.BridgePairingResult
import com.example.whatsapp.BridgeStatusSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun BotSetupScreen(
    language: AppLanguage,
    shopProfileState: DataUiState<ShopProfile>,
    catalogueState: DataUiState<List<CatalogProduct>>,
    bridgeHealthState: BridgeHealthState = BridgeHealthState.NotConfigured,
    bridgeLiveStatus: BridgeStatusSnapshot? = null,
    canScanQr: Boolean = false,
    bridgePairingBusy: Boolean = false,
    bridgePairingResult: BridgePairingResult? = null,
    onRefreshBridgeStatus: () -> Unit = {},
    onRequestBridgeQr: () -> Unit = {},
    onRefreshBridgeQr: () -> Unit = onRequestBridgeQr,
    onClearBridgePairingResult: () -> Unit = {},
    onSaveBotInstructions: (String) -> Unit = {},
    isSavingProfile: Boolean = false,
    scrollToShopSignal: Int = 0,
    onSaveShopSetup: (
        (
            shopName: String,
            whatsappNumber: String,
            paymentMethod: PaymentMethod,
            accountTitle: String,
            accountNumber: String,
            greetingMessage: String,
            allowedEmojis: String,
            botInstructions: String,
            botActive: Boolean
        ) -> Unit
    )? = null,
    onSaveShopProfile: (
        shopName: String,
        whatsappNumber: String,
        paymentMethod: PaymentMethod,
        accountTitle: String,
        accountNumber: String,
        greetingMessage: String,
        allowedEmojis: String,
        botActive: Boolean
    ) -> Unit,
    onToggleBotActive: (Boolean) -> Unit,
    onAddProduct: (name: String, pricePkr: Long, category: String, description: String) -> Unit,
    onToggleProductAvailability: (productId: String, available: Boolean) -> Unit,
    onDeleteProduct: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val loadedProfile = (shopProfileState as? DataUiState.Success)?.data ?: ShopProfile()
    val products = (catalogueState as? DataUiState.Success)?.data ?: emptyList()

    var shopName by remember { mutableStateOf("") }
    var whatsappNumber by remember { mutableStateOf("") }
    var paymentMethod by remember { mutableStateOf(PaymentMethod.EASYPAISA) }
    var accountTitle by remember { mutableStateOf("") }
    var accountNumber by remember { mutableStateOf("") }
    var greetingMessage by remember { mutableStateOf("") }
    var allowedEmojis by remember { mutableStateOf("") }
    var botInstructions by remember { mutableStateOf("") }
    var lastSyncedProfile by remember { mutableStateOf<ShopProfile?>(null) }
    var profileError by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var showAddProductDialog by remember { mutableStateOf(false) }
    val bridgeStatus by BotLocalCache.bridgeStatus.collectAsStateWithLifecycle()

    val isBotConnected = bridgeLiveStatus?.state == "connected" && bridgeLiveStatus.installMatched
    val step1Done = loadedProfile.shopName.isNotBlank() && loadedProfile.accountNumber.isNotBlank()
    val step2Done = products.any { it.available }
    val step3Done = loadedProfile.botActive &&
        (isBotConnected || bridgeHealthState is BridgeHealthState.Online)
    val completedSteps = listOf(step1Done, step2Done, step3Done).count { it }
    val animatedProgress by animateFloatAsState(
        targetValue = completedSteps / 3f,
        label = "setup_progress"
    )
    val shopSectionIndex = 3 + if (catalogueState is DataUiState.Success && products.isNotEmpty()) products.size else 1

    val hasUnsavedChanges = lastSyncedProfile?.let { baseline ->
        shopName != baseline.shopName ||
            whatsappNumber != baseline.whatsappNumber ||
            paymentMethod != baseline.parsedPaymentMethod ||
            accountTitle != baseline.accountTitle ||
            accountNumber != baseline.accountNumber ||
            greetingMessage != baseline.greetingMessage ||
            allowedEmojis != baseline.allowedEmojis ||
            botInstructions != baseline.botInstructions
    } ?: false

    LaunchedEffect(loadedProfile, shopProfileState) {
        if (shopProfileState is DataUiState.Success) {
            val userChanged = lastSyncedProfile != null && lastSyncedProfile?.userId != loadedProfile.userId
            if (lastSyncedProfile == null || userChanged || !hasUnsavedChanges) {
                shopName = loadedProfile.shopName
                whatsappNumber = loadedProfile.whatsappNumber
                paymentMethod = loadedProfile.parsedPaymentMethod
                accountTitle = loadedProfile.accountTitle
                accountNumber = loadedProfile.accountNumber
                greetingMessage = loadedProfile.greetingMessage
                allowedEmojis = loadedProfile.allowedEmojis
                botInstructions = loadedProfile.botInstructions
                lastSyncedProfile = loadedProfile
                profileError = null
            }
        }
    }

    LaunchedEffect(scrollToShopSignal, shopSectionIndex) {
        if (scrollToShopSignal > 0) {
            listState.animateScrollToItem(shopSectionIndex)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                BotLocalCache.refreshBridgeStatus(context)
                onRefreshBridgeStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isActivelyPairing = bridgePairingResult?.ok == true && !isBotConnected
    LaunchedEffect(lifecycleOwner, isActivelyPairing) {
        if (!isActivelyPairing) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(2_500L)
                onRefreshBridgeStatus()
            }
        }
    }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier
            .fillMaxSize()
            .boutiqueAtmosphere()
    ) {
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .testTag("bot_setup_list")
        ) {
            // Rose-Silk Hero Setup Progress Banner (no blinking dot, no Test Bot button, no 100% tag)
            item {
                Card(
                    shape = MaterialTheme.shapes.extraLarge,
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(RoseSilkStart, RoseSilkMid, RoseSilkEnd)
                                )
                            )
                            .padding(18.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.White.copy(alpha = 0.2f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.SmartToy,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bi(language, "WhatsApp Shop Bot", "WhatsApp Shop Bot"),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = bi(
                                            language,
                                            "Chats with buyers, takes orders from your catalogue, and sends Payment QR links.",
                                            "Customers se baat kare, catalogue se order le, aur Payment QR link bheje."
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.92f)
                                    )
                                }
                            }

                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = Color.White.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = bi(
                                                language,
                                                "Bot Readiness: $completedSteps of 3 steps done",
                                                "Bot Tayari: 3 mein se $completedSteps steps mukammal"
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (step3Done) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(8.dp)
                                                        .clip(CircleShape)
                                                        .background(MintOnDarkBanner)
                                                )
                                                Text(
                                                    text = "LIVE",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MintOnDarkBanner,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                    LinearProgressIndicator(
                                        progress = { animatedProgress },
                                        color = Color.White,
                                        trackColor = Color.White.copy(alpha = 0.28f),
                                        strokeCap = StrokeCap.Round,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        SetupChecklistPill(
                                            label = bi(language, "WhatsApp", "WhatsApp"),
                                            done = step3Done
                                        )
                                        SetupChecklistPill(
                                            label = bi(language, "Catalogue", "Catalogue"),
                                            done = step2Done
                                        )
                                        SetupChecklistPill(
                                            label = bi(language, "Shop", "Shop"),
                                            done = step1Done
                                        )
                                    }
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(50))
                                    .clickable(role = Role.Button) {
                                        coroutineScope.launch {
                                            listState.animateScrollToItem(shopSectionIndex)
                                        }
                                    }
                                    .testTag("quick_edit_shop_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = if (step1Done) {
                                            "${loadedProfile.shopName} · ${loadedProfile.parsedPaymentMethod.displayName} ${loadedProfile.accountNumber}"
                                        } else {
                                            bi(language, "Tap to set Shop Name & Account", "Shop Naam aur Account set karein")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Edit,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = bi(language, "Edit", "Edit"),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // STEP 1: WhatsApp (read-only connection status, Bot ON/OFF toggle, Limit used)
            item {
                val live = bridgeLiveStatus
                val repliesUsed = live?.repliesToday ?: bridgeStatus.todayAutoReplies
                val dailyCap = (live?.dailyCap ?: bridgeStatus.dailyReplyCap).coerceAtLeast(1)
                val limitRatio = (repliesUsed.toFloat() / dailyCap.toFloat()).coerceIn(0f, 1f)

                Card(
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("whatsapp_section_card")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(18.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            StepNumberBadge("1", completed = step3Done)
                            Text(
                                text = bi(language, "WhatsApp", "WhatsApp"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        // Read-only connection status (all bridge setup/pairing lives in Dev screen)
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (isBotConnected) SafeEmerald.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            border = BorderStroke(
                                1.dp,
                                if (isBotConnected) SafeEmeraldBorder.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("bot_connection_status_badge")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(if (isBotConnected) SafeEmerald else MaterialTheme.colorScheme.onSurfaceVariant)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isBotConnected) {
                                            bi(language, "Bot connected", "Bot connected hai")
                                        } else {
                                            bi(language, "Bot not connected", "Bot connected nahi hai")
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isBotConnected) SafeEmerald else MaterialTheme.colorScheme.onSurface
                                    )
                                    val masked = live?.phoneMasked.orEmpty()
                                    if (isBotConnected && masked.isNotBlank()) {
                                        Text(
                                            text = masked,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        if (!isBotConnected) {
                            OutlinedButton(
                                onClick = onRequestBridgeQr,
                                enabled = canScanQr && !bridgePairingBusy,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("bridge_scan_qr_button")
                            ) {
                                if (bridgePairingBusy) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(bi(language, "Generating QR...", "QR Tayar Ho Raha Hai..."))
                                } else {
                                    Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(bi(language, "Scan QR to Link WhatsApp", "WhatsApp Link Karne Ke Liye QR Scan Karein"))
                                }
                            }
                            if (!canScanQr) {
                                Text(
                                    text = bi(
                                        language,
                                        "Bridge server address is not available yet. Start the bridge or check Dev tools.",
                                        "Bridge server abhi tayar nahi hai. Bridge start karein ya Dev tools check karein."
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        bridgePairingResult?.let { pairing ->
                            WhatsAppPairingResultBox(
                                language = language,
                                pairing = pairing,
                                pairingBusy = bridgePairingBusy,
                                onRefreshQr = onRefreshBridgeQr,
                                onDismiss = onClearBridgePairingResult
                            )
                        }

                        // Bot ON / OFF toggle
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.background,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bi(language, "WhatsApp Bot", "WhatsApp Bot"),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (loadedProfile.botActive) {
                                            bi(language, "ON", "ON")
                                        } else {
                                            bi(language, "OFF", "OFF")
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (loadedProfile.botActive) SafeEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Switch(
                                    checked = loadedProfile.botActive,
                                    onCheckedChange = { enable ->
                                        if (enable && !step1Done) {
                                            if (shopName.isNotBlank() && accountNumber.isNotBlank()) {
                                                profileError = null
                                                onSaveShopProfile(
                                                    shopName,
                                                    whatsappNumber,
                                                    paymentMethod,
                                                    accountTitle,
                                                    accountNumber,
                                                    greetingMessage,
                                                    allowedEmojis,
                                                    true
                                                )
                                            } else {
                                                profileError = bi(
                                                    language,
                                                    "Enter your Shop Name & Payment Account in Step 3 below first.",
                                                    "Neeche Step 3 mein Shop Name aur Payment Account likhein."
                                                )
                                                onShowMessage(profileError!!)
                                            }
                                        } else {
                                            onToggleBotActive(enable)
                                        }
                                    },
                                    colors = SwitchDefaults.colors(checkedTrackColor = SafeEmerald),
                                    modifier = Modifier.testTag("bot_active_switch")
                                )
                            }
                        }

                        // Limit used
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("bridge_live_reply_meter")
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = bi(language, "Limit used", "Limit istemal hui"),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "$repliesUsed / $dailyCap",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        limitRatio >= 1f -> DangerCrimson
                                        limitRatio >= 0.8f -> WarningAmber
                                        else -> SafeEmerald
                                    }
                                )
                            }
                            LinearProgressIndicator(
                                progress = { limitRatio },
                                color = when {
                                    limitRatio >= 1f -> DangerCrimson
                                    limitRatio >= 0.8f -> WarningAmber
                                    else -> SafeEmerald
                                },
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                            )
                        }
                    }
                }
            }

            // STEP 2: Product Catalogue
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        StepNumberBadge("2", completed = step2Done)
                        Column {
                            Text(
                                text = bi(language, "Your Product Catalogue", "Aap Ka Product Catalogue"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = bi(
                                    language,
                                    "Your chatbot quotes prices & takes orders from here",
                                    "Bot yahan se qeemat bata kar orders book karega"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = { showAddProductDialog = true },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("add_product_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(bi(language, "Add Item", "Item Add Karein"))
                    }
                }
            }

            when (catalogueState) {
                is DataUiState.Loading -> {
                    item {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(18.dp)) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                is DataUiState.Error -> {
                    item { InlineErrorBanner(message = catalogueState.message) }
                }
                is DataUiState.Success -> {
                    if (products.isEmpty()) {
                        item {
                            SakhiEmptyStateCard(
                                title = bi(language, "Catalogue Is Empty", "Catalogue Abhi Khali Hai"),
                                subtitle = bi(
                                    language,
                                    "Tap 'Add Item' to add the suits, jewelry, cakes, or crafts you sell so your WhatsApp bot can take orders automatically.",
                                    "'Item Add Karein' dabaa kar apni cheezein aur un ki qeemat add karein taake WhatsApp bot orders le sake."
                                )
                            )
                        }
                    } else {
                        items(products, key = { it.id }) { product ->
                            CatalogProductCard(
                                product = product,
                                language = language,
                                onToggleAvailable = { onToggleProductAvailability(product.id, it) },
                                onDelete = { onDeleteProduct(product.id) }
                            )
                        }
                    }
                }
            }

            // STEP 3: Shop & Payment Account
            item {
                Card(
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shop_payment_card")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(18.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                StepNumberBadge("3", completed = step1Done)
                                Column {
                                    Text(
                                        text = bi(language, "Shop & Payment Account", "Shop Aur Payment Account"),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = bi(
                                            language,
                                            "Used to generate your scannable Payment QR & links",
                                            "Is se aap ka Payment QR aur link banega"
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (hasUnsavedChanges) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = WarningAmber.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = bi(language, "Unsaved", "Save baqi"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = WarningAmber,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = shopName,
                            onValueChange = { shopName = it.take(80); profileError = null },
                            label = { Text(bi(language, "Your Shop Name *", "Aap Ki Shop Ka Naam *")) },
                            placeholder = { Text("e.g. Ayesha Lawn Boutique") },
                            leadingIcon = { Icon(Icons.Filled.Storefront, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shop_name_input")
                        )

                        Text(
                            text = bi(language, "Where should customers pay?", "Customer kis account mein paisay bhejein?"),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            PaymentMethod.entries.forEach { method ->
                                val selected = paymentMethod == method
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(50))
                                        .semantics { this.selected = selected }
                                        .clickable(role = Role.RadioButton) { paymentMethod = method }
                                        .testTag("payment_method_${method.name.lowercase()}")
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 15.dp)) {
                                        Text(
                                            text = method.displayName,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = accountNumber,
                            onValueChange = { accountNumber = it.take(40); profileError = null },
                            label = {
                                Text(
                                    text = bi(language, "Account / Raast No. *", "Account / Raast *"),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = { Icon(Icons.Filled.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("account_number_input")
                        )

                        OutlinedTextField(
                            value = accountTitle,
                            onValueChange = { accountTitle = it.take(80) },
                            label = {
                                Text(
                                    text = bi(language, "Account Name", "Account Title"),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("account_title_input")
                        )

                        OutlinedTextField(
                            value = whatsappNumber,
                            onValueChange = { whatsappNumber = it.take(30) },
                            label = { Text(bi(language, "Shop WhatsApp Number (Optional)", "WhatsApp Number (Optional)")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = greetingMessage,
                            onValueChange = { greetingMessage = it.take(300) },
                            label = { Text(bi(language, "Bot Welcome Message (Optional)", "Bot Welcome Message")) },
                            placeholder = {
                                Text(
                                    bi(
                                        language,
                                        "Assalam-o-Alaikum! Welcome to our boutique...",
                                        "Assalam-o-Alaikum! Hamari shop mein khush amdeed..."
                                    )
                                )
                            },
                            maxLines = 2,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = allowedEmojis,
                            onValueChange = { allowedEmojis = it.take(40) },
                            label = { Text(bi(language, "Allowed Emojis (Optional)", "Allowed Emojis (Khali = Koi Nahi)")) },
                            placeholder = {
                                Text(bi(language, "e.g. \uD83D\uDE42\uD83C\uDF38 (empty = no emojis)", "maslan \uD83D\uDE42\uD83C\uDF38 (khali = zero emojis)"))
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("allowed_emojis_input")
                        )

                        OutlinedTextField(
                            value = botInstructions,
                            onValueChange = { botInstructions = it.take(600) },
                            label = { Text(bi(language, "Bot Behavior Rules (Optional)", "Bot Kaise Baat Kare (Optional)")) },
                            placeholder = {
                                Text(
                                    bi(
                                        language,
                                        "e.g. Delivery is Rs. 200 across Pakistan. Ask for city & address before confirming.",
                                        "maslan Delivery Rs. 200 hai. Confirm se pehle city aur address poochein."
                                    )
                                )
                            },
                            maxLines = 3,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("bot_instructions_input")
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            listOf(
                                "Roman Urdu" to "Reply in warm Roman Urdu unless customer writes pure English.",
                                "Short & Fast" to "Keep every reply concise in 1-2 short sentences with exact Rs. prices.",
                                "Ask Address" to "Always ask for full name, city, and delivery address before confirming an order."
                            ).forEach { (chipLabel, ruleText) ->
                                FilledTonalButton(
                                    onClick = {
                                        botInstructions = if (botInstructions.isBlank()) {
                                            ruleText
                                        } else if (botInstructions.contains(ruleText)) {
                                            botInstructions
                                        } else {
                                            "$botInstructions $ruleText".take(600)
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("+ $chipLabel", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        if (!profileError.isNullOrBlank()) {
                            InlineErrorBanner(message = profileError!!)
                        }

                        Button(
                            enabled = !isSavingProfile,
                            onClick = {
                                when {
                                    shopName.isBlank() -> profileError = bi(
                                        language,
                                        "Please enter your shop name.",
                                        "Apni shop ka naam likhein."
                                    )
                                    accountNumber.isBlank() -> profileError = bi(
                                        language,
                                        "Please enter your EasyPaisa, JazzCash, or Raast account number.",
                                        "Apna EasyPaisa, JazzCash ya Raast number likhein."
                                    )
                                    else -> {
                                        profileError = null
                                        if (onSaveShopSetup != null) {
                                            onSaveShopSetup(
                                                shopName,
                                                whatsappNumber,
                                                paymentMethod,
                                                accountTitle,
                                                accountNumber,
                                                greetingMessage,
                                                allowedEmojis,
                                                botInstructions,
                                                loadedProfile.botActive
                                            )
                                        } else {
                                            onSaveShopProfile(
                                                shopName,
                                                whatsappNumber,
                                                paymentMethod,
                                                accountTitle,
                                                accountNumber,
                                                greetingMessage,
                                                allowedEmojis,
                                                loadedProfile.botActive
                                            )
                                            if (botInstructions != loadedProfile.botInstructions) {
                                                onSaveBotInstructions(botInstructions)
                                            }
                                        }
                                    }
                                }
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("save_shop_profile_button")
                        ) {
                            if (isSavingProfile) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isSavingProfile) {
                                    bi(language, "Saving...", "Save ho raha hai...")
                                } else {
                                    bi(language, "Save Shop & Payment Setup", "Shop Aur Payment Setup Save Karein")
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showAddProductDialog) {
        AddCatalogProductDialog(
            language = language,
            onDismiss = { showAddProductDialog = false },
            onConfirm = { name, price, category, desc ->
                onAddProduct(name, price, category, desc)
                showAddProductDialog = false
            }
        )
    }
}

@Composable
private fun SetupChecklistPill(
    label: String,
    done: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (done) MintOnDarkBanner else Color.White.copy(alpha = 0.65f),
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (done) Color.White else Color.White.copy(alpha = 0.78f),
            fontWeight = if (done) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun CatalogProductCard(
    product: CatalogProduct,
    language: AppLanguage,
    onToggleAvailable: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (product.available) 1f else 0.72f)
            .testTag("catalog_product_card_${product.id}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.ShoppingBag, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = product.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                    ) {
                        Text(
                            text = formatPkr(product.pricePkr),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                    if (product.category.isNotBlank()) {
                        Text(
                            text = product.category,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (product.description.isNotBlank()) {
                    Text(
                        text = product.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Switch(
                    checked = product.available,
                    onCheckedChange = onToggleAvailable,
                    colors = SwitchDefaults.colors(checkedTrackColor = SafeEmerald)
                )
                Text(
                    text = if (product.available) bi(language, "In Stock", "Available") else bi(language, "Sold Out", "Khatam"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (product.available) SafeEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_product_button_${product.id}")
            ) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete product", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AddCatalogProductDialog(
    language: AppLanguage,
    onDismiss: () -> Unit,
    onConfirm: (name: String, pricePkr: Long, category: String, description: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var priceText by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = bi(language, "Add Product to Catalogue", "Catalogue Mein Cheez Add Karein"),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80); error = null },
                    label = { Text(bi(language, "Product Name *", "Product Ka Naam *")) },
                    placeholder = { Text("e.g. Pink Embroidered Lawn Suit") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().testTag("dialog_product_name")
                )
                OutlinedTextField(
                    value = priceText,
                    onValueChange = { priceText = it.filter(Char::isDigit).take(8); error = null },
                    label = { Text(bi(language, "Price in Rs. *", "Qeemat (Rs.) *")) },
                    prefix = { Text("Rs. ") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().testTag("dialog_product_price")
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it.take(40) },
                    label = { Text(bi(language, "Category (Optional)", "Category (Optional)")) },
                    placeholder = { Text("e.g. Suits, Jewelry, Baking") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it.take(200) },
                    label = { Text(bi(language, "Short Details (Sizes / Colors)", "Details (Sizes / Rang)")) },
                    maxLines = 2,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!error.isNullOrBlank()) {
                    Text(text = error!!, color = DangerCrimson, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val price = priceText.toLongOrNull() ?: 0L
                    when {
                        name.isBlank() -> error = bi(language, "Enter product name.", "Product ka naam likhein.")
                        price <= 0L -> error = bi(language, "Enter a valid price in Rs.", "Sahi qeemat likhein.")
                        else -> onConfirm(name, price, category, description)
                    }
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("dialog_product_save_button")
            ) {
                Text(bi(language, "Add Product", "Product Add Karein"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(bi(language, "Cancel", "Mansookh"))
            }
        }
    )
}
