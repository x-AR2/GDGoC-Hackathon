package com.example.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.AiConnectionTestResult
import com.example.data.AnalysisResult
import com.example.data.AppLanguage
import com.example.data.BotChatMessage
import com.example.data.BridgeConfig
import com.example.data.BridgeLogEvent
import com.example.data.CatalogProduct
import com.example.data.CustomerOrder
import com.example.data.EvidenceStrength
import com.example.data.FlaggedBuyer
import com.example.data.MatchState
import com.example.data.OrderSource
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.ParserConfidence
import com.example.data.PaymentAiRepository
import com.example.data.PaymentCheck
import com.example.data.PaymentEvidence
import com.example.data.PaymentMethod
import com.example.data.PaymentVerdict
import com.example.data.SAKHI_BOT_LOG_TAG
import com.example.data.SakhiFirestoreRepository
import com.example.data.ScamReason
import com.example.data.ShopProfile
import com.example.data.VisionUnavailableException
import com.example.data.toMatcherSnapshot
import com.example.payment.capture.PaymentCaptureCoordinator
import com.example.payment.capture.PaymentMatchNotifier
import com.example.payment.capture.PaymentWatcherPrefs
import com.example.payment.capture.PaymentWatcherSettings
import com.example.payment.capture.RawEvidenceInput
import com.example.payment.capture.ReceiptSource
import com.example.payment.capture.SimulatorSource
import com.example.payment.capture.SmsInboxScanner
import com.example.payment.matcher.EvidenceSnapshot
import com.example.payment.matcher.MatchEvaluation
import com.example.payment.matcher.MatchOutcomeType
import com.example.payment.matcher.PaymentEvidenceMatcher
import com.example.payment.parser.ParsedPaymentResult
import com.example.payment.parser.PaymentDirection
import com.example.payment.parser.TextNormalizerAndHasher
import com.example.util.PaymentQrGenerator
import com.example.util.SakhiOutputSanitizer
import com.example.whatsapp.BotLocalCache
import com.example.whatsapp.BotUrlPolicy
import com.example.whatsapp.BridgeBehaviorConfig
import com.example.whatsapp.BridgeHealthClient
import com.example.whatsapp.BridgeHealthState
import com.example.whatsapp.BridgePairingResult
import com.example.whatsapp.BridgePaymentConfigStatus
import com.example.whatsapp.BridgeStatusSnapshot
import com.example.whatsapp.BridgeTestReplyResult
import com.example.whatsapp.WhatsAppInstallStore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import com.example.data.EvidenceSource as EvidenceChannel

sealed interface DataUiState<out T> {
    data object Loading : DataUiState<Nothing>
    data class Success<T>(val data: T) : DataUiState<T>
    data class Error(val message: String) : DataUiState<Nothing>
}

sealed interface CheckUiState {
    data object Idle : CheckUiState
    data object Analyzing : CheckUiState
    data class ResultReady(val result: AnalysisResult) : CheckUiState
    data class Error(val message: String, val visionUnavailable: Boolean = false) : CheckUiState
}

sealed interface AiTestUiState {
    data object Idle : AiTestUiState
    data object Testing : AiTestUiState
    data class Completed(val result: AiConnectionTestResult) : AiTestUiState
}

enum class SimulationScenario(
    val id: String,
    val titleEn: String,
    val titleUrdu: String,
    val summaryEn: String,
    val expectedOutcomeLabel: String,
    val expectedTrustLabel: String
) {
    EXACT_PAYMENT(
        id = "exact_payment",
        titleEn = "Exact payment",
        titleUrdu = "Puri rakam",
        summaryEn = "Wallet notification matches pending order amount and sender.",
        expectedOutcomeLabel = "MATCHED",
        expectedTrustLabel = "VERIFIED"
    ),
    PARTIAL_PAYMENT(
        id = "partial",
        titleEn = "Partial",
        titleUrdu = "Adhi rakam",
        summaryEn = "Buyer sends less than remaining order balance.",
        expectedOutcomeLabel = "PARTIAL",
        expectedTrustLabel = "UNCONFIRMED"
    ),
    OVERPAID(
        id = "overpaid",
        titleEn = "Overpaid",
        titleUrdu = "Zyada rakam",
        summaryEn = "Buyer sends more than the remaining order balance.",
        expectedOutcomeLabel = "OVERPAID",
        expectedTrustLabel = "UNCONFIRMED"
    ),
    LATE_AFTER_EXPIRY(
        id = "late_after_expiry",
        titleEn = "Late after expiry",
        titleUrdu = "Waqt khatam hone ke baad",
        summaryEn = "Payment arrives after order expiry plus grace window.",
        expectedOutcomeLabel = "NO_MATCH",
        expectedTrustLabel = "UNCONFIRMED"
    ),
    WRONG_AMOUNT(
        id = "wrong_amount",
        titleEn = "Wrong amount",
        titleUrdu = "Ghalat rakam",
        summaryEn = "Mismatched payment amount checked against expected order balance.",
        expectedOutcomeLabel = "PARTIAL / OVERPAID",
        expectedTrustLabel = "UNCONFIRMED"
    ),
    DUPLICATE_TID(
        id = "duplicate_tid",
        titleEn = "Duplicate TID",
        titleUrdu = "Purana TID dobara",
        summaryEn = "Reused Transaction ID already confirmed on another order.",
        expectedOutcomeLabel = "RED_FLAG",
        expectedTrustLabel = "RED_FLAG"
    ),
    SMS_AND_NOTIFICATION(
        id = "sms_and_notification",
        titleEn = "SMS + Notification",
        titleUrdu = "SMS aur Notification dono",
        summaryEn = "Same payment arrives as SMS (MEDIUM) then Notification (STRONG) and merges.",
        expectedOutcomeLabel = "MATCHED (MERGED)",
        expectedTrustLabel = "VERIFIED"
    ),
    FAKE_RECEIPT_MISSING_TID(
        id = "fake_receipt_missing_tid",
        titleEn = "Fake receipt (missing TID)",
        titleUrdu = "Jaali receipt (TID phone par nahi)",
        summaryEn = "Receipt claims a TID that never arrived on your phone.",
        expectedOutcomeLabel = "RED_FLAG",
        expectedTrustLabel = "RED_FLAG"
    ),
    PERSONAL_03XX_SMS(
        id = "personal_03xx_sms",
        titleEn = "SMS from 03XX number",
        titleUrdu = "03XX personal SMS",
        summaryEn = "Payment text sent from a personal mobile number instead of 3737/8558.",
        expectedOutcomeLabel = "RED_FLAG",
        expectedTrustLabel = "RED_FLAG"
    ),
    TWO_ORDERS_SAME_AMOUNT(
        id = "two_orders_same_amount",
        titleEn = "Two orders same amount",
        titleUrdu = "Ek hi rakam ke 2 orders",
        summaryEn = "Two open orders share the exact same balance; asks seller to choose.",
        expectedOutcomeLabel = "AMBIGUOUS",
        expectedTrustLabel = "UNCONFIRMED"
    )
}

data class SimulationRunResult(
    val scenario: SimulationScenario,
    val outcomeLabel: String,
    val trustLevel: OrderTrustLevel,
    val detailMessage: String,
    val evidenceId: String? = null
)

data class SimulatedBuyerReplyState(
    val busy: Boolean = false,
    val customerMessage: String = "",
    val replyText: String = "",
    val createdOrderRef: String = "",
    val orderAmountPkr: Long = 0L,
    val error: String = ""
)

