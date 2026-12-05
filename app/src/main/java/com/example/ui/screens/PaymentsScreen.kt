package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsPaused
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.AppLanguage
import com.example.data.CustomerOrder
import com.example.data.FlaggedBuyer
import com.example.data.MatchState
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.data.PaymentEvidence
import com.example.data.ShopProfile
import com.example.payment.capture.PaymentWatcherSettings
import com.example.payment.capture.SmsInboxScanner
import com.example.payment.capture.WatcherRuntimeStatus
import com.example.payment.matcher.MatchEvaluation
import com.example.payment.matcher.MatchOutcomeType
import com.example.payment.parser.FakeAlertEvent
import com.example.ui.components.InlineErrorBanner
import com.example.ui.components.PaymentQrDialog
import com.example.ui.components.QuickAddPaymentDialog
import com.example.ui.components.QuickNewOrderDialog
import com.example.ui.components.SakhiEmptyStateCard
import com.example.ui.components.SourceStrengthPill
import com.example.ui.components.TransactionOrderCard
import com.example.ui.components.boutiqueAtmosphere
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonBorder
import com.example.ui.theme.DangerCrimsonContainer
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldBorder
import com.example.ui.theme.SafeEmeraldContainer
import com.example.util.PaymentQrGenerator
import com.example.util.bi
import com.example.util.formatPkr
import com.example.util.formatShortDate
import com.example.util.orderStatusLabel
import com.example.util.orderTrustLabel
import com.example.util.scamReasonLabel
import com.example.viewmodel.DataUiState
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentsScreen(
    language: AppLanguage,
    shopProfile: ShopProfile,
    ordersState: DataUiState<List<CustomerOrder>>,
    evidenceState: DataUiState<List<PaymentEvidence>>,
    watcherSettings: PaymentWatcherSettings,
    isScanningSms: Boolean,
    evaluateMatch: (PaymentEvidence) -> MatchEvaluation,
    onPullRefreshScan: () -> Unit,
    onTogglePause: (Boolean) -> Unit,
    onOpenEvidenceConfirm: (PaymentEvidence) -> Unit,
    onOpenVerifyPayment: (CustomerOrder?) -> Unit,
    onCreateManualOrder: (name: String, phone: String, item: String, total: Long, paid: Long) -> Unit,
    onRecordOrderPayment: (CustomerOrder, Long) -> Unit,
    onDeleteOrder: (String) -> Unit,
    onMarkOrderDisputed: (CustomerOrder) -> Unit,
    onDismissFakeAlert: (String) -> Unit,
    onOpenKeepRunning: () -> Unit,
    onOpenPermissionsPrivacy: () -> Unit,
    onOpenDetectorSettings: () -> Unit,
    onShowMessage: (String) -> Unit,
    flaggedBuyers: List<FlaggedBuyer> = emptyList(),
    onUnflagBuyer: (String) -> Unit = {},
    onUnflagOrder: (CustomerOrder) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ordersList = (ordersState as? DataUiState.Success)?.data ?: emptyList()
    val evidenceList = (evidenceState as? DataUiState.Success)?.data ?: emptyList()

    // 0 = Watcher & Alerts, 1 = Orders & Payments
    var selectedSection by rememberSaveable { mutableIntStateOf(0) }
    var qrOrderTarget by remember { mutableStateOf<CustomerOrder?>(null) }
    var paymentDialogOrder by remember { mutableStateOf<CustomerOrder?>(null) }
    var showNewOrderDialog by remember { mutableStateOf(false) }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    var listenerEnabled by remember { mutableStateOf(PaymentQrGenerator.isNotificationListenerEnabled(context)) }
    var smsAllGranted by remember {
        mutableStateOf(
            SmsInboxScanner.hasReadSmsPermission(context) && SmsInboxScanner.hasReceiveSmsPermission(context)
        )
    }
    var postNotifGranted by remember {
        mutableStateOf(SmsInboxScanner.hasPostNotificationsPermission(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerEnabled = PaymentQrGenerator.isNotificationListenerEnabled(context)
                smsAllGranted = SmsInboxScanner.hasReadSmsPermission(context) &&
                    SmsInboxScanner.hasReceiveSmsPermission(context)
                postNotifGranted = SmsInboxScanner.hasPostNotificationsPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasAnySmsPerm = SmsInboxScanner.hasReadSmsPermission(context) ||
        SmsInboxScanner.hasReceiveSmsPermission(context)
    val allPermissionsGranted = listenerEnabled && smsAllGranted && postNotifGranted

    val watcherStatus = remember(listenerEnabled, watcherSettings) {
        when {
            watcherSettings.isPaused -> WatcherRuntimeStatus.PAUSED
            !listenerEnabled -> WatcherRuntimeStatus.NEEDS_PERMISSION
            !watcherSettings.serviceBound -> WatcherRuntimeStatus.DISCONNECTED_OFF
            else -> WatcherRuntimeStatus.ACTIVE_ON
        }
    }

    val evaluatedEvidence = remember(evidenceList, ordersList) {
        evidenceList.map { ev -> ev to evaluateMatch(ev) }
    }

    val attentionItems = remember(evaluatedEvidence) {
        evaluatedEvidence.filter { (ev, eval) ->
            val st = ev.parsedMatchState
            st == MatchState.SUGGESTED ||
                (st == MatchState.UNMATCHED && eval.outcome in setOf(
                    MatchOutcomeType.MATCHED,
                    MatchOutcomeType.AMBIGUOUS,
                    MatchOutcomeType.PARTIAL,
                    MatchOutcomeType.OVERPAID,
                    MatchOutcomeType.RED_FLAG
                ))
        }
    }

    val attentionIds = remember(attentionItems) { attentionItems.map { it.first.id }.toSet() }

    val unmatchedItems = remember(evaluatedEvidence, attentionIds) {
        evaluatedEvidence.filter { (ev, _) ->
            ev.id !in attentionIds &&
                (ev.parsedMatchState == MatchState.UNMATCHED || ev.parsedMatchState == MatchState.REJECTED)
        }
    }

    val waitingOrders = remember(ordersList) {
        ordersList.filter {
            it.parsedStatus == OrderStatus.PENDING || it.parsedStatus == OrderStatus.PARTIAL
        }
    }

    val historyEvidence = remember(evaluatedEvidence) {
        evaluatedEvidence.filter { (ev, _) -> ev.parsedMatchState == MatchState.CONFIRMED }
    }
    val historyOrders = remember(ordersList) {
        ordersList.filter {
            it.parsedStatus == OrderStatus.PAID ||
                it.parsedStatus == OrderStatus.EXPIRED ||
                it.parsedStatus == OrderStatus.DISPUTED
        }
    }

    PullToRefreshBox(
        isRefreshing = isScanningSms,
        onRefresh = onPullRefreshScan,
        modifier = modifier
            .fillMaxSize()
            .boutiqueAtmosphere()
    ) {
        Box(contentAlignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .testTag("payments_list")
            ) {
                // Top Section Toggle: Alerts & Watcher | Orders & Payments
                item {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(4.dp)
                        ) {
                            PaymentsSectionTab(
                                label = bi(language, "Alerts & Watcher", "Alerts Aur Watcher"),
                                selected = selectedSection == 0,
                                onClick = { selectedSection = 0 },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("payments_tab_watcher")
                            )
                            PaymentsSectionTab(
                                label = bi(language, "Orders (${ordersList.size})", "Orders (${ordersList.size})"),
                                selected = selectedSection == 1,
                                onClick = { selectedSection = 1 },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("payments_tab_orders")
                            )
                        }
                    }
                }

                if (selectedSection == 0) {
                    // 1. Live Payment Watcher Status Banner
                    item {
                        PaymentWatcherStatusCard(
                            language = language,
                            status = watcherStatus,
                            isPaused = watcherSettings.isPaused,
                            hasSmsPermission = hasAnySmsPerm,
                            allPermissionsGranted = allPermissionsGranted,
                            isScanning = isScanningSms,
                            onTogglePause = onTogglePause,
                            onFixClick = onOpenPermissionsPrivacy,
                            onScanNowClick = onPullRefreshScan,
                            onOpenKeepRunning = onOpenKeepRunning,
                            onOpenPermissions = onOpenPermissionsPrivacy,
                            onOpenSettings = onOpenDetectorSettings
                        )
                    }

                // 2. Fake Personal-Number SMS Warnings (if any triggered)
                if (watcherSettings.fakeAlertWarnings.isNotEmpty()) {
                    items(watcherSettings.fakeAlertWarnings, key = { "fake_${it.id}" }) { fakeAlert ->
                        FakeAlertWarningCard(
                            event = fakeAlert,
                            language = language,
                            onDismiss = { onDismissFakeAlert(fakeAlert.id) }
                        )
                    }
                }

                if (evidenceState is DataUiState.Error) {
                    item { InlineErrorBanner(message = evidenceState.message) }
                }

                // 3. Section: Needs your attention
                item {
                    SectionHeading(
                        icon = Icons.Filled.Warning,
                        title = bi(
                            language,
                            "Needs your attention (${attentionItems.size})",
                            "Tawajjah Zaroori (${attentionItems.size})"
                        ),
                        accent = if (attentionItems.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (attentionItems.isEmpty()) {
                    item {
                        SakhiEmptyStateCard(
                            title = bi(language, "Nothing waiting for review", "Review Ke Liye Kuch Baqi Nahi"),
                            subtitle = bi(
                                language,
                                "Wallet notifications and official SMS alerts will appear here automatically to confirm.",
                                "Wallet notifications aur official SMS alerts confirm karne ke liye yahan khud aayein ge."
                            )
                        )
                    }
                } else {
                    items(attentionItems, key = { "att_${it.first.id}" }) { (ev, eval) ->
                        EvidenceAttentionCard(
                            evidence = ev,
                            evaluation = eval,
                            orders = ordersList,
                            language = language,
                            onReviewClick = { onOpenEvidenceConfirm(ev) }
                        )
                    }
                }

                // 4. Section: Waiting (pending & partial orders with countdown)
                item {
                    SectionHeading(
                        icon = Icons.Filled.Schedule,
                        title = bi(
                            language,
                            "Waiting (${waitingOrders.size})",
                            "Intezar (${waitingOrders.size})"
                        ),
                        accent = MaterialTheme.colorScheme.primary
                    )
                }

                if (waitingOrders.isEmpty()) {
                    item {
                        Text(
                            text = bi(language, "No active unpaid orders right now.", "Is waqt koi unpaid order nahi hai."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                } else {
                    items(waitingOrders, key = { "wait_${it.id}" }) { order ->
                        WaitingOrderCard(
                            order = order,
                            expiryHours = watcherSettings.orderExpiryHours,
                            nowMs = nowMs,
                            language = language,
                            onMarkDisputed = { onMarkOrderDisputed(order) }
                        )
                    }
                }

                // 5. Section: Unmatched evidence
                item {
                    SectionHeading(
                        icon = Icons.Filled.NotificationsActive,
                        title = bi(
                            language,
                            "Unmatched evidence (${unmatchedItems.size})",
                            "Unmatched Saboot (${unmatchedItems.size})"
                        ),
                        accent = MaterialTheme.colorScheme.secondary
                    )
                }

                if (unmatchedItems.isEmpty()) {
                    item {
                        Text(
                            text = bi(
                                language,
                                "Unmatched wallet alerts you can manually link will appear here.",
                                "Unmatched wallet alerts jinhein aap khud order se jor sakte hain yahan dikhein gi."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                } else {
                    items(unmatchedItems, key = { "unm_${it.first.id}" }) { (ev, _) ->
                        UnmatchedEvidenceCard(
                            evidence = ev,
                            language = language,
                            onAttachClick = { onOpenEvidenceConfirm(ev) }
                        )
                    }
                }

                // 6. Section: History
                item {
                    SectionHeading(
                        icon = Icons.Filled.History,
                        title = bi(
                            language,
                            "History (${historyEvidence.size + historyOrders.size})",
                            "History (${historyEvidence.size + historyOrders.size})"
                        ),
                        accent = SafeEmerald
                    )
                }

                if (historyEvidence.isEmpty() && historyOrders.isEmpty()) {
                    item {
                        Text(
                            text = bi(language, "Confirmed payments will appear here.", "Confirm ki hui payments yahan aayein gi."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                    }
                } else {
                    items(historyEvidence.take(15), key = { "hist_ev_${it.first.id}" }) { (ev, _) ->
                        val linked = ordersList.firstOrNull { it.id == ev.matchedOrderId }
                        HistoryEvidenceCard(evidence = ev, order = linked, language = language)
                    }
                    items(historyOrders.take(10), key = { "hist_ord_${it.id}" }) { order ->
                        HistoryOrderCard(order = order, language = language)
                    }
                }
                } else {
                    // Moved Orders & Payments section
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = bi(language, "Orders & Payments", "Orders Aur Payments"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            FilledTonalButton(
                                onClick = { showNewOrderDialog = true },
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("new_manual_order_button")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(bi(language, "New Order / QR", "Naya Order / QR"))
                            }
                        }
                    }

                    when (ordersState) {
                        is DataUiState.Loading -> {
                            item {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        is DataUiState.Error -> {
                            item { InlineErrorBanner(message = ordersState.message) }
                        }
                        is DataUiState.Success -> {
                            if (ordersList.isEmpty()) {
                                item {
                                    SakhiEmptyStateCard(
                                        title = bi(language, "No Transactions Yet", "Abhi Koi Order Nahi"),
                                        subtitle = bi(
                                            language,
                                            "Set up your WhatsApp Bot or tap 'New Order / QR' to create your first scannable payment QR and link.",
                                            "Apna WhatsApp Bot setup karein ya 'Naya Order / QR' dabaa kar pehla payment QR aur link banayein."
                                        )
                                    )
                                }
                            } else {
                                items(ordersList, key = { "ord_${it.id}" }) { order ->
                                    val isRedFlagOrDisputed = order.parsedTrustLevel == OrderTrustLevel.RED_FLAG ||
                                        order.parsedStatus == OrderStatus.DISPUTED
                                    TransactionOrderCard(
                                        order = order,
                                        language = language,
                                        onShowQr = { qrOrderTarget = order },
                                        onVerifyClick = { onOpenVerifyPayment(order) },
                                        onRecordPaymentClick = { paymentDialogOrder = order },
                                        onDelete = { onDeleteOrder(order.id) },
                                        onUnflagOrder = if (isRedFlagOrDisputed) {
                                            { onUnflagOrder(order) }
                                        } else null
                                    )
                                }
                            }
                        }
                    }

                    if (flaggedBuyers.isNotEmpty()) {
                        item {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(top = 8.dp)
                            ) {
                                Icon(Icons.Filled.GppBad, contentDescription = null, tint = DangerCrimson)
                                Text(
                                    text = bi(
                                        language,
                                        "Flagged Scammer List (${flaggedBuyers.size})",
                                        "Flagged Scammer List (${flaggedBuyers.size})"
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        items(flaggedBuyers, key = { "pay_flag_${it.id}" }) { buyer ->
                            Card(
                                shape = MaterialTheme.shapes.large,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, DangerCrimsonBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = buyer.buyerName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (buyer.phoneNumber.isNotBlank()) {
                                            Text(
                                                text = buyer.phoneNumber,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = DangerCrimson,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        Text(
                                            text = scamReasonLabel(buyer.parsedReason, language) +
                                                if (buyer.notes.isNotBlank()) " | ${buyer.notes}" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onUnflagBuyer(buyer.id) },
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(1.dp, SafeEmeraldBorder),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SafeEmerald),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .heightIn(min = 40.dp)
                                            .testTag("payments_unflag_buyer_button_${buyer.id}")
                                    ) {
                                        Text(bi(language, "Unflag", "Unflag"), style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    qrOrderTarget?.let { order ->
        PaymentQrDialog(
            language = language,
            shopProfile = shopProfile,
            order = order,
            onDismiss = { qrOrderTarget = null },
            onVerifyOrderClick = { onOpenVerifyPayment(order) },
            onCopiedNotice = onShowMessage
        )
    }

    paymentDialogOrder?.let { order ->
        QuickAddPaymentDialog(
            language = language,
            order = order,
            onDismiss = { paymentDialogOrder = null },
            onConfirm = { amt ->
                onRecordOrderPayment(order, amt)
                paymentDialogOrder = null
            }
        )
    }

    if (showNewOrderDialog) {
        QuickNewOrderDialog(
            language = language,
            onDismiss = { showNewOrderDialog = false },
            onConfirm = { name, phone, item, total, paid ->
                onCreateManualOrder(name, phone, item, total, paid)
                showNewOrderDialog = false
            }
        )
    }
}

@Composable
private fun PaymentsSectionTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        shadowElevation = if (selected) 2.dp else 0.dp,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(50))
            .semantics { this.selected = selected }
            .clickable(role = Role.Tab, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PaymentWatcherStatusCard(
    language: AppLanguage,
    status: WatcherRuntimeStatus,
    isPaused: Boolean,
    hasSmsPermission: Boolean,
    allPermissionsGranted: Boolean,
    isScanning: Boolean,
    onTogglePause: (Boolean) -> Unit,
    onFixClick: () -> Unit,
    onScanNowClick: () -> Unit,
    onOpenKeepRunning: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val (iconBg, iconBorder, fg, labelText) = when (status) {
        WatcherRuntimeStatus.ACTIVE_ON -> Quad(
            SafeEmerald.copy(alpha = 0.14f),
            SafeEmerald.copy(alpha = 0.35f),
            SafeEmerald,
            bi(language, "Payment watcher: ON", "Payment watcher: ON")
        )
        WatcherRuntimeStatus.PAUSED -> Quad(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.outlineVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            bi(language, "Payment watcher: PAUSED", "Payment watcher: RUKA HUA")
        )
        WatcherRuntimeStatus.NEEDS_PERMISSION -> Quad(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
            MaterialTheme.colorScheme.primary,
            bi(language, "Payment watcher: needs permission", "Payment watcher: ijazat chahiye")
        )
        WatcherRuntimeStatus.DISCONNECTED_OFF -> Quad(
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
            MaterialTheme.colorScheme.error.copy(alpha = 0.4f),
            MaterialTheme.colorScheme.error,
            bi(language, "Payment watcher: OFF (rebind needed)", "Payment watcher: OFF (dobara link zaroori)")
        )
    }

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = iconBg,
                        border = BorderStroke(1.dp, iconBorder),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPaused) Icons.Filled.NotificationsPaused else Icons.Filled.NotificationsActive,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (hasSmsPermission) {
                                bi(language, "Wallet alerts + 48h SMS active", "Wallet alerts + 48h SMS active")
                            } else {
                                bi(language, "Wallet notifications only (SMS optional)", "Sirf wallet notifications (SMS optional)")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (status == WatcherRuntimeStatus.NEEDS_PERMISSION || status == WatcherRuntimeStatus.DISCONNECTED_OFF) {
                    Button(
                        onClick = onFixClick,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = fg),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("watcher_fix_button")
                    ) {
                        Text(bi(language, "Fix", "Fix Karein"))
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = bi(language, "Pause", "Rokein"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Switch(
                            checked = isPaused,
                            onCheckedChange = onTogglePause,
                            modifier = Modifier.testTag("watcher_pause_switch")
                        )
                    }
                }
            }

            // Equal-width quick tools row
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(
                    onClick = onOpenKeepRunning,
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("open_keep_running_button")
                ) {
                    Icon(Icons.Filled.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = bi(language, "Keep On", "Chalta Rakhein"),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!allPermissionsGranted) {
                    FilledTonalButton(
                        onClick = onOpenPermissions,
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_permissions_button")
                    ) {
                        Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = bi(language, "Privacy", "Privacy"),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                FilledTonalButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("open_detector_settings_button")
                ) {
                    Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = bi(language, "Samples", "Samples"),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            OutlinedButton(
                onClick = onScanNowClick,
                enabled = !isScanning && !isPaused,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("scan_48h_sms_button")
            ) {
                if (isScanning) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(bi(language, "Scanning last 48h SMS...", "48h SMS check ho rahe hain..."))
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(bi(language, "Pull down or tap to check last 48h SMS", "48 ghantay ke SMS abhi check karein"))
                }
            }
        }
    }
}

@Composable
private fun FakeAlertWarningCard(
    event: FakeAlertEvent,
    language: AppLanguage,
    onDismiss: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = DangerCrimsonContainer),
        border = BorderStroke(1.5.dp, DangerCrimsonBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Icon(Icons.Filled.GppBad, contentDescription = null, tint = DangerCrimson)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bi(language, "Fake Alert Warning (${event.maskedSender})", "Fake SMS Alert (${event.maskedSender})"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = DangerCrimson
                )
                Text(
                    text = if (language == AppLanguage.ROMAN_URDU) event.summaryUrdu else event.summaryEn,
                    style = MaterialTheme.typography.bodySmall,
                    color = DangerCrimson
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss fake alert warning", tint = DangerCrimson)
            }
        }
    }
}

@Composable
private fun EvidenceAttentionCard(
    evidence: PaymentEvidence,
    evaluation: MatchEvaluation,
    orders: List<CustomerOrder>,
    language: AppLanguage,
    onReviewClick: () -> Unit
) {
    val candidateOrder = remember(evidence.matchedOrderId, evaluation.candidates, orders) {
        val targetId = evidence.matchedOrderId.ifBlank { evaluation.candidates.firstOrNull()?.order?.id.orEmpty() }
        orders.firstOrNull { it.id == targetId }
    }
    val isRedFlag = evaluation.outcome == MatchOutcomeType.RED_FLAG

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = if (isRedFlag) DangerCrimsonContainer else MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.2.dp, if (isRedFlag) DangerCrimsonBorder else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("attention_evidence_${evidence.id}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                SourceStrengthPill(
                    source = evidence.parsedSource,
                    strength = evidence.parsedStrength,
                    language = language
                )
                Text(
                    text = formatShortDate(evidence.receivedAt ?: evidence.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${formatPkr(evidence.amountPkr)} | ${evidence.provider}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = listOf(evidence.senderName, evidence.senderPhoneMasked, evidence.transactionId)
                            .filter { it.isNotBlank() }
                            .joinToString(" | ")
                            .ifBlank { bi(language, "Review extracted fields", "Details check karein") },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            val badgeText = when (evaluation.outcome) {
                MatchOutcomeType.AMBIGUOUS -> bi(
                    language,
                    "Ambiguous: ${evaluation.candidates.size} orders have this amount",
                    "${evaluation.candidates.size} orders par same rakam hai"
                )
                MatchOutcomeType.PARTIAL -> bi(
                    language,
                    "Partial for ${candidateOrder?.orderRef ?: "order"} (${formatPkr(evaluation.shortfallAfterPkr)} left)",
                    "Adhi payment (${formatPkr(evaluation.shortfallAfterPkr)} baqi)"
                )
                MatchOutcomeType.OVERPAID -> bi(
                    language,
                    "Overpaid by ${formatPkr(evaluation.overpaidDiffPkr)}",
                    "${formatPkr(evaluation.overpaidDiffPkr)} zyada aaye"
                )
                MatchOutcomeType.RED_FLAG -> evaluation.redFlagReason
                else -> bi(
                    language,
                    "Suggested match: ${candidateOrder?.orderRef ?: "Order"} (${candidateOrder?.customerName ?: ""})",
                    "Tajweez karda match: ${candidateOrder?.orderRef ?: "Order"} (${candidateOrder?.customerName ?: ""})"
                )
            }

            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelMedium,
                color = if (isRedFlag) DangerCrimson else MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )

            Button(
                onClick = onReviewClick,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("review_evidence_button_${evidence.id}")
            ) {
                Text(
                    text = if (evaluation.outcome == MatchOutcomeType.AMBIGUOUS) {
                        bi(language, "Pick Order & Confirm", "Order Chunein Aur Confirm Karein")
                    } else {
                        bi(language, "Review & Confirm", "Check Karein Aur Confirm Karein")
                    }
                )
            }
        }
    }
}

@Composable
private fun WaitingOrderCard(
    order: CustomerOrder,
    expiryHours: Int,
    nowMs: Long,
    language: AppLanguage,
    onMarkDisputed: () -> Unit
) {
    val expiryMs = when {
        order.expiresAtMs > 0L -> order.expiresAtMs
        order.createdAtMs > 0L -> order.createdAtMs + expiryHours * 3600_000L
        else -> 0L
    }
    val remainingText = if (expiryMs > 0L) {
        val diff = expiryMs - nowMs
        if (diff <= 0L) {
            bi(language, "Expired (in grace window)", "Waqt khatam (grace window)")
        } else {
            val hrs = diff / 3600_000L
            val mins = (diff % 3600_000L) / 60_000L
            bi(language, "${hrs}h ${mins}m left", "${hrs}h ${mins}m baqi")
        }
    } else {
        bi(language, "Waiting", "Intezar")
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${order.orderRef} | ${order.customerName}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = remainingText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = formatPkr(order.remainingAmount),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                TrustChipSmall(trust = order.parsedTrustLevel, language = language)
                OutlinedButton(
                    onClick = onMarkDisputed,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(bi(language, "Dispute", "Dispute"), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun UnmatchedEvidenceCard(
    evidence: PaymentEvidence,
    language: AppLanguage,
    onAttachClick: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                SourceStrengthPill(
                    source = evidence.parsedSource,
                    strength = evidence.parsedStrength,
                    language = language
                )
                Text(
                    text = "${formatPkr(evidence.amountPkr)} | ${evidence.provider}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = listOf(evidence.senderName, evidence.transactionId)
                        .filter { it.isNotBlank() }
                        .joinToString(" | ")
                        .ifBlank { formatShortDate(evidence.receivedAt ?: evidence.createdAt) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onAttachClick,
                shape = RoundedCornerShape(50),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(bi(language, "Attach", "Jorein"))
            }
        }
    }
}

@Composable
private fun HistoryEvidenceCard(
    evidence: PaymentEvidence,
    order: CustomerOrder?,
    language: AppLanguage
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SafeEmeraldBorder.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                Text(
                    text = "${formatPkr(evidence.amountPkr)} | ${order?.orderRef ?: evidence.matchedOrderId}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                SourceStrengthPill(
                    source = evidence.parsedSource,
                    strength = evidence.parsedStrength,
                    language = language
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = SafeEmerald, modifier = Modifier.size(18.dp))
                Text(
                    text = bi(language, "Confirmed", "Confirmed"),
                    style = MaterialTheme.typography.labelMedium,
                    color = SafeEmerald,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun HistoryOrderCard(order: CustomerOrder, language: AppLanguage) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                Text(
                    text = "${order.orderRef} | ${order.customerName}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                TrustChipSmall(trust = order.parsedTrustLevel, language = language)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatPkr(order.totalAmount),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = orderStatusLabel(order.parsedStatus, language),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TrustChipSmall(trust: OrderTrustLevel, language: AppLanguage) {
    val (bg, fg, icon) = when (trust) {
        OrderTrustLevel.VERIFIED -> Triple(SafeEmeraldContainer, SafeEmerald, Icons.Filled.VerifiedUser)
        OrderTrustLevel.RED_FLAG -> Triple(DangerCrimsonContainer, DangerCrimson, Icons.Filled.GppBad)
        OrderTrustLevel.UNCONFIRMED -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Filled.Shield
        )
    }
    Surface(shape = RoundedCornerShape(50), color = bg) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
            Text(
                text = orderTrustLabel(trust, language),
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun SectionHeading(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    accent: androidx.compose.ui.graphics.Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
