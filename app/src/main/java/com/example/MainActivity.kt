package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.CustomerOrder
import com.example.data.OrderSource
import com.example.data.PaymentAiRepository
import com.example.data.SakhiFirestoreRepository
import com.example.data.ShopProfile
import com.example.data.WorkerAiProvider
import com.example.firebase.authStateFlow
import com.example.firebase.ensureFirebaseInitialized
import com.example.firebase.signOut
import com.example.payment.capture.PaymentMatchNotifier
import com.example.payment.capture.PaymentWatcherPrefs
import com.example.payment.capture.SmsInboxScanner
import com.example.ui.components.ConfirmPaymentSheet
import com.example.ui.components.DevPasscodeDialog
import com.example.ui.components.LanguageTogglePill
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BotLiveChatScreen
import com.example.ui.screens.BotSetupScreen
import com.example.ui.screens.DeveloperScreen
import com.example.ui.screens.KeepRunningHelpScreen
import com.example.ui.screens.PaymentsScreen
import com.example.ui.screens.PermissionsAndPrivacyScreen
import com.example.ui.screens.SampleCollectorSettingsScreen
import com.example.ui.screens.SummaryDashboardScreen
import com.example.ui.screens.VerifyPaymentScreen
import com.example.ui.theme.RoseSilkEnd
import com.example.ui.theme.RoseSilkStart
import com.example.ui.theme.SakhiSafeTheme
import com.example.util.PaymentQrGenerator
import com.example.util.bi
import com.example.viewmodel.DataUiState
import com.example.viewmodel.SakhiViewModel
import com.example.whatsapp.BotLocalCache
import com.example.whatsapp.BotUrlPolicy
import com.example.whatsapp.BridgeBehaviorConfig
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val deepLinkEvidenceIdFlow = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ensureFirebaseInitialized(this)
        deepLinkEvidenceIdFlow.value = intent?.getStringExtra(PaymentMatchNotifier.EXTRA_CONFIRM_EVIDENCE_ID)

        enableEdgeToEdge()

        setContent {
            SakhiSafeTheme {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxSize()
                ) {
                    val deepLinkEvidenceId by deepLinkEvidenceIdFlow.collectAsStateWithLifecycle()
                    SakhiSafeRoot(
                        deepLinkEvidenceId = deepLinkEvidenceId,
                        onConsumeDeepLinkEvidenceId = { deepLinkEvidenceIdFlow.value = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val evidenceId = intent.getStringExtra(PaymentMatchNotifier.EXTRA_CONFIRM_EVIDENCE_ID)
        if (!evidenceId.isNullOrBlank()) {
            deepLinkEvidenceIdFlow.value = evidenceId
        }
    }
}

private data class NavDestination(
    val titleEn: String,
    val titleUrdu: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val mainDestinations: List<NavDestination> = buildList {
    add(
        NavDestination(
            titleEn = "Summary",
            titleUrdu = "Khulasa",
            selectedIcon = Icons.Filled.AccountBalanceWallet,
            unselectedIcon = Icons.Outlined.AccountBalanceWallet,
            testTag = "nav_tab_summary"
        )
    )
    add(
        NavDestination(
            titleEn = "Payments",
            titleUrdu = "Adaigiyan",
            selectedIcon = Icons.Filled.Payments,
            unselectedIcon = Icons.Outlined.Payments,
            testTag = "nav_tab_payments"
        )
    )
    add(
        NavDestination(
            titleEn = "Bot Setup",
            titleUrdu = "Bot Setup",
            selectedIcon = Icons.Filled.SmartToy,
            unselectedIcon = Icons.Outlined.SmartToy,
            testTag = "nav_tab_bot_setup"
        )
    )
    if (BuildConfig.DEBUG) {
        add(
            NavDestination(
                titleEn = "Dev",
                titleUrdu = "Dev",
                selectedIcon = Icons.Filled.BugReport,
                unselectedIcon = Icons.Outlined.BugReport,
                testTag = "nav_tab_dev"
            )
        )
    }
}

private sealed interface ActiveOverlay {
    data object None : ActiveOverlay
    data object LiveBotChat : ActiveOverlay
    data class VerifyPayment(val order: CustomerOrder?) : ActiveOverlay
    data object KeepRunning : ActiveOverlay
    data object PermissionsPrivacy : ActiveOverlay
    data object DetectorSettings : ActiveOverlay
}

@Composable
private fun SakhiSafeRoot(
    deepLinkEvidenceId: String?,
    onConsumeDeepLinkEvidenceId: () -> Unit
) {
    val context = LocalContext.current
    val firebaseReady = remember(context) {
        FirebaseApp.getApps(context).isNotEmpty() || ensureFirebaseInitialized(context)
    }
    if (!firebaseReady) {
        AuthScreen(onAuthSuccess = { /* Firebase config unavailable */ })
        return
    }
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = { /* AuthStateListener automatically updates currentUser */ })
    } else {
        key(user.uid) {
            AuthenticatedSakhiShell(
                currentUserId = user.uid,
                userEmail = user.email,
                deepLinkEvidenceId = deepLinkEvidenceId,
                onConsumeDeepLinkEvidenceId = onConsumeDeepLinkEvidenceId
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedSakhiShell(
    currentUserId: String,
    userEmail: String?,
    deepLinkEvidenceId: String?,
    onConsumeDeepLinkEvidenceId: () -> Unit
) {
    val viewModel: SakhiViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val aiProvider = WorkerAiProvider(
                    proxyUrlProvider = {
                        BotUrlPolicy.resolveEffectiveAiProxyUrl(
                            savedUrl = BotLocalCache.readAiProxyUrl(app.applicationContext),
                            buildConfigUrl = BuildConfig.AI_PROXY_URL
                        )
                    },
                    fallbackProxyUrlProvider = {
                        BotLocalCache.readBridgeUrl(app.applicationContext)
                    }
                )
                SakhiViewModel(
                    repository = SakhiFirestoreRepository(db),
                    aiRepository = PaymentAiRepository(aiProvider),
                    currentUserId = currentUserId,
                    appContext = app.applicationContext
                )
            }
        }
    )

    val language by viewModel.language.collectAsStateWithLifecycle()
    val sandboxMode by viewModel.sandboxMode.collectAsStateWithLifecycle()
    val shopProfileState by viewModel.shopProfile.collectAsStateWithLifecycle()
    val catalogueState by viewModel.catalogue.collectAsStateWithLifecycle()
    val checkState by viewModel.checkState.collectAsStateWithLifecycle()
    val checksState by viewModel.paymentChecks.collectAsStateWithLifecycle()
    val ordersState by viewModel.orders.collectAsStateWithLifecycle()
    val evidenceState by viewModel.paymentEvidence.collectAsStateWithLifecycle()
    val watcherSettings by viewModel.watcherSettings.collectAsStateWithLifecycle()
    val isScanningSms by viewModel.isScanningSms.collectAsStateWithLifecycle()
    val flaggedState by viewModel.flaggedBuyers.collectAsStateWithLifecycle()
    val botMessages by viewModel.botChatMessages.collectAsStateWithLifecycle()
    val botReplying by viewModel.botReplying.collectAsStateWithLifecycle()
    val botError by viewModel.botError.collectAsStateWithLifecycle()
    val aiTestState by viewModel.aiTestState.collectAsStateWithLifecycle()
    val aiProxyUrl by viewModel.aiProxyUrl.collectAsStateWithLifecycle()
    val bridgeUrl by viewModel.bridgeUrl.collectAsStateWithLifecycle()
    val bridgeConfig by viewModel.bridgeConfig.collectAsStateWithLifecycle()
    val isManualBridgeUrlOverride by viewModel.isManualBridgeUrlOverride.collectAsStateWithLifecycle()
    val bridgeHealthState by viewModel.bridgeHealthState.collectAsStateWithLifecycle()
    val bridgeLiveStatus by viewModel.bridgeLiveStatus.collectAsStateWithLifecycle()
    val bridgePairingBusy by viewModel.bridgePairingBusy.collectAsStateWithLifecycle()
    val bridgePairingResult by viewModel.bridgePairingResult.collectAsStateWithLifecycle()
    val bridgeLogsState by viewModel.bridgeLogs.collectAsStateWithLifecycle()
    val bridgeTestReplyBusy by viewModel.bridgeTestReplyBusy.collectAsStateWithLifecycle()
    val bridgeTestReplyResult by viewModel.bridgeTestReplyResult.collectAsStateWithLifecycle()
    val whitelistBusy by viewModel.whitelistBusy.collectAsStateWithLifecycle()
    val botBehaviorBusy by viewModel.botBehaviorBusy.collectAsStateWithLifecycle()
    val savingShopProfile by viewModel.savingShopProfile.collectAsStateWithLifecycle()
    val paymentConfigStatus by viewModel.paymentConfigStatus.collectAsStateWithLifecycle()
    val paymentConfigBusy by viewModel.paymentConfigBusy.collectAsStateWithLifecycle()
    val snackbarMsg by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var scrollToShopAccountSignal by rememberSaveable { mutableIntStateOf(0) }
    var isDevUnlocked by remember { mutableStateOf(false) }
    var showDevPasscodeDialog by remember { mutableStateOf(false) }
    var activeOverlay by remember { mutableStateOf<ActiveOverlay>(ActiveOverlay.None) }
    var confirmSheetEvidenceId by rememberSaveable { mutableStateOf<String?>(null) }

    val navigateToTab: (Int) -> Unit = { targetIndex ->
        if (targetIndex == 3) {
            if (isDevUnlocked) {
                selectedTab = 3
            } else {
                showDevPasscodeDialog = true
            }
        } else {
            isDevUnlocked = false
            selectedTab = targetIndex
        }
    }

    if (showDevPasscodeDialog) {
        DevPasscodeDialog(
            language = language,
            onUnlockSuccess = {
                isDevUnlocked = true
                showDevPasscodeDialog = false
                selectedTab = 3
            },
            onDismiss = {
                showDevPasscodeDialog = false
            }
        )
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Bind local cache strictly to the signed-in user; keep real capture switched off until explicitly enabled
    LaunchedEffect(currentUserId) {
        BotLocalCache.migrateStaleUrlsIfNeeded(context)
        BotLocalCache.saveOwnerUid(context, currentUserId)
        BotLocalCache.refreshBridgeStatus(context)
        val settings = PaymentWatcherPrefs.refresh(context)
        if (!settings.isPaused) {
            PaymentQrGenerator.requestNotificationListenerRebind(context)
            if (SmsInboxScanner.hasReadSmsPermission(context)) {
                viewModel.trigger48hSmsCatchupScan(manualRefresh = false)
            }
        }
    }
    LaunchedEffect(deepLinkEvidenceId) {
        val targetId = deepLinkEvidenceId
        if (!targetId.isNullOrBlank()) {
            val targetEv = viewModel.findEvidenceById(targetId)
            if (targetEv != null && targetEv.isSynthetic != sandboxMode) {
                viewModel.setSandboxMode(targetEv.isSynthetic)
            }
            selectedTab = 1
            activeOverlay = ActiveOverlay.None
            confirmSheetEvidenceId = targetId
            onConsumeDeepLinkEvidenceId()
        }
    }
    LaunchedEffect(shopProfileState) {
        val profile = (shopProfileState as? DataUiState.Success)?.data ?: return@LaunchedEffect
        BotLocalCache.saveProfile(context, profile)
    }
    LaunchedEffect(catalogueState) {
        val items = (catalogueState as? DataUiState.Success)?.data ?: return@LaunchedEffect
        BotLocalCache.saveCatalogue(context, items)
    }

    LaunchedEffect(snackbarMsg) {
        val message = snackbarMsg
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearSnackbar()
        }
    }

    BackHandler(enabled = activeOverlay !is ActiveOverlay.None || selectedTab != 0) {
        if (activeOverlay !is ActiveOverlay.None) {
            if (activeOverlay is ActiveOverlay.VerifyPayment) {
                viewModel.resetCheckResult()
            }
            activeOverlay = ActiveOverlay.None
        } else {
            selectedTab = 0
        }
    }

    val confirmTargetEvidence = remember(confirmSheetEvidenceId, evidenceState, sandboxMode) {
        confirmSheetEvidenceId?.let { id -> viewModel.findEvidenceById(id) }
    }
    val ordersListForSheet = remember(ordersState, confirmTargetEvidence) {
        val base = (ordersState as? DataUiState.Success)?.data ?: emptyList()
        val ev = confirmTargetEvidence
        if (ev == null) base else base.filter { it.isSynthetic == ev.isSynthetic }
    }
    if (confirmTargetEvidence != null) {
        val evaluation = remember(confirmTargetEvidence, ordersListForSheet, watcherSettings.gracePeriodMinutes) {
            viewModel.evaluateOrderMatch(confirmTargetEvidence)
        }
        ConfirmPaymentSheet(
            language = language,
            evidence = confirmTargetEvidence,
            evaluation = evaluation,
            allOrders = ordersListForSheet,
            onConfirmMatch = { order ->
                viewModel.confirmEvidenceForOrder(confirmTargetEvidence, order)
                confirmSheetEvidenceId = null
            },
            onRejectMatch = {
                viewModel.rejectEvidenceMatch(confirmTargetEvidence)
                confirmSheetEvidenceId = null
            },
            onOpenWalletApp = { provider ->
                if (!PaymentWatcherPrefs.openWalletApp(context, provider)) {
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            bi(language, "Wallet app not installed on this phone.", "Wallet app is phone par install nahi hai.")
                        )
                    }
                }
            },
            onDismiss = { confirmSheetEvidenceId = null }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (val overlay = activeOverlay) {
                is ActiveOverlay.LiveBotChat -> {
                    val shopProfile = (shopProfileState as? DataUiState.Success)?.data ?: ShopProfile()
                    val catalogue = (catalogueState as? DataUiState.Success)?.data ?: emptyList()
                    BotLiveChatScreen(
                        language = language,
                        shopProfile = shopProfile,
                        catalogue = catalogue,
                        messages = botMessages,
                        isReplying = botReplying,
                        errorMessage = botError,
                        onSendMessage = { viewModel.sendBotTestMessage(it) },
                        onRetryLastMessage = viewModel::retryLastBotMessage,
                        onResetChat = viewModel::resetBotChat,
                        onOpenBotSetup = {
                            activeOverlay = ActiveOverlay.None
                            selectedTab = 2
                        },
                        onCreateCustomAmountOrder = viewModel::createCustomAmountOrder,
                        onVerifyOrder = { order ->
                            val resolved = viewModel.findOrderById(order.id) ?: order
                            viewModel.resetCheckResult()
                            activeOverlay = ActiveOverlay.VerifyPayment(resolved)
                        },
                        onVerifyOrderId = { orderId ->
                            val order = viewModel.findOrderById(orderId)
                            viewModel.resetCheckResult()
                            activeOverlay = ActiveOverlay.VerifyPayment(order)
                        },
                        onCopiedNotice = { msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                        },
                        onBack = {
                            activeOverlay = ActiveOverlay.None
                        }
                    )
                }

                is ActiveOverlay.VerifyPayment -> {
                    VerifyPaymentScreen(
                        language = language,
                        linkedOrder = overlay.order,
                        checkState = checkState,
                        flaggedMatchLookup = viewModel::findFlaggedMatch,
                        onAnalyzeScreenshot = viewModel::analyzeScreenshot,
                        onAnalyzeSms = viewModel::analyzeSms,
                        onSaveCheck = viewModel::saveCurrentAnalysis,
                        onApplyToLinkedOrder = viewModel::applyVerifiedPaymentToOrder,
                        onCreateOrderFromIncomplete = { result ->
                            viewModel.createOrder(
                                customerName = result.senderName.ifBlank { "Customer" },
                                customerPhone = result.senderPhone,
                                itemNote = "${result.provider} Order",
                                totalAmount = result.expectedAmount.coerceAtLeast(1L),
                                paidAmount = result.detectedAmount.coerceAtMost(result.expectedAmount),
                                source = OrderSource.MANUAL
                            )
                        },
                        onFlagScammer = viewModel::flagBuyer,
                        onUnflagBuyer = viewModel::deleteFlaggedBuyer,
                        onResetResult = viewModel::resetCheckResult,
                        onBack = {
                            viewModel.resetCheckResult()
                            activeOverlay = ActiveOverlay.None
                        }
                    )
                }

                is ActiveOverlay.KeepRunning -> {
                    KeepRunningHelpScreen(
                        language = language,
                        onBack = { activeOverlay = ActiveOverlay.None }
                    )
                }

                is ActiveOverlay.PermissionsPrivacy -> {
                    PermissionsAndPrivacyScreen(
                        language = language,
                        settings = watcherSettings,
                        onTogglePause = viewModel::setWatcherPaused,
                        onDeleteAllEvidence = viewModel::deleteAllPaymentEvidence,
                        onSmsPermissionGranted = {
                            viewModel.trigger48hSmsCatchupScan(manualRefresh = true)
                        },
                        onBack = { activeOverlay = ActiveOverlay.None }
                    )
                }

                is ActiveOverlay.DetectorSettings -> {
                    SampleCollectorSettingsScreen(
                        language = language,
                        settings = watcherSettings,
                        onToggleSampleCollector = viewModel::setSampleCollectorEnabled,
                        onToggleAiFallback = viewModel::setAiFallbackEnabled,
                        onDeleteSample = viewModel::deleteCollectorSample,
                        onClearSamples = viewModel::clearCollectorSamples,
                        onExportSamplesTxt = viewModel::exportCollectorSamplesTxt,
                        onAddSmsSender = viewModel::addCustomSmsSender,
                        onRemoveSmsSender = viewModel::removeCustomSmsSender,
                        onResetSmsSenders = viewModel::resetDefaultSmsSenders,
                        onToggleBankApp = viewModel::toggleCustomBankPackage,
                        onSetOrderExpiryHours = viewModel::setOrderExpiryHours,
                        onSetGraceMinutes = viewModel::setGracePeriodMinutes,
                        onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                        onOpenDevTools = if (BuildConfig.DEBUG) {
                            {
                                activeOverlay = ActiveOverlay.None
                                navigateToTab(3)
                            }
                        } else {
                            null
                        },
                        onBack = { activeOverlay = ActiveOverlay.None }
                    )
                }

                ActiveOverlay.None -> {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val useNavigationRail = maxWidth >= 600.dp
                        val compactIconsOnly = !useNavigationRail && maxWidth < 400.dp && mainDestinations.size >= 4

                        Scaffold(
                            topBar = {
                                Column {
                                    CenterAlignedTopAppBar(
                                        windowInsets = if (sandboxMode) WindowInsets(0, 0, 0, 0) else TopAppBarDefaults.windowInsets,
                                        title = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier
                                                        .size(32.dp)
                                                        .clip(CircleShape)
                                                        .background(Brush.linearGradient(listOf(RoseSilkStart, RoseSilkEnd)))
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.Shield,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                Text(
                                                    text = "Seller Shield",
                                                    style = MaterialTheme.typography.titleLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        },
                                        actions = {
                                            LanguageTogglePill(
                                                language = language,
                                                onToggle = { viewModel.toggleLanguage() },
                                                modifier = Modifier.padding(end = 10.dp)
                                            )
                                        },
                                        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                                            containerColor = MaterialTheme.colorScheme.background
                                        )
                                    )
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                    )
                                }
                            },
                            bottomBar = {
                                if (!useNavigationRail) {
                                    Column {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                                        )
                                        NavigationBar(
                                            containerColor = MaterialTheme.colorScheme.surface,
                                            tonalElevation = 0.dp,
                                            windowInsets = WindowInsets.navigationBars
                                        ) {
                                            mainDestinations.forEachIndexed { index, dest ->
                                                val selected = selectedTab == index
                                                NavigationBarItem(
                                                    selected = selected,
                                                    onClick = {
                                                        navigateToTab(index)
                                                    },
                                                    icon = {
                                                        Icon(
                                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                            contentDescription = bi(language, dest.titleEn, dest.titleUrdu)
                                                        )
                                                    },
                                                    label = if (compactIconsOnly) {
                                                        null
                                                    } else {
                                                        {
                                                            Text(
                                                                text = bi(language, dest.titleEn, dest.titleUrdu),
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    },
                                                    alwaysShowLabel = !compactIconsOnly,
                                                    colors = NavigationBarItemDefaults.colors(
                                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                                    ),
                                                    modifier = Modifier.testTag(dest.testTag)
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                            containerColor = MaterialTheme.colorScheme.background
                        ) { innerPadding ->
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            ) {
                                if (useNavigationRail) {
                                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                                        mainDestinations.forEachIndexed { index, dest ->
                                            val selected = selectedTab == index
                                            NavigationRailItem(
                                                selected = selected,
                                                onClick = {
                                                    navigateToTab(index)
                                                },
                                                icon = {
                                                    Icon(
                                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                        contentDescription = bi(language, dest.titleEn, dest.titleUrdu)
                                                    )
                                                },
                                                label = {
                                                    Text(
                                                        text = bi(language, dest.titleEn, dest.titleUrdu),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                colors = NavigationRailItemDefaults.colors(
                                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                                ),
                                                modifier = Modifier.testTag(dest.testTag)
                                            )
                                        }
                                    }
                                }

                                Box(modifier = Modifier.weight(1f)) {
                                    Crossfade(
                                        targetState = selectedTab,
                                        label = "main_tab_crossfade"
                                    ) { tab ->
                                        val activeShopProfile = (shopProfileState as? DataUiState.Success)?.data ?: ShopProfile()
                                        when (tab) {
                                            0 -> SummaryDashboardScreen(
                                                language = language,
                                                userEmail = userEmail,
                                                shopProfileState = shopProfileState,
                                                ordersState = ordersState,
                                                checksState = checksState,
                                                flaggedState = flaggedState,
                                                onOpenVerifyPayment = { order ->
                                                    viewModel.resetCheckResult()
                                                    activeOverlay = ActiveOverlay.VerifyPayment(order)
                                                },
                                                onOpenBotSetup = { selectedTab = 2 },
                                                onEditShopAccount = {
                                                    scrollToShopAccountSignal++
                                                    selectedTab = 2
                                                },
                                                onDeleteCheck = viewModel::deletePaymentCheck,
                                                onFlagBuyer = viewModel::flagBuyer,
                                                onDeleteFlaggedBuyer = viewModel::deleteFlaggedBuyer,
                                                onSignOutClick = {
                                                    viewModel.disconnectAndSignOut {
                                                        PaymentWatcherPrefs.clearLocalEvidenceAndWarnings(context)
                                                        signOut(credentialManager = credentialManager, scope = scope, context = context)
                                                    }
                                                }
                                            )
                                            1 -> PaymentsScreen(
                                                language = language,
                                                shopProfile = activeShopProfile,
                                                ordersState = ordersState,
                                                evidenceState = evidenceState,
                                                watcherSettings = watcherSettings,
                                                isScanningSms = isScanningSms,
                                                evaluateMatch = viewModel::evaluateOrderMatch,
                                                onPullRefreshScan = {
                                                    viewModel.trigger48hSmsCatchupScan(manualRefresh = true)
                                                },
                                                onTogglePause = viewModel::setWatcherPaused,
                                                onOpenEvidenceConfirm = { ev ->
                                                    confirmSheetEvidenceId = ev.id
                                                },
                                                onOpenVerifyPayment = { order ->
                                                    viewModel.resetCheckResult()
                                                    activeOverlay = ActiveOverlay.VerifyPayment(order)
                                                },
                                                onCreateManualOrder = { name, phone, item, total, paid ->
                                                    viewModel.createOrder(name, phone, item, total, paid, OrderSource.MANUAL)
                                                },
                                                onRecordOrderPayment = { order, amt ->
                                                    viewModel.recordOrderPayment(order, amt, markVerified = false)
                                                },
                                                onDeleteOrder = viewModel::deleteOrder,
                                                onMarkOrderDisputed = viewModel::markOrderDisputed,
                                                onDismissFakeAlert = viewModel::dismissFakeAlertWarning,
                                                onOpenKeepRunning = { activeOverlay = ActiveOverlay.KeepRunning },
                                                onOpenPermissionsPrivacy = { activeOverlay = ActiveOverlay.PermissionsPrivacy },
                                                onOpenDetectorSettings = { activeOverlay = ActiveOverlay.DetectorSettings },
                                                onShowMessage = { msg ->
                                                    scope.launch { snackbarHostState.showSnackbar(msg) }
                                                },
                                                flaggedBuyers = (flaggedState as? DataUiState.Success)?.data ?: emptyList(),
                                                onUnflagBuyer = viewModel::deleteFlaggedBuyer,
                                                onUnflagOrder = viewModel::unflagOrder
                                            )
                                            2 -> BotSetupScreen(
                                                language = language,
                                                shopProfileState = shopProfileState,
                                                catalogueState = catalogueState,
                                                bridgeHealthState = bridgeHealthState,
                                                bridgeLiveStatus = bridgeLiveStatus,
                                                canScanQr = BotUrlPolicy.isBridgeConfigured(bridgeUrl, BuildConfig.DEBUG),
                                                bridgePairingBusy = bridgePairingBusy,
                                                bridgePairingResult = bridgePairingResult,
                                                onRefreshBridgeStatus = viewModel::refreshBridgeStatus,
                                                onRequestBridgeQr = { viewModel.requestBridgeQr(false) },
                                                onRefreshBridgeQr = { viewModel.requestBridgeQr(true) },
                                                onClearBridgePairingResult = viewModel::clearBridgePairingResult,
                                                onSaveBotInstructions = viewModel::saveBotInstructions,
                                                isSavingProfile = savingShopProfile,
                                                scrollToShopSignal = scrollToShopAccountSignal,
                                                onSaveShopSetup = { shopName, waNum, method, title, accNum, greeting, emojis, instructions, botActive ->
                                                    viewModel.saveShopProfile(
                                                        shopName = shopName,
                                                        whatsappNumber = waNum,
                                                        paymentMethod = method,
                                                        accountTitle = title,
                                                        accountNumber = accNum,
                                                        greetingMessage = greeting,
                                                        allowedEmojis = emojis,
                                                        botActive = botActive,
                                                        botInstructions = instructions
                                                    )
                                                },
                                                onSaveShopProfile = viewModel::saveShopProfile,
                                                onToggleBotActive = viewModel::toggleBotActive,
                                                onAddProduct = viewModel::addCatalogProduct,
                                                onToggleProductAvailability = viewModel::toggleProductAvailability,
                                                onDeleteProduct = viewModel::deleteCatalogProduct,
                                                onShowMessage = { msg ->
                                                    scope.launch { snackbarHostState.showSnackbar(msg) }
                                                }
                                            )
                                            else -> if (BuildConfig.DEBUG && isDevUnlocked) {
                                                DeveloperScreen(
                                                    language = language,
                                                    aiProxyUrl = aiProxyUrl,
                                                    aiTestState = aiTestState,
                                                    bridgeUrl = bridgeUrl,
                                                    bridgeHealthState = bridgeHealthState,
                                                    bridgeConfig = bridgeConfig,
                                                    isManualBridgeUrlOverride = isManualBridgeUrlOverride,
                                                    bridgeLiveStatus = bridgeLiveStatus,
                                                    bridgePairingBusy = bridgePairingBusy,
                                                    bridgePairingResult = bridgePairingResult,
                                                    bridgeLogsState = bridgeLogsState,
                                                    bridgeTestReplyBusy = bridgeTestReplyBusy,
                                                    bridgeTestReplyResult = bridgeTestReplyResult,
                                                    whitelistedNumbers = activeShopProfile.whitelistedNumbers,
                                                    whitelistBusy = whitelistBusy,
                                                    behaviorConfig = BridgeBehaviorConfig(
                                                        botInstructions = activeShopProfile.botInstructions,
                                                        dailyCap = bridgeLiveStatus?.dailyCap ?: activeShopProfile.botDailyCap,
                                                        repliesPerMinCap = bridgeLiveStatus?.repliesPerMinCap ?: activeShopProfile.botRepliesPerMin,
                                                        customerHourlyCap = bridgeLiveStatus?.customerHourlyCap ?: activeShopProfile.botCustomerHourlyCap,
                                                        delayMinMs = bridgeLiveStatus?.delayMinMs ?: activeShopProfile.botDelayMinMs,
                                                        delayMaxMs = bridgeLiveStatus?.delayMaxMs ?: activeShopProfile.botDelayMaxMs
                                                    ),
                                                    behaviorBusy = botBehaviorBusy,
                                                    paymentConfigStatus = paymentConfigStatus,
                                                    paymentConfigBusy = paymentConfigBusy,
                                                    profileBotActive = activeShopProfile.botActive,
                                                    defaultWhatsappNumber = activeShopProfile.whatsappNumber,
                                                    onTestAiConnection = viewModel::testAiConnection,
                                                    onSaveAiProxyUrl = viewModel::saveAiProxyUrl,
                                                    onResetAiProxyUrl = viewModel::resetAiProxyUrl,
                                                    onSaveBridgeUrl = viewModel::saveBridgeUrl,
                                                    onClearBridgeUrl = viewModel::clearBridgeUrl,
                                                    onUseAutomaticBridgeUrl = viewModel::useAutomaticBridgeUrl,
                                                    onCheckBridgeHealth = viewModel::checkBridgeHealth,
                                                    onRefreshBridgeStatus = viewModel::refreshBridgeStatus,
                                                    onConnectBridge = viewModel::connectBridge,
                                                    onRequestBridgePairingCode = viewModel::requestBridgePairingCode,
                                                    onRequestBridgeQr = { viewModel.requestBridgeQr(false) },
                                                    onRefreshBridgeQr = { viewModel.requestBridgeQr(true) },
                                                    onDisconnectBridge = viewModel::disconnectBridge,
                                                    onResetBridgeSession = viewModel::resetBridgeSession,
                                                    onClearBridgePairingResult = viewModel::clearBridgePairingResult,
                                                    onSendTestReply = viewModel::sendBridgeTestReply,
                                                    onClearBridgeLogs = viewModel::clearBridgeLogs,
                                                    onAddWhitelistedNumber = viewModel::addWhitelistedNumber,
                                                    onRemoveWhitelistedNumber = viewModel::removeWhitelistedNumber,
                                                    onUpdateBotBehavior = viewModel::updateBotBehavior,
                                                    onSavePaymentConfig = viewModel::saveBridgePaymentConfig,
                                                    onShowMessage = { msg ->
                                                        scope.launch { snackbarHostState.showSnackbar(msg) }
                                                    }
                                                )
                                            } else {
                                                SummaryDashboardScreen(
                                                    language = language,
                                                    userEmail = userEmail,
                                                    shopProfileState = shopProfileState,
                                                    ordersState = ordersState,
                                                    checksState = checksState,
                                                    flaggedState = flaggedState,
                                                    onOpenVerifyPayment = { order ->
                                                        viewModel.resetCheckResult()
                                                        activeOverlay = ActiveOverlay.VerifyPayment(order)
                                                    },
                                                    onOpenBotSetup = { selectedTab = 2 },
                                                    onDeleteCheck = viewModel::deletePaymentCheck,
                                                    onFlagBuyer = viewModel::flagBuyer,
                                                    onDeleteFlaggedBuyer = viewModel::deleteFlaggedBuyer,
                                                    onSignOutClick = {
                                                        viewModel.disconnectAndSignOut {
                                                            PaymentWatcherPrefs.clearLocalEvidenceAndWarnings(context)
                                                            signOut(credentialManager = credentialManager, scope = scope, context = context)
                                                        }
                                                    }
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
        }
    }
}