class SakhiViewModel(
    private val repository: SakhiFirestoreRepository,
    private val aiRepository: PaymentAiRepository,
    private val currentUserId: String,
    private val appContext: Context? = null
) : ViewModel() {

    private var lastBotMessageText: String? = null
    private var bridgePairingPollJob: Job? = null
    private var heartbeatLoopJob: Job? = null
    private var reconciledUnpairedBotActive = false
    private val bridgeHealthClient = BridgeHealthClient()

    private val _language = MutableStateFlow(AppLanguage.ENGLISH)
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    private val _sandboxMode = MutableStateFlow(false)
    val sandboxMode: StateFlow<Boolean> = _sandboxMode.asStateFlow()

    private val _checkState = MutableStateFlow<CheckUiState>(CheckUiState.Idle)
    val checkState: StateFlow<CheckUiState> = _checkState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _botChatMessages = MutableStateFlow<List<BotChatMessage>>(emptyList())
    val botChatMessages: StateFlow<List<BotChatMessage>> = _botChatMessages.asStateFlow()

    private val _botReplying = MutableStateFlow(false)
    val botReplying: StateFlow<Boolean> = _botReplying.asStateFlow()

    private val _botError = MutableStateFlow<String?>(null)
    val botError: StateFlow<String?> = _botError.asStateFlow()

    private val _aiTestState = MutableStateFlow<AiTestUiState>(AiTestUiState.Idle)
    val aiTestState: StateFlow<AiTestUiState> = _aiTestState.asStateFlow()

    private val _aiProxyUrl = MutableStateFlow(
        appContext?.let {
            BotLocalCache.migrateStaleUrlsIfNeeded(it)
            BotUrlPolicy.resolveEffectiveAiProxyUrl(
                savedUrl = BotLocalCache.readAiProxyUrl(it),
                buildConfigUrl = BuildConfig.AI_PROXY_URL
            )
        } ?: BotUrlPolicy.defaultAiProxyUrl(BuildConfig.AI_PROXY_URL)
    )
    val aiProxyUrl: StateFlow<String> = _aiProxyUrl.asStateFlow()

    private val _manualBridgeUrl = MutableStateFlow(
        appContext?.let {
            BotLocalCache.migrateStaleUrlsIfNeeded(it)
            WhatsAppInstallStore.readBridgeUrl(it)
        } ?: ""
    )

    val bridgeConfig: StateFlow<BridgeConfig> =
        repository.observeBridgeConfig()
            .catch { emit(BridgeConfig()) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = BridgeConfig()
            )

    val isManualBridgeUrlOverride: StateFlow<Boolean> =
        _manualBridgeUrl
            .map { it.isNotBlank() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = _manualBridgeUrl.value.isNotBlank()
            )

    val bridgeUrl: StateFlow<String> =
        combine(_manualBridgeUrl, bridgeConfig) { manual, autoConfig ->
            val manualTrimmed = manual.trim()
            if (manualTrimmed.isNotBlank()) {
                manualTrimmed
            } else {
                BotUrlPolicy.validateBridgeUrlInput(autoConfig.url, BuildConfig.DEBUG).normalizedUrl
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = _manualBridgeUrl.value
        )

    private val _bridgeHealthState = MutableStateFlow<BridgeHealthState>(BridgeHealthState.NotConfigured)
    val bridgeHealthState: StateFlow<BridgeHealthState> = _bridgeHealthState.asStateFlow()

    private val _bridgeLiveStatus = MutableStateFlow<BridgeStatusSnapshot?>(null)
    val bridgeLiveStatus: StateFlow<BridgeStatusSnapshot?> = _bridgeLiveStatus.asStateFlow()

    private val _bridgePairingBusy = MutableStateFlow(false)
    val bridgePairingBusy: StateFlow<Boolean> = _bridgePairingBusy.asStateFlow()

    private val _bridgePairingResult = MutableStateFlow<BridgePairingResult?>(null)
    val bridgePairingResult: StateFlow<BridgePairingResult?> = _bridgePairingResult.asStateFlow()

    private val _bridgeTestReplyBusy = MutableStateFlow(false)
    val bridgeTestReplyBusy: StateFlow<Boolean> = _bridgeTestReplyBusy.asStateFlow()

    private val _bridgeTestReplyResult = MutableStateFlow<BridgeTestReplyResult?>(null)
    val bridgeTestReplyResult: StateFlow<BridgeTestReplyResult?> = _bridgeTestReplyResult.asStateFlow()

    private val _whitelistBusy = MutableStateFlow(false)
    val whitelistBusy: StateFlow<Boolean> = _whitelistBusy.asStateFlow()

    private val _botBehaviorBusy = MutableStateFlow(false)
    val botBehaviorBusy: StateFlow<Boolean> = _botBehaviorBusy.asStateFlow()

    private val _savingShopProfile = MutableStateFlow(false)
    val savingShopProfile: StateFlow<Boolean> = _savingShopProfile.asStateFlow()

    private val _paymentConfigStatus = MutableStateFlow<BridgePaymentConfigStatus?>(null)
    val paymentConfigStatus: StateFlow<BridgePaymentConfigStatus?> = _paymentConfigStatus.asStateFlow()

    private val _paymentConfigBusy = MutableStateFlow(false)
    val paymentConfigBusy: StateFlow<Boolean> = _paymentConfigBusy.asStateFlow()

    private val _clearedBridgeLogsBeforeMs = MutableStateFlow(0L)

    private val _safetyNoticeAccepted = MutableStateFlow(
        appContext?.let { BotLocalCache.readSafetyNoticeAccepted(it) } ?: false
    )
    val safetyNoticeAccepted: StateFlow<Boolean> = _safetyNoticeAccepted.asStateFlow()

    private val _simulationBusy = MutableStateFlow(false)
    val simulationBusy: StateFlow<Boolean> = _simulationBusy.asStateFlow()

    private val _lastSimulationResult = MutableStateFlow<SimulationRunResult?>(null)
    val lastSimulationResult: StateFlow<SimulationRunResult?> = _lastSimulationResult.asStateFlow()

    private val _simBuyerState = MutableStateFlow(SimulatedBuyerReplyState())
    val simBuyerState: StateFlow<SimulatedBuyerReplyState> = _simBuyerState.asStateFlow()

    val shopProfile: StateFlow<DataUiState<ShopProfile>> =
        repository.observeShopProfile(currentUserId)
            .map<ShopProfile, DataUiState<ShopProfile>> { DataUiState.Success(it) }
            .catch { error -> emitFirestoreError(error, "Unable to load shop profile.") }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = DataUiState.Loading
            )

    val catalogue: StateFlow<DataUiState<List<CatalogProduct>>> =
        repository.observeCatalogue(currentUserId)
            .map<List<CatalogProduct>, DataUiState<List<CatalogProduct>>> { DataUiState.Success(it) }
            .catch { error -> emitFirestoreError(error, "Unable to load product catalogue.") }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = DataUiState.Loading
            )

    private val rawPaymentChecks: StateFlow<DataUiState<List<PaymentCheck>>> =
        repository.observePaymentChecks(currentUserId)
            .map<List<PaymentCheck>, DataUiState<List<PaymentCheck>>> { DataUiState.Success(it) }
            .catch { error -> emitFirestoreError(error, "Unable to load saved checks.") }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = DataUiState.Loading
            )

    private val rawOrders: StateFlow<DataUiState<List<CustomerOrder>>> =
        repository.observeOrders(currentUserId)
            .map<List<CustomerOrder>, DataUiState<List<CustomerOrder>>> { DataUiState.Success(it) }
            .catch { error -> emitFirestoreError(error, "Unable to load transactions.") }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = DataUiState.Loading
            )

    private val rawPaymentEvidence: StateFlow<DataUiState<List<PaymentEvidence>>> =
        repository.observePaymentEvidence(currentUserId)
            .map<List<PaymentEvidence>, DataUiState<List<PaymentEvidence>>> { DataUiState.Success(it) }
            .catch { error -> emitFirestoreError(error, "Unable to load payment evidence.") }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = DataUiState.Loading
            )

    val paymentChecks: StateFlow<DataUiState<List<PaymentCheck>>> =
        combine(rawPaymentChecks, _sandboxMode) { state, isSandbox ->
            when (state) {
                is DataUiState.Success -> DataUiState.Success(state.data.filter { it.isSynthetic == isSandbox })
                else -> state
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = DataUiState.Loading
        )

    val orders: StateFlow<DataUiState<List<CustomerOrder>>> =
        combine(rawOrders, _sandboxMode) { state, isSandbox ->
            when (state) {
                is DataUiState.Success -> DataUiState.Success(state.data.filter { it.isSynthetic == isSandbox })
                else -> state
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = DataUiState.Loading
        )

    val paymentEvidence: StateFlow<DataUiState<List<PaymentEvidence>>> =
        combine(rawPaymentEvidence, _sandboxMode) { state, isSandbox ->
            when (state) {
                is DataUiState.Success -> DataUiState.Success(state.data.filter { it.isSynthetic == isSandbox })
                else -> state
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = DataUiState.Loading
        )

    val sandboxOrders: StateFlow<List<CustomerOrder>> =
        rawOrders.map { state ->
            (state as? DataUiState.Success)?.data?.filter { it.isSynthetic } ?: emptyList()
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )

    val sandboxEvidence: StateFlow<List<PaymentEvidence>> =
        rawPaymentEvidence.map { state ->
            (state as? DataUiState.Success)?.data?.filter { it.isSynthetic } ?: emptyList()
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )

    val watcherSettings: StateFlow<PaymentWatcherSettings> = PaymentWatcherPrefs.settings

    private val _isScanningSms = MutableStateFlow(false)
    val isScanningSms: StateFlow<Boolean> = _isScanningSms.asStateFlow()

    init {
        appContext?.let { ctx ->
            PaymentWatcherPrefs.refresh(ctx)
            WhatsAppInstallStore.getOrCreateInstallId(ctx)
        }
        viewModelScope.launch {
            var lastCheckedUrl: String? = null
            bridgeUrl.collect { effectiveUrl ->
                if (effectiveUrl == lastCheckedUrl) return@collect
                lastCheckedUrl = effectiveUrl
                bridgePairingPollJob?.cancel()
                _bridgePairingResult.value = null
                _bridgeLiveStatus.value = null
                if (BotUrlPolicy.isBridgeConfigured(effectiveUrl, BuildConfig.DEBUG)) {
                    checkBridgeHealth(effectiveUrl)
                } else {
                    _bridgeHealthState.value = BridgeHealthState.NotConfigured
                }
            }
        }
        startPeriodicHeartbeatLoop()
        reconcileFirestoreBotActiveOnFreshInstall()
        observePaidOrderNotifications()
    }

    private fun observePaidOrderNotifications() {
        val ctx = appContext ?: return
        viewModelScope.launch {
            var initialized = false
            val seenStatusByOrderId = mutableMapOf<String, OrderStatus>()
            val notifiedPaidOrderIds = mutableSetOf<String>()
            rawOrders.collect { state ->
                if (state !is DataUiState.Success) return@collect
                val list = state.data
                if (!initialized) {
                    list.forEach { order ->
                        if (order.id.isNotBlank()) {
                            seenStatusByOrderId[order.id] = order.parsedStatus
                        }
                    }
                    initialized = true
                    return@collect
                }
                val sandboxActive = _sandboxMode.value
                list.forEach { order ->
                    val id = order.id
                    if (id.isBlank()) return@forEach
                    val currentStatus = order.parsedStatus
                    val prevStatus = seenStatusByOrderId[id]
                    val becamePaid = currentStatus == OrderStatus.PAID && prevStatus != OrderStatus.PAID
                    if (becamePaid &&
                        !notifiedPaidOrderIds.contains(id) &&
                        (!order.isSynthetic || sandboxActive)
                    ) {
                        notifiedPaidOrderIds.add(id)
                        PaymentMatchNotifier.notifyOrderPaymentConfirmed(ctx.applicationContext, order)
                    }
                    seenStatusByOrderId[id] = currentStatus
                }
            }
        }
    }

    private fun currentInstallId(): String =
        appContext?.let { WhatsAppInstallStore.getOrCreateInstallId(it) }.orEmpty()

    private fun reconcileFirestoreBotActiveOnFreshInstall() {
        val ctx = appContext ?: return
        viewModelScope.launch {
            shopProfile.collect { state ->
                if (state !is DataUiState.Success || reconciledUnpairedBotActive) return@collect
                reconciledUnpairedBotActive = true
                val hasSetup = WhatsAppInstallStore.hasConfiguredSetupForUid(ctx, currentUserId)
                if (state.data.botActive && !hasSetup) {
                    runCatching { repository.setBotActive(false) }
                }
            }
        }
    }

    private fun startPeriodicHeartbeatLoop() {
        heartbeatLoopJob?.cancel()
        heartbeatLoopJob = viewModelScope.launch {
            while (isActive) {
                sendBridgeHeartbeatIfPaired(force = false)
                delay(HEARTBEAT_INTERVAL_MS)
            }
        }
    }

    fun onAppResumed() {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.refresh(ctx)
        BotLocalCache.refreshBridgeStatus(ctx)
        if (BotUrlPolicy.isBridgeConfigured(bridgeUrl.value, BuildConfig.DEBUG)) {
            refreshBridgeStatus()
            viewModelScope.launch { sendBridgeHeartbeatIfPaired(force = false) }
        }
    }

    private suspend fun sendBridgeHeartbeatIfPaired(force: Boolean = false) {
        val ctx = appContext ?: return
        val url = bridgeUrl.value
        if (!BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) return
        val installState = WhatsAppInstallStore.readState(ctx)
        val liveConnected = _bridgeLiveStatus.value?.state == "connected" && _bridgeLiveStatus.value?.installMatched != false
        val pairedLocally = installState.pairedUid == currentUserId && installState.pairedAtMs > 0L
        if (!liveConnected && !pairedLocally) return
        val now = System.currentTimeMillis()
        if (!force && installState.lastHeartbeatAtMs > 0L && (now - installState.lastHeartbeatAtMs) < HEARTBEAT_MIN_GAP_MS) {
            return
        }
        val fcmToken = WhatsAppInstallStore.tryRefreshFcmTokenReflectively(ctx)
        bridgeHealthClient.sendHeartbeat(url, installState.installId, fcmToken).onSuccess { snap ->
            if (!snap.installMatched) {
                handleInstallMismatchOnStatus(snap)
            } else {
                WhatsAppInstallStore.markHeartbeatSent(ctx, fcmToken, System.currentTimeMillis())
                _bridgeLiveStatus.value = snap
            }
        }
    }

    private fun handleInstallMismatchOnStatus(snap: BridgeStatusSnapshot) {
        _bridgeLiveStatus.value = snap.copy(
            state = "disconnected",
            phoneMasked = "",
            qrPayload = "",
            qrExpiresAtMs = 0L,
            installMatched = false
        )
        // Do not overwrite Firestore botActive when another active install holds the bridge session;
        // fresh installs already reset botActive=false in reconcileFirestoreBotActiveOnFreshInstall().
        appContext?.let { ctx ->
            val st = WhatsAppInstallStore.readState(ctx)
            if (st.pairedUid.isNotBlank() && _manualBridgeUrl.value.isNotBlank()) {
                WhatsAppInstallStore.saveBridgeUrl(ctx, _manualBridgeUrl.value)
            }
        }
    }

    private suspend fun ensureBotActiveAfterPairing(): Boolean {
        val current = (shopProfile.value as? DataUiState.Success)?.data ?: return false
        if (current.botActive) return false
        if (current.shopName.isBlank() || current.accountNumber.isBlank()) return false
        val enabled = repository.setBotActive(true).isSuccess
        if (enabled) {
            appContext?.let { ctx ->
                BotLocalCache.saveOwnerUid(ctx, currentUserId)
                BotLocalCache.saveProfile(ctx, current.copy(botActive = true))
            }
        }
        return enabled
    }

    private fun processStatusSnapshot(snap: BridgeStatusSnapshot) {
        if (!snap.installMatched) {
            handleInstallMismatchOnStatus(snap)
            return
        }
        _bridgeLiveStatus.value = snap
        if (_bridgeHealthState.value !is BridgeHealthState.Online) {
            _bridgeHealthState.value = BridgeHealthState.Online("sakhisafe-whatsapp-bridge")
        }
        if (snap.state == "connected") {
            appContext?.let { ctx ->
                WhatsAppInstallStore.markPaired(
                    context = ctx,
                    uid = currentUserId,
                    sessionId = snap.sessionId,
                    phoneMasked = snap.phoneMasked
                )
            }
        }
    }

    val flaggedBuyers: StateFlow<DataUiState<List<FlaggedBuyer>>> =
        repository.observeFlaggedBuyers(currentUserId)
            .map<List<FlaggedBuyer>, DataUiState<List<FlaggedBuyer>>> { DataUiState.Success(it) }
            .catch { error -> emitFirestoreError(error, "Unable to load watchlist.") }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = DataUiState.Loading
            )

    private val rawBridgeLogs: StateFlow<DataUiState<List<BridgeLogEvent>>> =
        repository.observeBridgeLogs(currentUserId)
            .map<List<BridgeLogEvent>, DataUiState<List<BridgeLogEvent>>> { DataUiState.Success(it) }
            .catch { error -> emitFirestoreError(error, "Unable to load bridge logs.") }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = DataUiState.Loading
            )

    val bridgeLogs: StateFlow<DataUiState<List<BridgeLogEvent>>> =
        combine(rawBridgeLogs, _clearedBridgeLogsBeforeMs) { state, clearedBefore ->
            when (state) {
                is DataUiState.Success -> {
                    val filtered = if (clearedBefore <= 0L) {
                        state.data
                    } else {
                        state.data.filter { it.ts > clearedBefore }
                    }
                    DataUiState.Success(filtered)
                }
                else -> state
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = DataUiState.Loading
        )

    private suspend fun <T> kotlinx.coroutines.flow.FlowCollector<DataUiState<T>>.emitFirestoreError(
        error: Throwable,
        fallback: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val root = firestoreError ?: error
        Log.w(TAG, fallback, root)
        emit(DataUiState.Error(root.message ?: fallback))
    }

    fun toggleLanguage() {
        _language.value = if (_language.value == AppLanguage.ENGLISH) {
            AppLanguage.ROMAN_URDU
        } else {
            AppLanguage.ENGLISH
        }
    }

    fun setSandboxMode(enabled: Boolean) {
        _sandboxMode.value = enabled
        _lastSimulationResult.value = null
        _simBuyerState.value = SimulatedBuyerReplyState()
        _snackbarMessage.value = if (enabled) {
            bi(
                language.value,
                "Sandbox Mode ON. Real orders and evidence are hidden.",
                "Sandbox Mode ON hai. Asli orders aur saboot abhi chupaye gaye hain."
            )
        } else {
            bi(
                language.value,
                "Sandbox Mode OFF. Showing real shop data only.",
                "Sandbox Mode OFF ho gaya. Ab sirf asli shop data dikh raha hai."
            )
        }
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun resetCheckResult() {
        _checkState.value = CheckUiState.Idle
    }

    fun saveAiProxyUrl(url: String) {
        val cleaned = BotUrlPolicy.normalizeUrl(url)
        appContext?.let { BotLocalCache.saveAiProxyUrl(it, cleaned) }
        _aiProxyUrl.value = BotUrlPolicy.resolveEffectiveAiProxyUrl(cleaned, BuildConfig.AI_PROXY_URL)
    }

    fun resetAiProxyUrl() {
        val def = BotUrlPolicy.defaultAiProxyUrl(BuildConfig.AI_PROXY_URL)
        appContext?.let { BotLocalCache.saveAiProxyUrl(it, def) }
        _aiProxyUrl.value = def
        _aiTestState.value = AiTestUiState.Idle
    }

    fun saveBridgeUrl(url: String) {
        bridgePairingPollJob?.cancel()
        val normalized = BotUrlPolicy.validateBridgeUrlInput(url, BuildConfig.DEBUG).normalizedUrl
        appContext?.let { BotLocalCache.saveBridgeUrl(it, normalized) }
        _manualBridgeUrl.value = normalized
        _bridgePairingResult.value = null
        _bridgeLiveStatus.value = null
        val target = normalized.ifBlank {
            BotUrlPolicy.validateBridgeUrlInput(bridgeConfig.value.url, BuildConfig.DEBUG).normalizedUrl
        }
        checkBridgeHealth(target)
    }

    fun useAutomaticBridgeUrl() {
        bridgePairingPollJob?.cancel()
        appContext?.let { BotLocalCache.saveBridgeUrl(it, "") }
        _manualBridgeUrl.value = ""
        _bridgePairingResult.value = null
        _bridgeLiveStatus.value = null
        val autoUrl = BotUrlPolicy.validateBridgeUrlInput(bridgeConfig.value.url, BuildConfig.DEBUG).normalizedUrl
        if (BotUrlPolicy.isBridgeConfigured(autoUrl, BuildConfig.DEBUG)) {
            checkBridgeHealth(autoUrl)
        } else {
            _bridgeHealthState.value = BridgeHealthState.NotConfigured
        }
    }

    fun clearBridgeUrl() {
        useAutomaticBridgeUrl()
    }

    fun checkBridgeHealth(explicitUrl: String? = null) {
        val current = explicitUrl ?: bridgeUrl.value
        if (!BotUrlPolicy.isBridgeConfigured(current, BuildConfig.DEBUG)) {
            _bridgeHealthState.value = BridgeHealthState.NotConfigured
            _bridgeLiveStatus.value = null
            return
        }
        viewModelScope.launch {
            _bridgeHealthState.value = BridgeHealthState.Checking
            val health = bridgeHealthClient.checkHealth(current)
            if (bridgeUrl.value.isNotBlank() && bridgeUrl.value != current && explicitUrl == null) {
                return@launch
            }
            _bridgeHealthState.value = health
            if (health is BridgeHealthState.Online) {
                bridgeHealthClient.fetchStatus(current, currentInstallId()).onSuccess { snap ->
                    processStatusSnapshot(snap)
                    if (snap.state == "connected" && snap.installMatched) {
                        sendBridgeHeartbeatIfPaired(force = false)
                    }
                }
            }
        }
    }

    fun refreshBridgeStatus() {
        val current = bridgeUrl.value
        if (!BotUrlPolicy.isBridgeConfigured(current, BuildConfig.DEBUG)) {
            _bridgeLiveStatus.value = null
            _paymentConfigStatus.value = null
            return
        }
        val installId = currentInstallId()
        viewModelScope.launch {
            bridgeHealthClient.fetchStatus(current, installId)
                .onSuccess { snap ->
                    processStatusSnapshot(snap)
                    if (_paymentConfigStatus.value == null) {
                        bridgeHealthClient.fetchPaymentConfig(current, installId)
                            .onSuccess { cfg -> _paymentConfigStatus.value = cfg }
                    }
                    if (!snap.installMatched) return@onSuccess
                    if (snap.state == "connected" && _bridgePairingResult.value?.ok == true) {
                        _bridgePairingResult.value = null
                        bridgePairingPollJob?.cancel()
                        ensureBotActiveAfterPairing()
                        sendBridgeHeartbeatIfPaired(force = true)
                    } else if (
                        snap.state != "connected" &&
                        snap.qrPayload.isNotBlank() &&
                        (_bridgePairingBusy.value || (_bridgePairingResult.value != null && _bridgePairingResult.value?.code.isNullOrBlank()))
                    ) {
                        _bridgePairingResult.value = BridgePairingResult(
                            ok = true,
                            qrPayload = snap.qrPayload,
                            expiresAtMs = snap.qrExpiresAtMs
                        )
                    }
                }
        }
    }

    private fun startBridgePairingPoll(url: String) {
        bridgePairingPollJob?.cancel()
        bridgePairingPollJob = viewModelScope.launch {
            repeat(60) {
                delay(2_500L)
                if (!isActive || bridgeUrl.value != url) return@launch
                val snap = bridgeHealthClient.fetchStatus(url, currentInstallId()).getOrNull() ?: return@repeat
                processStatusSnapshot(snap)
                if (!snap.installMatched) return@launch
                if (snap.state == "connected") {
                    _bridgePairingResult.value = null
                    val autoEnabled = ensureBotActiveAfterPairing()
                    sendBridgeHeartbeatIfPaired(force = true)
                    _snackbarMessage.value = if (autoEnabled) {
                        bi(
                            language.value,
                            "WhatsApp connected! Bot is active.",
                            "WhatsApp connect ho gaya! Bot ON hai."
                        )
                    } else {
                        bi(
                            language.value,
                            "WhatsApp connected!",
                            "WhatsApp connect ho gaya!"
                        )
                    }
                    return@launch
                }
                if (snap.qrPayload.isNotBlank() && _bridgePairingResult.value?.code.isNullOrBlank()) {
                    val currentQr = _bridgePairingResult.value?.qrPayload.orEmpty()
                    if (currentQr != snap.qrPayload) {
                        _bridgePairingResult.value = BridgePairingResult(
                            ok = true,
                            qrPayload = snap.qrPayload,
                            expiresAtMs = snap.qrExpiresAtMs
                        )
                    }
                }
                if (_bridgePairingResult.value == null) return@launch
            }
        }
    }

    fun requestBridgePairingCode(phoneNumber: String) {
        val url = bridgeUrl.value
        if (_bridgePairingBusy.value || !BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) return
        val installId = currentInstallId()
        bridgePairingPollJob?.cancel()
        viewModelScope.launch {
            _bridgePairingBusy.value = true
            if (_bridgePairingResult.value?.ok == false) {
                _bridgePairingResult.value = null
            }
            val result = try {
                bridgeHealthClient.requestPairingCode(url, phoneNumber, installId)
            } finally {
                _bridgePairingBusy.value = false
            }
            _bridgePairingResult.value = result
            bridgeHealthClient.fetchStatus(url, installId).onSuccess { processStatusSnapshot(it) }
            if (result.ok) {
                startBridgePairingPoll(url)
            }
        }
    }

    fun requestBridgeQr(forceRefresh: Boolean = false) {
        val url = bridgeUrl.value
        if (_bridgePairingBusy.value || !BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) return
        val installId = currentInstallId()
        bridgePairingPollJob?.cancel()
        viewModelScope.launch {
            _bridgePairingBusy.value = true
            if (_bridgePairingResult.value?.ok == false) {
                _bridgePairingResult.value = null
            }
            val result = try {
                var current = bridgeHealthClient.requestQrToken(url, forceRefresh = forceRefresh, installId = installId)
                var attempts = 0
                while (
                    isActive &&
                    bridgeUrl.value == url &&
                    current.ok &&
                    current.pending &&
                    current.qrPayload.isBlank() &&
                    attempts < 18
                ) {
                    delay(1_500L)
                    if (!isActive || bridgeUrl.value != url) break
                    val statusSnap = bridgeHealthClient.fetchStatus(url, installId).getOrNull()
                    if (statusSnap != null) {
                        processStatusSnapshot(statusSnap)
                        if (statusSnap.state == "connected" && statusSnap.installMatched) {
                            current = BridgePairingResult(
                                ok = false,
                                messageEn = "WhatsApp is already connected on this bridge.",
                                messageUrdu = "WhatsApp pehle se is bridge par connected hai."
                            )
                            break
                        }
                        if (statusSnap.installMatched && statusSnap.qrPayload.isNotBlank()) {
                            current = BridgePairingResult(
                                ok = true,
                                qrPayload = statusSnap.qrPayload,
                                expiresAtMs = statusSnap.qrExpiresAtMs
                            )
                            break
                        }
                    }
                    current = bridgeHealthClient.requestQrToken(url, forceRefresh = false, installId = installId)
                    attempts += 1
                }
                if (current.ok && current.pending && current.qrPayload.isBlank()) {
                    BridgePairingResult(
                        ok = false,
                        messageEn = "WhatsApp is still preparing your QR code. Tap Scan QR again in a few seconds.",
                        messageUrdu = "WhatsApp abhi QR tayar kar raha hai. Chand second baad dobara QR Scan Karein dabayein."
                    )
                } else {
                    current
                }
            } finally {
                _bridgePairingBusy.value = false
            }
            if (!isActive || bridgeUrl.value != url) return@launch
            if (result.ok && result.qrPayload.isNotBlank()) {
                _bridgePairingResult.value = result
                bridgeHealthClient.fetchStatus(url, installId).onSuccess { processStatusSnapshot(it) }
                startBridgePairingPoll(url)
            } else {
                _bridgePairingResult.value = if (result.messageEn.contains("already connected", ignoreCase = true)) {
                    null
                } else {
                    result
                }
                bridgeHealthClient.fetchStatus(url, installId).onSuccess { processStatusSnapshot(it) }
            }
        }
    }

    fun connectBridge() {
        val url = bridgeUrl.value
        if (_bridgePairingBusy.value || !BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) return
        val installId = currentInstallId()
        bridgePairingPollJob?.cancel()
        viewModelScope.launch {
            _bridgePairingBusy.value = true
            try {
                bridgeHealthClient.connect(url, installId)
                    .onSuccess { snap ->
                        processStatusSnapshot(snap)
                        if (snap.state == "waiting_for_link" && snap.qrPayload.isNotBlank()) {
                            _bridgePairingResult.value = BridgePairingResult(
                                ok = true,
                                qrPayload = snap.qrPayload,
                                expiresAtMs = snap.qrExpiresAtMs
                            )
                            startBridgePairingPoll(url)
                        } else if (snap.state == "connected") {
                            _bridgePairingResult.value = null
                            ensureBotActiveAfterPairing()
                            sendBridgeHeartbeatIfPaired(force = true)
                        }
                        _snackbarMessage.value = bi(
                            language.value,
                            "Bridge connection started (${snap.connectionState}).",
                            "Bridge connection shuru ho gaya (${snap.connectionState})."
                        )
                    }
                    .onFailure { err ->
                        val msg = err.localizedMessage ?: "Could not connect bridge."
                        _snackbarMessage.value = msg
                    }
            } finally {
                _bridgePairingBusy.value = false
            }
        }
    }

    fun disconnectBridge() {
        val url = bridgeUrl.value
        val manualOverride = _manualBridgeUrl.value
        if (_bridgePairingBusy.value) return
        val installId = currentInstallId()
        bridgePairingPollJob?.cancel()
        viewModelScope.launch {
            _bridgePairingBusy.value = true
            try {
                val res = if (BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
                    bridgeHealthClient.disconnect(url, installId)
                } else {
                    BridgePairingResult(
                        ok = true,
                        messageEn = "WhatsApp session disconnected.",
                        messageUrdu = "WhatsApp session disconnect ho gaya."
                    )
                }
                _bridgePairingResult.value = null
                _bridgeLiveStatus.value = null
                _bridgeTestReplyResult.value = null
                appContext?.let { ctx ->
                    WhatsAppInstallStore.resetSetup(ctx, rotateInstallId = true)
                    if (manualOverride.isNotBlank()) {
                        WhatsAppInstallStore.saveBridgeUrl(ctx, manualOverride)
                        BotLocalCache.saveBridgeUrl(ctx, manualOverride)
                    }
                }
                runCatching { repository.setBotActive(false) }
                if (BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
                    bridgeHealthClient.fetchStatus(url, currentInstallId()).onSuccess { processStatusSnapshot(it) }
                }
                _snackbarMessage.value = bi(language.value, res.messageEn, res.messageUrdu)
            } finally {
                _bridgePairingBusy.value = false
            }
        }
    }

    fun resetBridgeSession() {
        val url = bridgeUrl.value
        val manualOverride = _manualBridgeUrl.value
        if (_bridgePairingBusy.value) return
        val installId = currentInstallId()
        bridgePairingPollJob?.cancel()
        viewModelScope.launch {
            _bridgePairingBusy.value = true
            try {
                val res = if (BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
                    bridgeHealthClient.resetSession(url, installId)
                } else {
                    BridgePairingResult(
                        ok = true,
                        messageEn = "Local WhatsApp session reset.",
                        messageUrdu = "Local WhatsApp session reset ho gaya."
                    )
                }
                _bridgePairingResult.value = null
                _bridgeLiveStatus.value = null
                _bridgeTestReplyResult.value = null
                appContext?.let { ctx ->
                    WhatsAppInstallStore.resetSetup(ctx, rotateInstallId = true)
                    if (manualOverride.isNotBlank()) {
                        WhatsAppInstallStore.saveBridgeUrl(ctx, manualOverride)
                        BotLocalCache.saveBridgeUrl(ctx, manualOverride)
                    }
                }
                runCatching { repository.setBotActive(false) }
                if (BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
                    bridgeHealthClient.fetchStatus(url, currentInstallId()).onSuccess { processStatusSnapshot(it) }
                }
                _snackbarMessage.value = bi(language.value, res.messageEn, res.messageUrdu)
            } finally {
                _bridgePairingBusy.value = false
            }
        }
    }

    fun sendBridgeTestReply(phoneNumber: String) {
        val url = bridgeUrl.value
        val cleanDigits = phoneNumber.filter(Char::isDigit)
        if (_bridgeTestReplyBusy.value) return
        if (!BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
            _bridgeTestReplyResult.value = BridgeTestReplyResult(
                ok = false,
                messageEn = "Wait for automatic bridge URL or save a manual Bridge Server URL first.",
                messageUrdu = "Automatic bridge URL ka intezar karein ya manual Bridge Server URL save karein."
            )
            return
        }
        if (cleanDigits.length < 10) {
            _bridgeTestReplyResult.value = BridgeTestReplyResult(
                ok = false,
                messageEn = "Enter a valid phone number (e.g. 923001234567).",
                messageUrdu = "Sahi phone number likhein (maslan 923001234567)."
            )
            return
        }
        val installId = currentInstallId()
        viewModelScope.launch {
            _bridgeTestReplyBusy.value = true
            val result = try {
                bridgeHealthClient.sendTestReply(url, cleanDigits, installId = installId)
            } finally {
                _bridgeTestReplyBusy.value = false
            }
            _bridgeTestReplyResult.value = result
            bridgeHealthClient.fetchStatus(url, installId).onSuccess { processStatusSnapshot(it) }
            _snackbarMessage.value = bi(language.value, result.messageEn, result.messageUrdu)
        }
    }

    fun clearBridgeLogs() {
        _clearedBridgeLogsBeforeMs.value = System.currentTimeMillis()
        val url = bridgeUrl.value
        val installId = currentInstallId()
        if (BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
            viewModelScope.launch {
                bridgeHealthClient.clearLogs(url, installId)
                    .onSuccess {
                        _clearedBridgeLogsBeforeMs.value = 0L
                        _snackbarMessage.value = bi(language.value, "Bridge logs cleared.", "Bridge logs saaf ho gaye.")
                    }
                    .onFailure {
                        _snackbarMessage.value = bi(
                            language.value,
                            "Log view cleared locally.",
                            "Log view local tor par saaf ho gaya."
                        )
                    }
            }
        } else {
            _snackbarMessage.value = bi(language.value, "Log view cleared.", "Log view saaf ho gaya.")
        }
    }

    private fun currentWhitelistedNumbers(): List<String> {
        val profile = (shopProfile.value as? DataUiState.Success)?.data
        val fromProfile = profile?.whitelistedNumbers.orEmpty()
        val fromLive = bridgeLiveStatus.value?.whitelistedNumbers.orEmpty()
        return if (fromProfile.isNotEmpty()) fromProfile else fromLive
    }

    private fun normalizeWhitelistInput(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val lower = trimmed.lowercase()
        if (lower.endsWith("@lid") || lower.endsWith("@s.whatsapp.net")) {
            val user = trimmed.substringBefore("@").substringBefore(":").filter { it.isDigit() }
            return if (user.length >= 7) "$user@${lower.substringAfter("@")}" else ""
        }
        var digits = trimmed.filter { it.isDigit() }
        if (digits.startsWith("00")) digits = digits.drop(2)
        if (digits.startsWith("03") && digits.length == 11) {
            digits = "92${digits.drop(1)}"
        } else if (digits.startsWith("3") && digits.length == 10) {
            digits = "92$digits"
        } else if (digits.startsWith("9203") && digits.length == 13) {
            digits = "92${digits.drop(3)}"
        }
        return if (digits.length in 7..15) "$digits@s.whatsapp.net" else ""
    }

    fun addWhitelistedNumber(rawPhone: String) {
        if (_whitelistBusy.value) return
        val normalized = normalizeWhitelistInput(rawPhone)
        if (normalized.isBlank()) {
            _snackbarMessage.value = bi(
                language.value,
                "Enter a valid phone number or WhatsApp JID (e.g. 03001234567).",
                "Sahi WhatsApp number darj karein (maslan 03001234567)."
            )
            return
        }
        val next = (currentWhitelistedNumbers() + normalized).distinct().take(50)
        saveWhitelistedNumbers(next)
    }

    fun removeWhitelistedNumber(entry: String) {
        if (_whitelistBusy.value) return
        val clean = entry.trim()
        val next = currentWhitelistedNumbers().filterNot { it == clean }
        saveWhitelistedNumbers(next)
    }

    private fun saveWhitelistedNumbers(numbers: List<String>) {
        if (_whitelistBusy.value) return
        val url = bridgeUrl.value
        val installId = currentInstallId()
        viewModelScope.launch {
            _whitelistBusy.value = true
            try {
                var synced = numbers
                var bridgeSaved = false
                if (BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
                    val bridgeRes = bridgeHealthClient.updateWhitelist(url, numbers, installId)
                    if (bridgeRes.isSuccess) {
                        synced = bridgeRes.getOrThrow()
                        bridgeSaved = true
                        _bridgeLiveStatus.value = _bridgeLiveStatus.value?.copy(whitelistedNumbers = synced)
                    }
                }
                val repoRes = repository.updateWhitelistedNumbers(synced)
                if (bridgeSaved || repoRes.isSuccess) {
                    _snackbarMessage.value = bi(
                        language.value,
                        "Unlimited whitelist updated (${synced.size} numbers).",
                        "Unlimited whitelist update ho gayi (${synced.size} numbers)."
                    )
                } else {
                    _snackbarMessage.value = repoRes.exceptionOrNull()?.localizedMessage
                        ?: bi(language.value, "Could not save whitelist.", "Whitelist save nahi ho saki.")
                }
            } finally {
                _whitelistBusy.value = false
            }
        }
    }

    fun updateBotBehavior(config: BridgeBehaviorConfig) {
        if (_botBehaviorBusy.value) return
        val url = bridgeUrl.value
        val installId = currentInstallId()
        viewModelScope.launch {
            _botBehaviorBusy.value = true
            try {
                var synced = config
                var bridgeSaved = false
                if (BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
                    val res = bridgeHealthClient.updateBehavior(url, config, installId)
                    if (res.isSuccess) {
                        synced = res.getOrThrow()
                        bridgeSaved = true
                        _bridgeLiveStatus.value = _bridgeLiveStatus.value?.copy(
                            dailyCap = synced.dailyCap,
                            repliesPerMinCap = synced.repliesPerMinCap,
                            customerHourlyCap = synced.customerHourlyCap,
                            delayMinMs = synced.delayMinMs,
                            delayMaxMs = synced.delayMaxMs,
                            botInstructions = synced.botInstructions
                        )
                    }
                }
                val repoRes = repository.updateBotBehavior(
                    botInstructions = synced.botInstructions,
                    dailyCap = synced.dailyCap,
                    repliesPerMinCap = synced.repliesPerMinCap,
                    customerHourlyCap = synced.customerHourlyCap,
                    delayMinMs = synced.delayMinMs,
                    delayMaxMs = synced.delayMaxMs
                )
                if (bridgeSaved || repoRes.isSuccess) {
                    _snackbarMessage.value = bi(
                        language.value,
                        "Bot behavior saved (Cap: ${synced.dailyCap}/day).",
                        "Bot behavior save ho gaya (Cap: ${synced.dailyCap}/day)."
                    )
                } else {
                    _snackbarMessage.value = repoRes.exceptionOrNull()?.localizedMessage
                        ?: bi(language.value, "Could not save bot behavior.", "Bot behavior save nahi ho saka.")
                }
            } finally {
                _botBehaviorBusy.value = false
            }
        }
    }

    fun saveBotInstructions(instructions: String) {
        val current = (shopProfile.value as? DataUiState.Success)?.data ?: ShopProfile()
        val live = bridgeLiveStatus.value
        updateBotBehavior(
            BridgeBehaviorConfig(
                botInstructions = instructions,
                dailyCap = live?.dailyCap ?: current.botDailyCap,
                repliesPerMinCap = live?.repliesPerMinCap ?: current.botRepliesPerMin,
                customerHourlyCap = live?.customerHourlyCap ?: current.botCustomerHourlyCap,
                delayMinMs = live?.delayMinMs ?: current.botDelayMinMs,
                delayMaxMs = live?.delayMaxMs ?: current.botDelayMaxMs
            )
        )
    }

    fun saveBridgePaymentConfig(
        safepayPublicKey: String?,
        safepaySecret: String?,
        safepayWebhookSecret: String?,
        safepayEnv: String,
        demoEnabled: Boolean
    ) {
        if (_paymentConfigBusy.value) return
        val url = bridgeUrl.value
        if (!BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
            _snackbarMessage.value = bi(
                language.value,
                "Bridge URL is not connected yet.",
                "Bridge URL abhi connect nahi hai."
            )
            return
        }
        val installId = currentInstallId()
        viewModelScope.launch {
            _paymentConfigBusy.value = true
            try {
                bridgeHealthClient.updatePaymentConfig(
                    baseUrl = url,
                    safepayPublicKey = safepayPublicKey?.takeIf { it.isNotBlank() },
                    safepaySecret = safepaySecret?.takeIf { it.isNotBlank() },
                    safepayWebhookSecret = safepayWebhookSecret?.takeIf { it.isNotBlank() },
                    safepayEnv = safepayEnv,
                    demoEnabled = demoEnabled,
                    installId = installId
                ).onSuccess { updated ->
                    _paymentConfigStatus.value = updated
                    val modeLabel = when (updated.activeMode) {
                        "safepay_production" -> "Safepay Live"
                        "safepay_sandbox" -> "Safepay Sandbox"
                        "demo_sandbox" -> "Demo Sandbox"
                        else -> "Manual Verify Only"
                    }
                    _snackbarMessage.value = bi(
                        language.value,
                        "Payment gateway saved ($modeLabel).",
                        "Payment gateway settings save ho gayin ($modeLabel)."
                    )
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage
                        ?: bi(language.value, "Could not update payment settings.", "Payment settings save nahi ho sakin.")
                }
            } finally {
                _paymentConfigBusy.value = false
            }
        }
    }

    fun disconnectAndSignOut(onAfterLocalClear: () -> Unit) {
        bridgePairingPollJob?.cancel()
        heartbeatLoopJob?.cancel()
        val url = bridgeUrl.value
        val installId = currentInstallId()
        viewModelScope.launch {
            try {
                if (BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
                    runCatching {
                        withTimeoutOrNull(4_000L) {
                            bridgeHealthClient.disconnect(url, installId)
                        }
                    }
                }
                runCatching {
                    withTimeoutOrNull(3_000L) {
                        repository.setBotActive(false)
                    }
                }
            } finally {
                _bridgePairingResult.value = null
                _bridgeLiveStatus.value = null
                _bridgeHealthState.value = BridgeHealthState.NotConfigured
                _manualBridgeUrl.value = ""
                appContext?.let { ctx ->
                    BotLocalCache.clearAll(ctx)
                }
                onAfterLocalClear()
            }
        }
    }

    fun clearBridgePairingResult() {
        bridgePairingPollJob?.cancel()
        _bridgePairingResult.value = null
    }

    fun toggleSafetyNoticeAccepted(accepted: Boolean) {
        _safetyNoticeAccepted.value = accepted
        appContext?.let { BotLocalCache.saveSafetyNoticeAccepted(it, accepted) }
    }

    fun testAiConnection(overrideUrl: String? = null) {
        if (overrideUrl != null) {
            saveAiProxyUrl(overrideUrl)
        }
        if (_aiTestState.value is AiTestUiState.Testing) return
        _aiTestState.value = AiTestUiState.Testing
        viewModelScope.launch {
            try {
                val res = aiRepository.testAiConnection()
                _aiTestState.value = AiTestUiState.Completed(res)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(SAKHI_BOT_LOG_TAG, "Test AI connection failed [${e::class.java.simpleName}]: ${e.message}", e)
                _aiTestState.value = AiTestUiState.Completed(
                    AiConnectionTestResult(
                        passed = false,
                        modelUsed = null,
                        message = "${e::class.java.simpleName}: ${e.message ?: "Connection failed"}"
                    )
                )
            }
        }
    }

    // --- SHOP PROFILE & CATALOGUE ---

    fun saveShopProfile(
        shopName: String,
        whatsappNumber: String,
        paymentMethod: PaymentMethod,
        accountTitle: String,
        accountNumber: String,
        greetingMessage: String,
        allowedEmojis: String,
        botActive: Boolean,
        botInstructions: String? = null
    ) {
        if (_savingShopProfile.value) return
        val current = (shopProfile.value as? DataUiState.Success)?.data ?: ShopProfile()
        val cleanEmojis = SakhiOutputSanitizer.capAllowedEmojis(allowedEmojis, 40)
        val resolvedInstructions = (botInstructions ?: current.botInstructions).trim().take(600)
        val instructionsChanged = resolvedInstructions != current.botInstructions.trim()
        val url = bridgeUrl.value
        val installId = currentInstallId()
        viewModelScope.launch {
            _savingShopProfile.value = true
            try {
                repository.saveShopProfile(
                    existingProfile = current,
                    shopName = shopName,
                    whatsappNumber = whatsappNumber,
                    paymentMethod = paymentMethod,
                    accountTitle = accountTitle,
                    accountNumber = accountNumber,
                    greetingMessage = greetingMessage,
                    allowedEmojis = cleanEmojis,
                    botActive = botActive,
                    botInstructions = resolvedInstructions
                ).onSuccess {
                    appContext?.let { ctx ->
                        BotLocalCache.saveOwnerUid(ctx, currentUserId)
                        BotLocalCache.saveProfile(
                            ctx,
                            current.copy(
                                userId = currentUserId,
                                shopName = shopName.trim().take(80),
                                whatsappNumber = whatsappNumber.trim().take(30),
                                paymentMethod = paymentMethod.name,
                                accountTitle = accountTitle.trim().take(80),
                                accountNumber = accountNumber.trim().take(40),
                                greetingMessage = greetingMessage.trim().take(300),
                                allowedEmojis = cleanEmojis,
                                botInstructions = resolvedInstructions,
                                botActive = botActive
                            )
                        )
                    }
                    if (instructionsChanged && BotUrlPolicy.isBridgeConfigured(url, BuildConfig.DEBUG)) {
                        val live = bridgeLiveStatus.value
                        val behavior = BridgeBehaviorConfig(
                            botInstructions = resolvedInstructions,
                            dailyCap = live?.dailyCap ?: current.botDailyCap,
                            repliesPerMinCap = live?.repliesPerMinCap ?: current.botRepliesPerMin,
                            customerHourlyCap = live?.customerHourlyCap ?: current.botCustomerHourlyCap,
                            delayMinMs = live?.delayMinMs ?: current.botDelayMinMs,
                            delayMaxMs = live?.delayMaxMs ?: current.botDelayMaxMs
                        )
                        bridgeHealthClient.updateBehavior(url, behavior, installId).onSuccess { synced ->
                            _bridgeLiveStatus.value = _bridgeLiveStatus.value?.copy(
                                botInstructions = synced.botInstructions
                            )
                        }
                    }
                    _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                        if (botActive) "Shop save ho gayi aur WhatsApp Bot ON hai!" else "Shop aur payment details save ho gayi!"
                    } else {
                        if (botActive) "Shop saved & WhatsApp Bot is ACTIVE!" else "Shop & payment details saved!"
                    }
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not save shop details."
                }
            } finally {
                _savingShopProfile.value = false
            }
        }
    }

    fun toggleBotActive(active: Boolean) {
        val current = (shopProfile.value as? DataUiState.Success)?.data
        viewModelScope.launch {
            repository.setBotActive(active)
                .onSuccess {
                    appContext?.let { ctx ->
                        val base = current ?: BotLocalCache.readProfile(ctx)
                        BotLocalCache.saveOwnerUid(ctx, currentUserId)
                        BotLocalCache.saveProfile(ctx, base.copy(botActive = active))
                    }
                    _snackbarMessage.value = if (active) {
                        if (_language.value == AppLanguage.ROMAN_URDU) {
                            "WhatsApp Bot ON ho gaya!"
                        } else {
                            "WhatsApp Bot is now ACTIVE!"
                        }
                    } else {
                        if (_language.value == AppLanguage.ROMAN_URDU) {
                            "WhatsApp Bot pause ho gaya."
                        } else {
                            "WhatsApp Bot paused."
                        }
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Save your shop details first."
                }
        }
    }

    fun addCatalogProduct(name: String, pricePkr: Long, category: String, description: String) {
        viewModelScope.launch {
            repository.addCatalogProduct(name, pricePkr, category, description)
                .onSuccess {
                    _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Product catalogue mein add ho gaya!"
                    } else {
                        "Product added to your catalogue!"
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Failed to add product."
                }
        }
    }

    fun toggleProductAvailability(productId: String, available: Boolean) {
        viewModelScope.launch {
            repository.toggleProductAvailability(productId, available)
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not update stock."
                }
        }
    }

    fun deleteCatalogProduct(productId: String) {
        viewModelScope.launch {
            repository.deleteCatalogProduct(productId)
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Failed to delete product."
                }
        }
    }

    // --- LIVE WHATSAPP CHATBOT CONVERSATION & AUTO QR/LINK GENERATION ---

    fun resetBotChat() {
        _botChatMessages.value = emptyList()
        _botError.value = null
        lastBotMessageText = null
    }

    fun retryLastBotMessage() {
        val last = lastBotMessageText ?: return
        if (_botReplying.value) return
        val current = _botChatMessages.value
        val trimmed = if (current.lastOrNull()?.fromCustomer == true && current.lastOrNull()?.text == last) {
            current.dropLast(1)
        } else {
            current
        }
        _botChatMessages.value = trimmed
        sendBotTestMessage(last)
    }

    fun sendBotTestMessage(customerMessage: String, customerName: String = "Ayesha (Customer)") {
        val cleanMsg = customerMessage.trim()
        if (cleanMsg.isBlank() || _botReplying.value) return

        val profile = (shopProfile.value as? DataUiState.Success)?.data
            ?: appContext?.let { BotLocalCache.readProfile(it) }
            ?: ShopProfile()
        val products = (catalogue.value as? DataUiState.Success)?.data
            ?: appContext?.let { BotLocalCache.readCatalogue(it) }
            ?: emptyList()

        lastBotMessageText = cleanMsg
        val userBubble = BotChatMessage(
            id = UUID.randomUUID().toString(),
            fromCustomer = true,
            text = cleanMsg
        )
        val historyBefore = _botChatMessages.value
        _botChatMessages.value = historyBefore + userBubble
        _botReplying.value = true
        _botError.value = null
        val createAsSynthetic = _sandboxMode.value

        viewModelScope.launch {
            try {
                val reply = aiRepository.generateShopBotReply(
                    shopProfile = profile,
                    catalogue = products,
                    history = historyBefore,
                    incomingMessage = cleanMsg,
                    customerName = customerName
                )

                var confirmedOrderId: String? = null
                var orderRef: String? = null
                var paymentLink: String? = null
                var qrPayload: String? = null

                if (reply.orderConfirmed && reply.totalAmountPkr > 0L) {
                    val generatedRef = PaymentQrGenerator.generateOrderRef()
                    val generatedLink = PaymentQrGenerator.buildPaymentLink(
                        shop = profile,
                        orderRef = generatedRef,
                        amountPkr = reply.totalAmountPkr,
                        itemSummary = reply.orderedItemsSummary
                    )
                    val generatedQr = PaymentQrGenerator.buildQrPayload(
                        shop = profile,
                        orderRef = generatedRef,
                        amountPkr = reply.totalAmountPkr,
                        itemSummary = reply.orderedItemsSummary,
                        paymentLink = generatedLink
                    )

                    val saveRes = repository.createOrder(
                        customerName = reply.customerNameDetected.ifBlank { customerName },
                        customerPhone = "",
                        itemNote = reply.orderedItemsSummary,
                        totalAmount = reply.totalAmountPkr,
                        paidAmount = 0L,
                        orderRef = generatedRef,
                        source = OrderSource.WHATSAPP_BOT,
                        paymentLink = generatedLink,
                        verified = false,
                        expiryHours = watcherSettings.value.orderExpiryHours,
                        isSynthetic = createAsSynthetic
                    )
                    confirmedOrderId = saveRes.getOrNull()
                    if (saveRes.isFailure) {
                        Log.e(TAG, "Failed to log confirmed bot order to Firestore", saveRes.exceptionOrNull())
                        _snackbarMessage.value = saveRes.exceptionOrNull()?.localizedMessage
                            ?: "QR created, but order could not sync to cloud."
                    } else {
                        _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                            "Order $generatedRef confirm ho gaya! QR aur payment link ban gaya."
                        } else {
                            "Order $generatedRef confirmed! Payment QR & link generated."
                        }
                    }
                    orderRef = generatedRef
                    paymentLink = generatedLink
                    qrPayload = generatedQr
                }

                val sanitizedReplyText = SakhiOutputSanitizer.sanitize(
                    reply.replyText,
                    profile.allowedEmojis
                )
                val botBubble = BotChatMessage(
                    id = UUID.randomUUID().toString(),
                    fromCustomer = false,
                    text = sanitizedReplyText,
                    confirmedOrderId = confirmedOrderId,
                    orderRef = orderRef,
                    orderItems = reply.orderedItemsSummary.takeIf { it.isNotBlank() },
                    orderAmountPkr = reply.totalAmountPkr.takeIf { it > 0L && reply.orderConfirmed },
                    paymentLink = paymentLink,
                    qrPayload = qrPayload
                )
                _botChatMessages.value = _botChatMessages.value + botBubble
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(SAKHI_BOT_LOG_TAG, "Bot chat error [${e::class.java.simpleName}]: ${e.message}", e)
                _botError.value = SakhiOutputSanitizer.sanitize(
                    e.message?.takeIf { it.isNotBlank() } ?: "Chatbot could not reply right now.",
                    ""
                )
            } finally {
                _botReplying.value = false
            }
        }
    }

    // --- DEVELOPER SANDBOX & SIMULATOR ---

    fun createQuickSandboxOrder(
        customerName: String = "Sana Tariq (Test)",
        amountPkr: Long = 2_500L,
        itemNote: String = "Sandbox Test Kurti"
    ) {
        if (!_sandboxMode.value) return
        val profile = (shopProfile.value as? DataUiState.Success)?.data
            ?: appContext?.let { BotLocalCache.readProfile(it) }
            ?: ShopProfile()
        val ref = PaymentQrGenerator.generateOrderRef()
        val safeAmt = amountPkr.coerceIn(100L, 100_000_000L)
        val link = PaymentQrGenerator.buildPaymentLink(
            shop = profile,
            orderRef = ref,
            amountPkr = safeAmt,
            itemSummary = itemNote
        )
        viewModelScope.launch {
            repository.createOrder(
                customerName = customerName.trim().ifBlank { "Sandbox Buyer" },
                customerPhone = "03001112233",
                itemNote = itemNote,
                totalAmount = safeAmt,
                paidAmount = 0L,
                orderRef = ref,
                source = OrderSource.MANUAL,
                paymentLink = link,
                verified = false,
                expiryHours = watcherSettings.value.orderExpiryHours,
                isSynthetic = true
            ).onSuccess {
                _snackbarMessage.value = "Created sandbox order $ref (Rs. $safeAmt)."
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Could not create sandbox order."
            }
        }
    }

    fun simulateBuyerMessage(
        customerName: String,
        message: String
    ) {
        if (!_sandboxMode.value) {
            _snackbarMessage.value = "Turn Sandbox Mode ON first to simulate a buyer message."
            return
        }
        val cleanMsg = message.trim()
        if (cleanMsg.isBlank() || _simBuyerState.value.busy) return

        val profile = (shopProfile.value as? DataUiState.Success)?.data
            ?: appContext?.let { BotLocalCache.readProfile(it) }
            ?: ShopProfile(
                shopName = "Sakhi Sandbox Shop",
                paymentMethod = PaymentMethod.EASYPAISA.name,
                accountTitle = "Sandbox Seller",
                accountNumber = "03000000000"
            )
        val products = (catalogue.value as? DataUiState.Success)?.data
            ?: appContext?.let { BotLocalCache.readCatalogue(it) }
            ?: emptyList()
        val buyerName = customerName.trim().ifBlank { "Sandbox Buyer" }

        _simBuyerState.value = SimulatedBuyerReplyState(
            busy = true,
            customerMessage = cleanMsg
        )

        viewModelScope.launch {
            try {
                // Uses the exact same AI reply logic as the WhatsApp bot, never sending to any real number.
                val reply = aiRepository.generateShopBotReply(
                    shopProfile = profile,
                    catalogue = products,
                    history = emptyList(),
                    incomingMessage = cleanMsg,
                    customerName = buyerName
                )
                val sanitizedReply = SakhiOutputSanitizer.sanitize(reply.replyText, profile.allowedEmojis)
                var createdRef = ""
                var createdAmt = 0L

                if (reply.orderConfirmed && reply.totalAmountPkr > 0L) {
                    val ref = PaymentQrGenerator.generateOrderRef()
                    val link = PaymentQrGenerator.buildPaymentLink(
                        shop = profile,
                        orderRef = ref,
                        amountPkr = reply.totalAmountPkr,
                        itemSummary = reply.orderedItemsSummary
                    )
                    val saveRes = repository.createOrder(
                        customerName = reply.customerNameDetected.ifBlank { buyerName },
                        customerPhone = "",
                        itemNote = reply.orderedItemsSummary.ifBlank { "Simulated WhatsApp order" },
                        totalAmount = reply.totalAmountPkr,
                        paidAmount = 0L,
                        orderRef = ref,
                        source = OrderSource.WHATSAPP_BOT,
                        paymentLink = link,
                        verified = false,
                        expiryHours = watcherSettings.value.orderExpiryHours,
                        isSynthetic = true
                    )
                    if (saveRes.isSuccess) {
                        createdRef = ref
                        createdAmt = reply.totalAmountPkr
                    }
                }

                _simBuyerState.value = SimulatedBuyerReplyState(
                    busy = false,
                    customerMessage = cleanMsg,
                    replyText = sanitizedReply,
                    createdOrderRef = createdRef,
                    orderAmountPkr = createdAmt
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(SAKHI_BOT_LOG_TAG, "Simulate buyer message error: ${e.message}", e)
                _simBuyerState.value = SimulatedBuyerReplyState(
                    busy = false,
                    customerMessage = cleanMsg,
                    error = SakhiOutputSanitizer.sanitize(e.message ?: "AI reply failed.", "")
                )
            }
        }
    }

    fun simulatePaymentScenario(
        scenario: SimulationScenario,
        targetOrder: CustomerOrder?,
        senderNameInput: String,
        amountInputPkr: Long,
        onOpenConfirmSheet: (String) -> Unit
    ) {
        val ctx = appContext ?: return
        if (!_sandboxMode.value) {
            _snackbarMessage.value = "Turn Sandbox Mode ON to run the payment simulator."
            return
        }
        if (_simulationBusy.value) return

        _simulationBusy.value = true
        viewModelScope.launch {
            try {
                val nowMs = System.currentTimeMillis()
                val currentSandboxOrders = sandboxOrders.value
                val currentSandboxEvidence = sandboxEvidence.value
                val effectiveOrder = targetOrder ?: currentSandboxOrders.firstOrNull {
                    it.isSynthetic && (it.parsedStatus == OrderStatus.PENDING || it.parsedStatus == OrderStatus.PARTIAL)
                }

                val senderName = senderNameInput.trim().ifBlank {
                    effectiveOrder?.customerName ?: "Ayesha Khan"
                }
                val baseAmt = amountInputPkr.coerceAtLeast(1L)
                val suffixTag = (nowMs % 100_000L).toString().padStart(5, '0')
                val tid = "SIMTID$suffixTag"

                when (scenario) {
                    SimulationScenario.EXACT_PAYMENT,
                    SimulationScenario.PARTIAL_PAYMENT,
                    SimulationScenario.OVERPAID,
                    SimulationScenario.WRONG_AMOUNT -> {
                        val simInput = RawEvidenceInput.SimulatorInput(
                            channel = EvidenceChannel.NOTIFICATION,
                            provider = "EasyPaisa",
                            amountPkr = baseAmt,
                            senderName = senderName,
                            senderPhoneOrId = effectiveOrder?.customerPhone ?: "",
                            transactionId = tid,
                            timestampMs = nowMs,
                            rawSummaryText = "EasyPaisa received Rs $baseAmt from $senderName TID $tid",
                            extractedOrderRef = effectiveOrder?.orderRef.orEmpty()
                        )
                        val res = PaymentCaptureCoordinator.ingestFromSource(
                            context = ctx,
                            source = SimulatorSource(EvidenceChannel.NOTIFICATION),
                            input = simInput,
                            notifyUser = true,
                            nowMs = nowMs
                        )
                        val ev = res.evidence
                        val eval = res.evaluation
                        _lastSimulationResult.value = SimulationRunResult(
                            scenario = scenario,
                            outcomeLabel = eval?.outcome?.name ?: "UNMATCHED",
                            trustLevel = eval?.trustLevel ?: OrderTrustLevel.UNCONFIRMED,
                            detailMessage = buildSimulationDetail(eval, res.dedupeReason, ev?.transactionId),
                            evidenceId = ev?.id
                        )
                        if (ev != null) onOpenConfirmSheet(ev.id)
                    }

                    SimulationScenario.LATE_AFTER_EXPIRY -> {
                        val graceMs = watcherSettings.value.gracePeriodMinutes * 60_000L
                        val refExpiryMs = effectiveOrder?.expiresAtMs?.takeIf { it > 0L } ?: nowMs
                        val postExpiryNowMs = refExpiryMs + graceMs + 600_000L
                        val simInput = RawEvidenceInput.SimulatorInput(
                            channel = EvidenceChannel.NOTIFICATION,
                            provider = "EasyPaisa",
                            amountPkr = baseAmt,
                            senderName = senderName,
                            senderPhoneOrId = effectiveOrder?.customerPhone ?: "",
                            transactionId = tid,
                            timestampMs = postExpiryNowMs,
                            rawSummaryText = "Late EasyPaisa Rs $baseAmt from $senderName TID $tid"
                        )
                        val res = PaymentCaptureCoordinator.ingestFromSource(
                            context = ctx,
                            source = SimulatorSource(EvidenceChannel.NOTIFICATION),
                            input = simInput,
                            notifyUser = true,
                            nowMs = postExpiryNowMs
                        )
                        val ev = res.evidence
                        val eval = res.evaluation
                        _lastSimulationResult.value = SimulationRunResult(
                            scenario = scenario,
                            outcomeLabel = eval?.outcome?.name ?: "NO_MATCH",
                            trustLevel = eval?.trustLevel ?: OrderTrustLevel.UNCONFIRMED,
                            detailMessage = "Evaluated past expiry + grace period: ${eval?.outcome ?: MatchOutcomeType.NO_MATCH}.",
                            evidenceId = ev?.id
                        )
                        if (ev != null) onOpenConfirmSheet(ev.id)
                    }

                    SimulationScenario.DUPLICATE_TID -> {
                        val confirmedExisting = currentSandboxEvidence.firstOrNull {
                            it.matchState == MatchState.CONFIRMED.name && it.transactionId.isNotBlank()
                        }
                        val reuseTid = if (confirmedExisting != null) {
                            confirmedExisting.transactionId
                        } else {
                            // Seed a confirmed sandbox order + evidence cleanly so the reuse guard fires realistically
                            val priorTid = "PRIOR$suffixTag"
                            val seededOrderId = repository.createOrder(
                                customerName = "Prior Confirmed Buyer",
                                customerPhone = "03009998877",
                                itemNote = "Previous Confirmed Order",
                                totalAmount = baseAmt,
                                paidAmount = 0L,
                                source = OrderSource.MANUAL,
                                isSynthetic = true
                            ).getOrNull()
                            val seedParsed = ParsedPaymentResult(
                                amountPkr = baseAmt,
                                amountDecimalFormatted = "$baseAmt.00",
                                senderName = "Prior Confirmed Buyer",
                                senderPhoneRaw = "03009998877",
                                senderPhoneMasked = "0300***8877",
                                transactionId = priorTid,
                                timestampMs = nowMs - 3600_000L,
                                direction = PaymentDirection.INCOMING,
                                provider = "EasyPaisa",
                                source = EvidenceChannel.NOTIFICATION,
                                strength = EvidenceStrength.STRONG,
                                parserId = "simulator_seed_v1",
                                parserVersion = 1,
                                parserConfidence = ParserConfidence.HIGH,
                                contentHash = TextNormalizerAndHasher.sha256Hex("SEED|$priorTid|$nowMs")
                            )
                            val seededEv = repository.upsertParsedPaymentEvidence(
                                parsed = seedParsed,
                                isSynthetic = true
                            ).getOrNull()?.evidence
                            if (!seededOrderId.isNullOrBlank() && seededEv != null) {
                                repository.confirmPaymentMatch(
                                    order = CustomerOrder(
                                        id = seededOrderId,
                                        totalAmount = baseAmt,
                                        paidAmount = 0L,
                                        isSynthetic = true
                                    ),
                                    evidence = seededEv,
                                    amountToApply = baseAmt,
                                    trustLevel = OrderTrustLevel.VERIFIED,
                                    markNotifyBuyer = false
                                )
                            }
                            priorTid
                        }

                        // Now evaluate duplicate TID arriving as receipt/check against current sandbox orders & evidence
                        val simReceiptParsed = ParsedPaymentResult(
                            amountPkr = baseAmt,
                            amountDecimalFormatted = "$baseAmt.00",
                            senderName = senderName,
                            senderPhoneRaw = "",
                            senderPhoneMasked = "",
                            transactionId = reuseTid,
                            timestampMs = nowMs,
                            direction = PaymentDirection.INCOMING,
                            provider = "EasyPaisa",
                            source = EvidenceChannel.RECEIPT,
                            strength = EvidenceStrength.WEAK,
                            parserId = "simulator_receipt_v1",
                            parserVersion = 1,
                            parserConfidence = ParserConfidence.HIGH,
                            contentHash = TextNormalizerAndHasher.sha256Hex("DUP_RECEIPT|$reuseTid|$nowMs")
                        )
                        val refreshedPair = repository.fetchEvidenceAndOrdersOnce(currentUserId)
                        val scopedEvSnapshots = refreshedPair.first.filter { it.isSynthetic }.map { it.toMatcherSnapshot() }
                        val scopedOrdSnapshots = refreshedPair.second.filter { it.isSynthetic }.map {
                            it.toMatcherSnapshot(watcherSettings.value.orderExpiryHours * 3600_000L)
                        }
                        val dupSnap = EvidenceSnapshot(
                            id = "sim_dup_check",
                            source = EvidenceChannel.RECEIPT,
                            strength = EvidenceStrength.WEAK,
                            provider = "EasyPaisa",
                            amountPkr = baseAmt,
                            senderName = senderName,
                            senderPhoneMasked = "",
                            transactionId = reuseTid,
                            receivedAtMs = nowMs,
                            parserId = "simulator_receipt_v1",
                            parserConfidence = ParserConfidence.HIGH,
                            contentHash = simReceiptParsed.contentHash,
                            isSynthetic = true
                        )
                        val dupEval = PaymentEvidenceMatcher.evaluateMatch(
                            evidence = dupSnap,
                            orders = scopedOrdSnapshots,
                            existingEvidence = scopedEvSnapshots,
                            nowMs = nowMs,
                            gracePeriodMs = watcherSettings.value.gracePeriodMinutes * 60_000L
                        )
                        val savedDupCheck = repository.upsertParsedPaymentEvidence(
                            parsed = simReceiptParsed,
                            isSynthetic = true
                        )
                        // If same TID existed in collection, also surface RED_FLAG directly via simulation result & notification
                        val redFlagEv = savedDupCheck.getOrNull()?.evidence ?: confirmedExisting
                        if (redFlagEv != null) {
                            PaymentMatchNotifier.notifyMatch(ctx.applicationContext, redFlagEv, dupEval)
                        }
                        _lastSimulationResult.value = SimulationRunResult(
                            scenario = scenario,
                            outcomeLabel = dupEval.outcome.name,
                            trustLevel = dupEval.trustLevel,
                            detailMessage = dupEval.redFlagReason.ifBlank { "Duplicate TID $reuseTid flagged." },
                            evidenceId = redFlagEv?.id
                        )
                        if (redFlagEv != null && savedDupCheck.getOrNull()?.isNewOrUpgraded == true) {
                            onOpenConfirmSheet(redFlagEv.id)
                        }
                    }

                    SimulationScenario.SMS_AND_NOTIFICATION -> {
                        val sharedTid = "BOTH$suffixTag"
                        val smsRes = PaymentCaptureCoordinator.ingestFromSource(
                            context = ctx,
                            source = SimulatorSource(EvidenceChannel.SMS),
                            input = RawEvidenceInput.SimulatorInput(
                                channel = EvidenceChannel.SMS,
                                provider = "EasyPaisa",
                                amountPkr = baseAmt,
                                senderName = senderName,
                                senderPhoneOrId = "3737",
                                transactionId = sharedTid,
                                timestampMs = nowMs - 10_000L,
                                rawSummaryText = "Trx ID $sharedTid Received Rs $baseAmt from $senderName"
                            ),
                            notifyUser = false,
                            nowMs = nowMs - 10_000L
                        )
                        val notifRes = PaymentCaptureCoordinator.ingestFromSource(
                            context = ctx,
                            source = SimulatorSource(EvidenceChannel.NOTIFICATION),
                            input = RawEvidenceInput.SimulatorInput(
                                channel = EvidenceChannel.NOTIFICATION,
                                provider = "EasyPaisa",
                                amountPkr = baseAmt,
                                senderName = senderName,
                                senderPhoneOrId = effectiveOrder?.customerPhone ?: "",
                                transactionId = sharedTid,
                                timestampMs = nowMs,
                                rawSummaryText = "EasyPaisa notification Rs $baseAmt from $senderName TID $sharedTid"
                            ),
                            notifyUser = true,
                            nowMs = nowMs
                        )
                        val ev = notifRes.evidence ?: smsRes.evidence
                        val eval = notifRes.evaluation ?: smsRes.evaluation
                        _lastSimulationResult.value = SimulationRunResult(
                            scenario = scenario,
                            outcomeLabel = "${eval?.outcome?.name ?: "MATCHED"} (SMS -> NOTIF MERGED)",
                            trustLevel = eval?.trustLevel ?: OrderTrustLevel.VERIFIED,
                            detailMessage = "SMS (${EvidenceStrength.MEDIUM}) upgraded by Notification (${EvidenceStrength.STRONG}) on TID $sharedTid.",
                            evidenceId = ev?.id
                        )
                        if (ev != null) onOpenConfirmSheet(ev.id)
                    }

                    SimulationScenario.FAKE_RECEIPT_MISSING_TID -> {
                        val fakeTid = "FAKE$suffixTag"
                        val scopedPhoneEvidence = currentSandboxEvidence.map { it.toMatcherSnapshot() }
                        val cross = PaymentEvidenceMatcher.crossCheckReceiptWithPhoneEvidence(
                            receiptTid = fakeTid,
                            detectedAmountPkr = baseAmt,
                            expectedAmountPkr = effectiveOrder?.remainingAmount ?: baseAmt,
                            linkedOrderId = effectiveOrder?.id,
                            phoneEvidence = scopedPhoneEvidence,
                            isSynthetic = true
                        )
                        val receiptParsed = ParsedPaymentResult(
                            amountPkr = baseAmt,
                            amountDecimalFormatted = "$baseAmt.00",
                            senderName = senderName,
                            senderPhoneRaw = "",
                            senderPhoneMasked = "",
                            transactionId = fakeTid,
                            timestampMs = nowMs,
                            direction = PaymentDirection.INCOMING,
                            provider = "EasyPaisa",
                            source = EvidenceChannel.RECEIPT,
                            strength = EvidenceStrength.WEAK,
                            parserId = "simulator_fake_receipt_v1",
                            parserVersion = 1,
                            parserConfidence = ParserConfidence.HIGH,
                            contentHash = TextNormalizerAndHasher.sha256Hex("FAKE_RCPT|$fakeTid|$nowMs")
                        )
                        val saved = ReceiptSource.Sandbox.capture(RawEvidenceInput.ReceiptInput(receiptParsed))
                        val storedRes = saved?.parsed?.let {
                            repository.upsertParsedPaymentEvidence(it, isSynthetic = true).getOrNull()
                        }
                        val storedEv = storedRes?.evidence
                        val redEval = MatchEvaluation(
                            outcome = MatchOutcomeType.RED_FLAG,
                            candidates = emptyList(),
                            trustLevel = cross.trustLevel,
                            redFlagReason = cross.confidenceNoteEn
                        )
                        if (storedEv != null) {
                            PaymentMatchNotifier.notifyMatch(ctx.applicationContext, storedEv, redEval)
                        }
                        _lastSimulationResult.value = SimulationRunResult(
                            scenario = scenario,
                            outcomeLabel = "RED_FLAG",
                            trustLevel = cross.trustLevel,
                            detailMessage = cross.confidenceNoteEn,
                            evidenceId = storedEv?.id
                        )
                        if (storedEv != null) onOpenConfirmSheet(storedEv.id)
                    }

                    SimulationScenario.PERSONAL_03XX_SMS -> {
                        val spoofRes = PaymentCaptureCoordinator.ingestFromSource(
                            context = ctx,
                            source = SimulatorSource(EvidenceChannel.SMS),
                            input = RawEvidenceInput.SimulatorInput(
                                channel = EvidenceChannel.SMS,
                                provider = "EasyPaisa",
                                amountPkr = baseAmt,
                                senderName = senderName,
                                senderPhoneOrId = "03001234567",
                                transactionId = tid,
                                timestampMs = nowMs,
                                rawSummaryText = "You have received Rs $baseAmt from 03001234567 TID $tid"
                            ),
                            notifyUser = true,
                            nowMs = nowMs
                        )
                        _lastSimulationResult.value = SimulationRunResult(
                            scenario = scenario,
                            outcomeLabel = spoofRes.evaluation?.outcome?.name ?: "RED_FLAG",
                            trustLevel = OrderTrustLevel.RED_FLAG,
                            detailMessage = spoofRes.dedupeReason.ifBlank {
                                "0300***4567 spoofed SMS blocked and logged as fake alert warning."
                            },
                            evidenceId = null
                        )
                    }

                    SimulationScenario.TWO_ORDERS_SAME_AMOUNT -> {
                        val matchingCount = currentSandboxOrders.count {
                            (it.parsedStatus == OrderStatus.PENDING || it.parsedStatus == OrderStatus.PARTIAL) &&
                                it.remainingAmount == baseAmt
                        }
                        if (matchingCount < 2) {
                            val needed = 2 - matchingCount
                            repeat(needed) { idx ->
                                repository.createOrder(
                                    customerName = if (idx == 0 && matchingCount == 0) "Sana Ali (Test A)" else "Hina Tariq (Test B)",
                                    customerPhone = if (idx == 0) "03005550001" else "03215550002",
                                    itemNote = "Same-amount test parcel ${idx + 1}",
                                    totalAmount = baseAmt,
                                    paidAmount = 0L,
                                    source = OrderSource.MANUAL,
                                    isSynthetic = true
                                )
                            }
                        }
                        val simInput = RawEvidenceInput.SimulatorInput(
                            channel = EvidenceChannel.NOTIFICATION,
                            provider = "EasyPaisa",
                            amountPkr = baseAmt,
                            senderName = "",
                            senderPhoneOrId = "",
                            transactionId = tid,
                            timestampMs = nowMs,
                            rawSummaryText = "EasyPaisa received Rs $baseAmt TID $tid"
                        )
                        val res = PaymentCaptureCoordinator.ingestFromSource(
                            context = ctx,
                            source = SimulatorSource(EvidenceChannel.NOTIFICATION),
                            input = simInput,
                            notifyUser = true,
                            nowMs = nowMs
                        )
                        val ev = res.evidence
                        val eval = res.evaluation
                        _lastSimulationResult.value = SimulationRunResult(
                            scenario = scenario,
                            outcomeLabel = eval?.outcome?.name ?: "AMBIGUOUS",
                            trustLevel = eval?.trustLevel ?: OrderTrustLevel.UNCONFIRMED,
                            detailMessage = "Matched ${eval?.candidates?.size ?: 0} open sandbox orders with Rs. $baseAmt. Confirm Sheet lets you pick.",
                            evidenceId = ev?.id
                        )
                        if (ev != null) onOpenConfirmSheet(ev.id)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Simulator error [${e::class.java.simpleName}]: ${e.message}", e)
                _snackbarMessage.value = e.localizedMessage ?: "Simulation failed."
            } finally {
                _simulationBusy.value = false
            }
        }
    }

    private fun buildSimulationDetail(
        eval: MatchEvaluation?,
        dedupeReason: String,
        tid: String?
    ): String {
        if (eval == null) return dedupeReason.ifBlank { "Simulated evidence processed." }
        val topRef = eval.candidates.firstOrNull()?.order?.orderRef
        return when (eval.outcome) {
            MatchOutcomeType.MATCHED -> "Matched order ${topRef ?: ""} (TID ${tid ?: ""}). Confirm in sheet to mark PAID."
            MatchOutcomeType.PARTIAL -> "Partial payment on ${topRef ?: "order"}; remaining shortfall Rs. ${eval.shortfallAfterPkr}."
            MatchOutcomeType.OVERPAID -> "Overpaid on ${topRef ?: "order"} by Rs. ${eval.overpaidDiffPkr}."
            MatchOutcomeType.AMBIGUOUS -> "Multiple open orders match amount; seller picks customer."
            MatchOutcomeType.NO_MATCH -> "No active non-expired order matched."
            MatchOutcomeType.DUPLICATE -> dedupeReason.ifBlank { "Duplicate alert merged/ignored." }
            MatchOutcomeType.RED_FLAG -> eval.redFlagReason.ifBlank { "Red flag raised." }
        }
    }

    fun deleteAllSandboxData() {
        viewModelScope.launch {
            repository.deleteAllSandboxData()
                .onSuccess { count ->
                    _lastSimulationResult.value = null
                    _simBuyerState.value = SimulatedBuyerReplyState()
                    _snackbarMessage.value = bi(
                        language.value,
                        "Deleted $count synthetic sandbox record(s).",
                        "$count sandbox test record delete ho gaye."
                    )
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not delete sandbox data."
                }
        }
    }

    // --- PAYMENT VERIFICATION ---

    fun analyzeScreenshot(
        bitmap: Bitmap,
        expectedAmountPkr: Long,
        customerName: String,
        customerPhone: String,
        linkedOrderId: String? = null
    ) {
        val currentShop = (shopProfile.value as? DataUiState.Success)?.data ?: ShopProfile()
        viewModelScope.launch {
            _checkState.value = CheckUiState.Analyzing
            try {
                val rawResult = aiRepository.analyzeReceiptImage(
                    bitmap = bitmap,
                    expectedAmountPkr = expectedAmountPkr,
                    customerName = customerName,
                    customerPhone = customerPhone,
                    sellerShop = currentShop,
                    linkedOrderId = linkedOrderId
                )
                val afterDup = applyDuplicateTidGuard(rawResult)
                _checkState.value = CheckUiState.ResultReady(applyPhoneEvidenceCrossCheck(afterDup))
            } catch (e: CancellationException) {
                throw e
            } catch (e: VisionUnavailableException) {
                Log.e(SAKHI_BOT_LOG_TAG, "Receipt vision unavailable: ${e.message}", e)
                _checkState.value = CheckUiState.Error(
                    message = e.message ?: "No free vision model is available right now. Please use SMS text verification instead.",
                    visionUnavailable = true
                )
            } catch (e: Exception) {
                Log.e(SAKHI_BOT_LOG_TAG, "Screenshot analysis error [${e::class.java.simpleName}]: ${e.message}", e)
                _checkState.value = CheckUiState.Error(
                    message = e.message?.takeIf { it.isNotBlank() } ?: "Could not analyze receipt. Please try again."
                )
            }
        }
    }

    fun analyzeSms(
        smsText: String,
        senderNumber: String,
        expectedAmountPkr: Long,
        customerName: String,
        linkedOrderId: String? = null
    ) {
        if (smsText.isBlank()) {
            _checkState.value = CheckUiState.Error("Please paste the payment SMS text first.")
            return
        }
        val currentShop = (shopProfile.value as? DataUiState.Success)?.data ?: ShopProfile()
        viewModelScope.launch {
            _checkState.value = CheckUiState.Analyzing
            try {
                val rawResult = aiRepository.analyzePaymentSms(
                    smsText = smsText,
                    senderNumber = senderNumber,
                    expectedAmountPkr = expectedAmountPkr,
                    customerName = customerName,
                    sellerShop = currentShop,
                    linkedOrderId = linkedOrderId
                )
                _checkState.value = CheckUiState.ResultReady(applyDuplicateTidGuard(rawResult))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(SAKHI_BOT_LOG_TAG, "SMS analysis error [${e::class.java.simpleName}]: ${e.message}", e)
                _checkState.value = CheckUiState.Error(
                    message = e.message?.takeIf { it.isNotBlank() } ?: "Could not analyze SMS. Please try again."
                )
            }
        }
    }

    /**
     * Prevents receipt-replay scams where a buyer reuses the same genuine Transaction ID (TID)
     * across multiple orders within the active real/sandbox scope.
     */
    private fun applyDuplicateTidGuard(result: AnalysisResult): AnalysisResult {
        val normalizedTid = result.transactionId.replace(Regex("[^A-Za-z0-9]"), "").uppercase()
        if (normalizedTid.length < 5) return result

        val savedChecks = (paymentChecks.value as? DataUiState.Success)?.data ?: return result
        val previousMatch = savedChecks.firstOrNull { saved ->
            val savedNorm = saved.transactionId.replace(Regex("[^A-Za-z0-9]"), "").uppercase()
            savedNorm.length >= 5 && savedNorm == normalizedTid
        } ?: return result

        val dupFlag = "Duplicate Transaction ID (${result.transactionId}) was already used in an earlier check!"
        return result.copy(
            verdict = PaymentVerdict.SCAM_ALERT,
            redFlags = (listOf(dupFlag) + result.redFlags).take(10),
            summaryEn = "Scam Alert! This Transaction ID (${result.transactionId}) was already used on an earlier payment (${previousMatch.senderName.ifBlank { "previous order" }}). Do not ship!",
            summaryUrdu = "Khabardar! Yeh Transaction ID (${result.transactionId}) pehle bhi istemal ho chuki hai. Purani receipt dobara bheji gayi hai, parcel mat bhejein!",
            crossCheckTrustLevel = OrderTrustLevel.RED_FLAG
        )
    }

    private fun applyPhoneEvidenceCrossCheck(result: AnalysisResult): AnalysisResult {
        val phoneEvidenceList = (paymentEvidence.value as? DataUiState.Success)?.data ?: emptyList()
        val isSandbox = _sandboxMode.value
        val receiptParsed = ParsedPaymentResult(
            amountPkr = result.detectedAmount.coerceAtLeast(0L),
            amountDecimalFormatted = "${result.detectedAmount.coerceAtLeast(0L)}.00",
            senderName = result.senderName,
            senderPhoneRaw = result.senderPhone,
            senderPhoneMasked = result.senderPhone,
            transactionId = result.transactionId,
            timestampMs = System.currentTimeMillis(),
            direction = PaymentDirection.INCOMING,
            provider = result.provider,
            source = EvidenceChannel.RECEIPT,
            strength = EvidenceStrength.WEAK,
            parserId = "receipt_source_v1",
            parserVersion = 1,
            parserConfidence = ParserConfidence.HIGH,
            contentHash = TextNormalizerAndHasher.sha256Hex("RCPT|${result.transactionId}|${result.detectedAmount}")
        )
        ReceiptSource(isSynthetic = isSandbox).capture(RawEvidenceInput.ReceiptInput(receiptParsed))

        val cross = PaymentEvidenceMatcher.crossCheckReceiptWithPhoneEvidence(
            receiptTid = result.transactionId,
            detectedAmountPkr = result.detectedAmount,
            expectedAmountPkr = result.expectedAmount,
            linkedOrderId = result.linkedOrderId,
            phoneEvidence = phoneEvidenceList.map { it.toMatcherSnapshot() },
            isSynthetic = isSandbox
        )
        val mergedFlags = (cross.addedRedFlags + result.redFlags).distinct().take(10)
        val upgradedVerdict = if (cross.shouldUpgradeToScamAlert) {
            PaymentVerdict.SCAM_ALERT
        } else {
            result.verdict
        }
        val extraNote = if (_language.value == AppLanguage.ROMAN_URDU) cross.confidenceNoteUrdu else cross.confidenceNoteEn
        return result.copy(
            verdict = upgradedVerdict,
            redFlags = mergedFlags,
            summaryEn = if (cross.shouldUpgradeToScamAlert) cross.confidenceNoteEn else result.summaryEn,
            summaryUrdu = if (cross.shouldUpgradeToScamAlert) cross.confidenceNoteUrdu else result.summaryUrdu,
            confidenceNote = extraNote,
            crossCheckTrustLevel = cross.trustLevel,
            matchedPhoneEvidenceId = cross.matchedEvidenceId,
            matchedPhoneStrength = cross.matchedStrength
        )
    }

    fun saveCurrentAnalysis(result: AnalysisResult) {
        viewModelScope.launch {
            repository.savePaymentCheck(result, isSynthetic = _sandboxMode.value)
                .onSuccess {
                    val current = _checkState.value
                    if (current is CheckUiState.ResultReady) {
                        _checkState.value = CheckUiState.ResultReady(
                            current.result.copy(savedToHistory = true)
                        )
                    }
                    _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Check record save ho gaya!"
                    } else {
                        "Verification check saved!"
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Failed to save check."
                }
        }
    }

    fun applyVerifiedPaymentToOrder(result: AnalysisResult, order: CustomerOrder) {
        viewModelScope.launch {
            repository.savePaymentCheck(result, isSynthetic = order.isSynthetic)
            val amountToRecord = result.detectedAmount.coerceAtLeast(1L)
            val markVerified = result.shortfallAmount == 0L
            repository.recordOrderPayment(order, amountToRecord, markVerified = markVerified)
                .onSuccess {
                    val current = _checkState.value
                    if (current is CheckUiState.ResultReady) {
                        _checkState.value = CheckUiState.ResultReady(
                            current.result.copy(savedToHistory = true)
                        )
                    }
                    _snackbarMessage.value = if (markVerified) {
                        if (_language.value == AppLanguage.ROMAN_URDU) {
                            "Order ${order.orderRef} Verified aur Paid mark ho gaya!"
                        } else {
                            "Order ${order.orderRef} verified & marked PAID!"
                        }
                    } else {
                        if (_language.value == AppLanguage.ROMAN_URDU) {
                            "Partial payment update ho gayi, baqi hisab save hai!"
                        } else {
                            "Partial payment recorded, remaining balance updated!"
                        }
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not update order."
                }
        }
    }

    fun deletePaymentCheck(checkId: String) {
        viewModelScope.launch {
            repository.deletePaymentCheck(checkId)
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Failed to delete check."
                }
        }
    }

    // --- ORDERS & TRANSACTIONS ---

    fun createOrder(
        customerName: String,
        customerPhone: String,
        itemNote: String,
        totalAmount: Long,
        paidAmount: Long,
        source: OrderSource = OrderSource.MANUAL
    ) {
        val profile = (shopProfile.value as? DataUiState.Success)?.data
            ?: appContext?.let { BotLocalCache.readProfile(it) }
            ?: ShopProfile()
        val ref = PaymentQrGenerator.generateOrderRef()
        val remainingAmount = (totalAmount - paidAmount).coerceAtLeast(0L)
        val linkAmount = remainingAmount.takeIf { it > 0L } ?: totalAmount
        val link = PaymentQrGenerator.buildPaymentLink(
            shop = profile,
            orderRef = ref,
            amountPkr = linkAmount,
            itemSummary = itemNote.ifBlank { "Order" }
        )
        val isSynthetic = _sandboxMode.value
        viewModelScope.launch {
            repository.createOrder(
                customerName = customerName,
                customerPhone = customerPhone,
                itemNote = itemNote,
                totalAmount = totalAmount,
                paidAmount = paidAmount,
                orderRef = ref,
                source = source,
                paymentLink = link,
                verified = paidAmount >= totalAmount && totalAmount > 0L,
                expiryHours = watcherSettings.value.orderExpiryHours,
                isSynthetic = isSynthetic
            ).onSuccess {
                _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                    "Order $ref save ho gaya!"
                } else {
                    "Order $ref added with payment QR & link!"
                }
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Could not save order."
            }
        }
    }

    fun createCustomAmountOrder(
        amountPkr: Long,
        customerName: String,
        note: String,
        onDraftReady: (CustomerOrder) -> Unit,
        onSavedOrderId: (orderRef: String, savedId: String) -> Unit = { _, _ -> }
    ) {
        val profile = (shopProfile.value as? DataUiState.Success)?.data
            ?: appContext?.let { BotLocalCache.readProfile(it) }
            ?: ShopProfile()
        val safeTotal = amountPkr.coerceIn(1L, 100_000_000L)
        val cleanName = SakhiOutputSanitizer.sanitize(customerName, "")
            .trim()
            .ifBlank { "Customer" }
            .take(100)
        val cleanNote = SakhiOutputSanitizer.sanitize(note, "")
            .trim()
            .ifBlank { "Custom Amount" }
            .take(200)
        val ref = PaymentQrGenerator.generateOrderRef()
        val link = PaymentQrGenerator.buildPaymentLink(
            shop = profile,
            orderRef = ref,
            amountPkr = safeTotal,
            itemSummary = cleanNote
        )
        val isSynthetic = _sandboxMode.value
        val draftOrder = CustomerOrder(
            id = "",
            userId = currentUserId,
            customerName = cleanName,
            customerPhone = "",
            itemNote = cleanNote,
            orderRef = ref,
            source = OrderSource.MANUAL.name,
            paymentLink = link,
            verified = false,
            totalAmount = safeTotal,
            paidAmount = 0L,
            status = OrderStatus.PENDING.name,
            isSynthetic = isSynthetic
        )
        onDraftReady(draftOrder)

        viewModelScope.launch {
            repository.createOrder(
                customerName = cleanName,
                customerPhone = "",
                itemNote = cleanNote,
                totalAmount = safeTotal,
                paidAmount = 0L,
                orderRef = ref,
                source = OrderSource.MANUAL,
                paymentLink = link,
                verified = false,
                expiryHours = watcherSettings.value.orderExpiryHours,
                isSynthetic = isSynthetic
            ).onSuccess { savedId ->
                onSavedOrderId(ref, savedId)
                _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                    "Custom QR $ref save ho gaya!"
                } else {
                    "Custom QR $ref saved to Orders!"
                }
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "QR created, but could not save order."
            }
        }
    }

    fun recordOrderPayment(order: CustomerOrder, addedAmount: Long, markVerified: Boolean = false) {
        viewModelScope.launch {
            repository.recordOrderPayment(order, addedAmount, markVerified = markVerified)
                .onSuccess {
                    _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Payment update ho gayi!"
                    } else {
                        "Payment recorded!"
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not update payment."
                }
        }
    }

    fun deleteOrder(orderId: String) {
        viewModelScope.launch {
            repository.deleteOrder(orderId)
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Failed to delete order."
                }
        }
    }

    // --- PAYMENT EVIDENCE CAPTURE, MATCHING & PRIVACY ---

    fun evaluateOrderMatch(evidence: PaymentEvidence): MatchEvaluation {
        val ordersList = (rawOrders.value as? DataUiState.Success)?.data
            ?.filter { it.isSynthetic == evidence.isSynthetic }
            ?: emptyList()
        val evidenceList = (rawPaymentEvidence.value as? DataUiState.Success)?.data
            ?.filter { it.isSynthetic == evidence.isSynthetic }
            ?: emptyList()
        val settings = watcherSettings.value
        val expiryMs = settings.orderExpiryHours * 3600_000L
        val graceMs = settings.gracePeriodMinutes * 60_000L
        return PaymentEvidenceMatcher.evaluateMatch(
            evidence = evidence.toMatcherSnapshot(),
            orders = ordersList.map { it.toMatcherSnapshot(expiryMs) },
            existingEvidence = evidenceList.map { it.toMatcherSnapshot() },
            nowMs = System.currentTimeMillis(),
            gracePeriodMs = graceMs
        )
    }

    fun confirmEvidenceForOrder(evidence: PaymentEvidence, order: CustomerOrder) {
        if (evidence.isSynthetic != order.isSynthetic) {
            _snackbarMessage.value = "Cannot mix sandbox and real records."
            return
        }
        if (order.parsedStatus == OrderStatus.PAID) {
            _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                "Order ${order.orderRef} pehle se PAID hai."
            } else {
                "Order ${order.orderRef} is already marked PAID."
            }
            return
        }
        val trust = if (evidence.parsedStrength == EvidenceStrength.STRONG &&
            evidence.parsedConfidence == ParserConfidence.HIGH &&
            order.remainingAmount == evidence.amountPkr
        ) {
            OrderTrustLevel.VERIFIED
        } else {
            OrderTrustLevel.UNCONFIRMED
        }
        // Only real orders send automatic PAID/PARTIAL notifications through the linked-devices bridge
        val shouldNotifyBuyer = !order.isSynthetic && (
            order.customerPhone.isNotBlank() ||
                order.parsedSource == OrderSource.WHATSAPP_BOT
            )

        viewModelScope.launch {
            repository.confirmPaymentMatch(
                order = order,
                evidence = evidence,
                amountToApply = evidence.amountPkr.coerceAtLeast(1L),
                trustLevel = trust,
                markNotifyBuyer = shouldNotifyBuyer
            ).onSuccess {
                val isFull = (order.paidAmount + evidence.amountPkr) >= order.totalAmount
                _snackbarMessage.value = if (isFull) {
                    if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Order ${order.orderRef} PAID mark ho gaya!"
                    } else {
                        "Order ${order.orderRef} confirmed and marked PAID!"
                    }
                } else {
                    if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Partial payment save ho gayi. Baqi hisab update hai!"
                    } else {
                        "Partial payment recorded on ${order.orderRef}!"
                    }
                }
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Could not confirm payment."
            }
        }
    }

    fun rejectEvidenceMatch(evidence: PaymentEvidence) {
        viewModelScope.launch {
            repository.updateEvidenceMatch(
                evidenceId = evidence.id,
                matchedOrderId = "",
                matchState = MatchState.REJECTED
            ).onSuccess {
                _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                    "Match hata diya gaya."
                } else {
                    "Match dismissed. Evidence moved to Unmatched."
                }
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Failed to dismiss match."
            }
        }
    }

    fun markOrderDisputed(order: CustomerOrder) {
        viewModelScope.launch {
            repository.updateOrderStatusAndTrust(order.id, OrderStatus.DISPUTED, OrderTrustLevel.RED_FLAG)
                .onSuccess {
                    _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Order ${order.orderRef} Disputed mark ho gaya."
                    } else {
                        "Order ${order.orderRef} marked Disputed."
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not update order."
                }
        }
    }

    fun unflagOrder(order: CustomerOrder) {
        val restoredStatus = when {
            order.paidAmount >= order.totalAmount && order.totalAmount > 0L -> OrderStatus.PAID
            order.paidAmount > 0L -> OrderStatus.PARTIAL
            else -> OrderStatus.PENDING
        }
        val restoredTrust = if (order.paidAmount > 0L) OrderTrustLevel.VERIFIED else OrderTrustLevel.UNCONFIRMED
        viewModelScope.launch {
            repository.updateOrderStatusAndTrust(order.id, restoredStatus, restoredTrust)
                .onSuccess {
                    _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Order ${order.orderRef} ka Red Flag hata diya gaya (Unflagged)."
                    } else {
                        "Order ${order.orderRef} unflagged."
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not unflag order."
                }
        }
    }

    fun trigger48hSmsCatchupScan(manualRefresh: Boolean = false) {
        val ctx = appContext ?: return
        if (_isScanningSms.value) return
        viewModelScope.launch {
            _isScanningSms.value = true
            try {
                val summary = SmsInboxScanner.scanLast48Hours(ctx, notifyNewMatches = !manualRefresh)
                if (manualRefresh) {
                    _snackbarMessage.value = when {
                        summary.fakeAlertCount > 0 ->
                            if (_language.value == AppLanguage.ROMAN_URDU) {
                                "${summary.fakeAlertCount} mashkook 03XX SMS alert pakray gaye!"
                            } else {
                                "Detected ${summary.fakeAlertCount} fake personal-number SMS warning(s)."
                            }
                        summary.newEvidenceCount > 0 ->
                            if (_language.value == AppLanguage.ROMAN_URDU) {
                                "${summary.newEvidenceCount} nayi payment alert mili!"
                            } else {
                                "Found ${summary.newEvidenceCount} new payment alert(s) in last 48h."
                            }
                        else ->
                            if (_language.value == AppLanguage.ROMAN_URDU) {
                                "48 ghantay ke SMS check ho gaye, sab up to date hai."
                            } else {
                                "Checked last 48h SMS alerts. Everything is up to date."
                            }
                    }
                }
            } finally {
                _isScanningSms.value = false
            }
        }
    }

    fun deleteAllPaymentEvidence() {
        viewModelScope.launch {
            repository.deleteAllPaymentEvidence()
                .onSuccess { deletedCount ->
                    appContext?.let { PaymentWatcherPrefs.clearLocalEvidenceAndWarnings(it) }
                    _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Tamam payment evidence ($deletedCount records) delete ho gaya."
                    } else {
                        "Deleted $deletedCount payment evidence record(s) and cleared local alerts."
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not delete payment evidence."
                }
        }
    }

    fun setWatcherPaused(paused: Boolean) {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.setPaused(ctx, paused)
        if (!paused) {
            PaymentQrGenerator.requestNotificationListenerRebind(ctx)
        }
        _snackbarMessage.value = if (paused) {
            bi(language.value, "Payment watcher paused. No alerts are read.", "Payment watcher ruk gaya hai.")
        } else {
            bi(language.value, "Payment watcher resumed.", "Payment watcher dubara shuru ho gaya.")
        }
    }

    fun setSampleCollectorEnabled(enabled: Boolean) {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.setSampleCollectorEnabled(ctx, enabled)
    }

    fun setAiFallbackEnabled(enabled: Boolean) {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.setAiFallbackEnabled(ctx, enabled)
    }

    fun setOrderExpiryHours(hours: Int) {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.setOrderExpiryHours(ctx, hours)
    }

    fun setGracePeriodMinutes(minutes: Int) {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.setGracePeriodMinutes(ctx, minutes)
    }

    fun deleteCollectorSample(sampleId: String) {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.deleteCollectorSample(ctx, sampleId)
    }

    fun clearCollectorSamples() {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.clearCollectorSamples(ctx)
    }

    fun exportCollectorSamplesTxt(): Uri? {
        val ctx = appContext ?: return null
        return PaymentWatcherPrefs.exportCollectorSamplesTxt(ctx)
    }

    fun addCustomSmsSender(sender: String): Boolean {
        val ctx = appContext ?: return false
        val added = PaymentWatcherPrefs.addAllowlistedSmsSender(ctx, sender)
        if (!added) {
            _snackbarMessage.value = bi(
                language.value,
                "Personal 03XX mobile numbers cannot be added as official SMS senders.",
                "Personal 03XX mobile number official list mein add nahi ho sakta."
            )
        }
        return added
    }

    fun removeCustomSmsSender(sender: String) {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.removeAllowlistedSmsSender(ctx, sender)
    }

    fun resetDefaultSmsSenders() {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.resetDefaultSmsSenders(ctx)
    }

    fun toggleCustomBankPackage(packageName: String, appLabel: String, enabled: Boolean) {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.toggleCustomBankPackage(ctx, packageName, appLabel, enabled)
    }

    fun dismissFakeAlertWarning(id: String) {
        val ctx = appContext ?: return
        PaymentWatcherPrefs.dismissFakeAlertWarning(ctx, id)
    }

    // --- FLAGGED BUYERS ---

    fun flagBuyer(
        buyerName: String,
        phoneNumber: String,
        reason: ScamReason,
        notes: String
    ) {
        viewModelScope.launch {
            repository.flagBuyer(buyerName, phoneNumber, reason, notes)
                .onSuccess {
                    _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Number Scammer List mein add ho gaya!"
                    } else {
                        "Added to your Scammer Watchlist!"
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Could not flag buyer."
                }
        }
    }

    fun deleteFlaggedBuyer(buyerId: String) {
        viewModelScope.launch {
            repository.deleteFlaggedBuyer(buyerId)
                .onSuccess {
                    _snackbarMessage.value = if (_language.value == AppLanguage.ROMAN_URDU) {
                        "Buyer ko Scammer List se hata diya gaya (Unflagged)."
                    } else {
                        "Buyer unflagged and removed from Scammer Watchlist."
                    }
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Failed to unflag buyer."
                }
        }
    }

    fun findFlaggedMatch(phone: String, name: String): FlaggedBuyer? {
        val state = flaggedBuyers.value
        if (state !is DataUiState.Success) return null
        val cleanPhone = phone.replace(Regex("[^0-9]"), "")
        val cleanName = name.trim().lowercase()
        return state.data.firstOrNull { buyer ->
            val bPhone = buyer.phoneNumber.replace(Regex("[^0-9]"), "")
            val bName = buyer.buyerName.trim().lowercase()
            (cleanPhone.length >= 7 && bPhone.isNotBlank() && bPhone.endsWith(cleanPhone.takeLast(7))) ||
                (cleanName.length >= 3 && bName.isNotBlank() && bName == cleanName)
        }
    }

    fun findOrderById(orderId: String?): CustomerOrder? {
        if (orderId.isNullOrBlank()) return null
        val list = (rawOrders.value as? DataUiState.Success)?.data ?: return null
        return list.firstOrNull { it.id == orderId }
    }

    fun findEvidenceById(evidenceId: String?): PaymentEvidence? {
        if (evidenceId.isNullOrBlank()) return null
        val list = (rawPaymentEvidence.value as? DataUiState.Success)?.data ?: return null
        return list.firstOrNull { it.id == evidenceId }
    }

    private fun bi(lang: AppLanguage, en: String, urdu: String): String =
        if (lang == AppLanguage.ROMAN_URDU) urdu else en

    private companion object {
        const val TAG = "SakhiViewModel"
        const val STOP_TIMEOUT_MS = 5000L
        const val HEARTBEAT_MIN_GAP_MS = 60L * 60L * 1000L
        const val HEARTBEAT_INTERVAL_MS = 6L * 60L * 60L * 1000L
    }
}
