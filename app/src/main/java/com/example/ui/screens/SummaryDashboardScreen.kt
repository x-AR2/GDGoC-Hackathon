package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppLanguage
import com.example.data.CustomerOrder
import com.example.data.FlaggedBuyer
import com.example.data.OrderStatus
import com.example.data.PaymentCheck
import com.example.data.PaymentVerdict
import com.example.data.ScamReason
import com.example.data.ShopProfile
import com.example.ui.components.DashboardAnalyticsSection
import com.example.ui.components.InlineErrorBanner
import com.example.ui.components.QuickFlagBuyerDialog
import com.example.ui.components.SakhiEmptyStateCard
import com.example.ui.components.VerdictBadgeChip
import com.example.ui.components.boutiqueAtmosphere
import com.example.ui.components.verdictPalette
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonBorder
import com.example.ui.theme.DangerCrimsonContainer
import com.example.ui.theme.RoseSilkEnd
import com.example.ui.theme.RoseSilkMid
import com.example.ui.theme.RoseSilkStart
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldContainer
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberContainer
import com.example.util.bi
import com.example.util.formatPkr
import com.example.util.formatShortDate
import com.example.util.pakistanScamTips
import com.example.util.scamReasonLabel
import com.example.viewmodel.DataUiState

@Composable
fun SummaryDashboardScreen(
    language: AppLanguage,
    userEmail: String?,
    shopProfileState: DataUiState<ShopProfile>,
    ordersState: DataUiState<List<CustomerOrder>>,
    checksState: DataUiState<List<PaymentCheck>>,
    flaggedState: DataUiState<List<FlaggedBuyer>>,
    onOpenVerifyPayment: (CustomerOrder?) -> Unit,
    onOpenBotSetup: () -> Unit,
    onEditShopAccount: () -> Unit = onOpenBotSetup,
    onDeleteCheck: (String) -> Unit,
    onFlagBuyer: (name: String, phone: String, reason: ScamReason, notes: String) -> Unit,
    onDeleteFlaggedBuyer: (String) -> Unit,
    onSignOutClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shopProfile = (shopProfileState as? DataUiState.Success)?.data ?: ShopProfile()
    val ordersList = (ordersState as? DataUiState.Success)?.data ?: emptyList()
    val checksList = (checksState as? DataUiState.Success)?.data ?: emptyList()
    val flaggedList = (flaggedState as? DataUiState.Success)?.data ?: emptyList()

    val verifiedEarnedPkr = remember(ordersList) { ordersList.sumOf { it.paidAmount } }
    val totalOrderValuePkr = remember(ordersList) { ordersList.sumOf { it.totalAmount } }
    val pendingBalancePkr = remember(ordersList) {
        ordersList.filter { it.parsedStatus != OrderStatus.PAID }.sumOf { it.remainingAmount }
    }
    val scamsBlockedCount = remember(checksList) {
        checksList.count {
            it.parsedVerdict == PaymentVerdict.SCAM_ALERT || it.parsedVerdict == PaymentVerdict.INCOMPLETE
        }
    }
    val pendingOrderCount = remember(ordersList) {
        ordersList.count { it.parsedStatus != OrderStatus.PAID }
    }
    val collectionRatio = if (totalOrderValuePkr > 0L) {
        (verifiedEarnedPkr.toFloat() / totalOrderValuePkr.toFloat()).coerceIn(0f, 1f)
    } else 0f

    // Sub-filter inside Summary tab: 0 = Analytics, 1 = Verification Checks, 2 = Scammer Shield
    var selectedView by rememberSaveable { mutableIntStateOf(0) }
    var showFlagDialog by remember { mutableStateOf(false) }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier
            .fillMaxSize()
            .boutiqueAtmosphere()
    ) {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .testTag("summary_dashboard_list")
        ) {
            // 1. Rose-Silk Boutique Wallet Hero Card
            item {
                SummaryHeroBanner(
                    language = language,
                    shopProfile = shopProfile,
                    verifiedEarnedPkr = verifiedEarnedPkr,
                    totalOrderValuePkr = totalOrderValuePkr,
                    collectionRatio = collectionRatio,
                    hasOrders = ordersList.isNotEmpty(),
                    onBotStatusClick = onOpenBotSetup,
                    onEditShopClick = onEditShopAccount
                )
            }

            // 2. Three High-Clarity Bento KPI Tiles
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SummaryMetricCard(
                        icon = Icons.Filled.CheckCircle,
                        title = bi(language, "Received", "Wasool"),
                        value = formatPkr(verifiedEarnedPkr),
                        accent = SafeEmerald,
                        iconBg = SafeEmeraldContainer,
                        modifier = Modifier.weight(1f)
                    )
                    SummaryMetricCard(
                        icon = Icons.Filled.Schedule,
                        title = bi(language, "Pending", "Baqi"),
                        value = formatPkr(pendingBalancePkr),
                        accent = WarningAmber,
                        iconBg = WarningAmberContainer,
                        modifier = Modifier.weight(1f)
                    )
                    SummaryMetricCard(
                        icon = Icons.Filled.GppBad,
                        title = bi(language, "Alerts", "Alerts"),
                        value = scamsBlockedCount.toString(),
                        accent = DangerCrimson,
                        iconBg = DangerCrimsonContainer,
                        modifier = Modifier.weight(0.76f)
                    )
                }
            }

            // 3. Primary Quick Action
            item {
                Button(
                    onClick = { onOpenVerifyPayment(null) },
                    shape = RoundedCornerShape(50),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("quick_verify_payment_button")
                ) {
                    Icon(Icons.Filled.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = bi(language, "Verify Receipt", "Receipt Verify Karein"),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 4. Segmented Pill Bar: Analytics | Checks | Shield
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
                        SummarySegmentTab(
                            label = bi(language, "Analytics", "Analytics"),
                            selected = selectedView == 0,
                            onClick = { selectedView = 0 },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("summary_chip_stats")
                        )
                        SummarySegmentTab(
                            label = bi(language, "Checks (${checksList.size})", "Checks (${checksList.size})"),
                            selected = selectedView == 1,
                            onClick = { selectedView = 1 },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("summary_chip_checks")
                        )
                        SummarySegmentTab(
                            label = bi(language, "Shield (${flaggedList.size})", "Shield (${flaggedList.size})"),
                            selected = selectedView == 2,
                            onClick = { selectedView = 2 },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("summary_chip_shield")
                        )
                    }
                }
            }

            // 5. Active Dashboard Content
            when (selectedView) {
                0 -> {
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
                            item {
                                DashboardAnalyticsSection(
                                    language = language,
                                    ordersList = ordersList,
                                    checksList = checksList,
                                    flaggedList = flaggedList
                                )
                            }
                        }
                    }
                }

                1 -> {
                    when (checksState) {
                        is DataUiState.Loading -> {
                            item {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        is DataUiState.Error -> {
                            item { InlineErrorBanner(message = checksState.message) }
                        }
                        is DataUiState.Success -> {
                            if (checksList.isEmpty()) {
                                item {
                                    SakhiEmptyStateCard(
                                        title = bi(language, "No Verified Checks Yet", "Abhi Koi Verified Check Nahi"),
                                        subtitle = bi(
                                            language,
                                            "Tap 'Verify Receipt' above whenever a customer sends a payment screenshot or SMS.",
                                            "Jab customer payment screenshot ya SMS bheje toh upar 'Receipt Verify Karein' tap karein."
                                        )
                                    )
                                }
                            } else {
                                items(checksList, key = { it.id }) { check ->
                                    SavedCheckSummaryCard(
                                        check = check,
                                        language = language,
                                        onDelete = { onDeleteCheck(check.id) }
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = bi(language, "Flagged Scammer List", "Flagged Scammer List"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            FilledTonalButton(
                                onClick = { showFlagDialog = true },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("add_flagged_buyer_button")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(bi(language, "Flag Number", "Number Flag Karein"))
                            }
                        }
                    }

                    when (flaggedState) {
                        is DataUiState.Loading -> {
                            item {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        is DataUiState.Error -> {
                            item { InlineErrorBanner(message = flaggedState.message) }
                        }
                        is DataUiState.Success -> {
                            if (flaggedList.isEmpty()) {
                                item {
                                    SakhiEmptyStateCard(
                                        title = bi(language, "No Flagged Scammers", "Koi Flagged Scammer Nahi"),
                                        subtitle = bi(
                                            language,
                                            "Flag fake receipt or fake SMS senders here so you get an instant warning next time.",
                                            "Fake receipt ya fake SMS bhejne walon ka number yahan flag karein taake agli dafa foran warning mile."
                                        )
                                    )
                                }
                            } else {
                                items(flaggedList, key = { it.id }) { buyer ->
                                    FlaggedScammerMiniCard(
                                        buyer = buyer,
                                        language = language,
                                        onDelete = { onDeleteFlaggedBuyer(buyer.id) }
                                    )
                                }
                            }
                        }
                    }

                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 6.dp)
                        ) {
                            Icon(Icons.Filled.Lightbulb, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                text = bi(language, "Pakistan Scam Safety Tips", "Pakistan Scam Safety Tips"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    items(pakistanScamTips, key = { it.id }) { tip ->
                        val title = if (language == AppLanguage.ROMAN_URDU) tip.titleUrdu else tip.titleEn
                        val body = if (language == AppLanguage.ROMAN_URDU) tip.bodyUrdu else tip.bodyEn
                        val badge = if (language == AppLanguage.ROMAN_URDU) tip.badgeUrdu else tip.badgeEn
                        Card(
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(16.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Text(
                                                text = badge,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                            )
                                        }
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Text(
                                    text = body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 6. Account & Sign Out Card at Bottom
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            Column {
                                Text(
                                    text = bi(language, "Cloud Backup Active", "Cloud Backup Active Hai"),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = userEmail ?: "Google Account",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onSignOutClick,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("sign_out_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(bi(language, "Logout", "Logout"))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showFlagDialog) {
        QuickFlagBuyerDialog(
            language = language,
            onDismiss = { showFlagDialog = false },
            onConfirm = { name, phone, reason, notes ->
                onFlagBuyer(name, phone, reason, notes)
                showFlagDialog = false
            }
        )
    }
}

@Composable
private fun SummaryHeroBanner(
    language: AppLanguage,
    shopProfile: ShopProfile,
    verifiedEarnedPkr: Long,
    totalOrderValuePkr: Long,
    collectionRatio: Float,
    hasOrders: Boolean,
    onBotStatusClick: () -> Unit,
    onEditShopClick: () -> Unit = onBotStatusClick
) {
    val animatedCollection by animateFloatAsState(
        targetValue = collectionRatio,
        label = "collection_ratio"
    )

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_check_banner_1795950404242),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .alpha(0.28f)
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                RoseSilkEnd.copy(alpha = 0.94f),
                                RoseSilkMid.copy(alpha = 0.88f),
                                RoseSilkStart.copy(alpha = 0.82f)
                            )
                        )
                    )
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = shopProfile.shopName.ifBlank {
                                bi(language, "My Shop Summary", "Meri Shop Ka Khulasa")
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White.copy(alpha = 0.92f),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (shopProfile.accountNumber.isNotBlank()) {
                            Text(
                                text = "${shopProfile.parsedPaymentMethod.displayName} · ${shopProfile.accountNumber}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = bi(language, "Total Verified Earnings", "Kul Verified Kamai"),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.78f)
                        )
                        Text(
                            text = formatPkr(verifiedEarnedPkr),
                            style = MaterialTheme.typography.displaySmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (hasOrders) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = bi(language, "Payment Collection", "Payment Wasooli"),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.84f)
                            )
                            Text(
                                text = "${formatPkr(verifiedEarnedPkr)} / ${formatPkr(totalOrderValuePkr)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { animatedCollection },
                            color = Color.White,
                            trackColor = Color.White.copy(alpha = 0.25f),
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (shopProfile.botActive) Color.White else Color.White.copy(alpha = 0.2f),
                        border = BorderStroke(
                            1.dp,
                            if (shopProfile.botActive) Color.White else Color.White.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(role = Role.Button, onClick = onBotStatusClick)
                            .testTag("hero_bot_status_pill")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            if (shopProfile.botActive) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(SafeEmerald)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.SmartToy,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = if (shopProfile.botActive) {
                                    bi(language, "WhatsApp Bot: LIVE", "WhatsApp Bot: LIVE")
                                } else {
                                    bi(language, "Set Up WhatsApp Bot", "WhatsApp Bot Setup Karein")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (shopProfile.botActive) SafeEmerald else Color.White
                            )
                            if (!shopProfile.botActive) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.White.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(role = Role.Button, onClick = onEditShopClick)
                            .testTag("hero_edit_shop_pill")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = bi(language, "Edit Shop", "Shop Edit"),
                                style = MaterialTheme.typography.labelSmall,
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

@Composable
private fun SummaryMetricCard(
    icon: ImageVector,
    title: String,
    value: String,
    accent: Color,
    iconBg: Color,
    modifier: Modifier = Modifier
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = iconBg,
                    modifier = Modifier.size(26.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SummarySegmentTab(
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
private fun SavedCheckSummaryCard(
    check: PaymentCheck,
    language: AppLanguage,
    onDelete: () -> Unit
) {
    val palette = verdictPalette(check.parsedVerdict)
    val summary = if (language == AppLanguage.ROMAN_URDU) check.summaryUrdu else check.summaryEn
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, palette.border),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                VerdictBadgeChip(verdict = check.parsedVerdict, language = language)
                Text(
                    text = formatShortDate(check.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "${check.provider.ifBlank { "Payment" }} | ${check.senderName.ifBlank { check.senderPhone.ifBlank { "Buyer" } }}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${formatPkr(check.detectedAmount)} / ${formatPkr(check.expectedAmount)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(text = summary, style = MaterialTheme.typography.bodyMedium)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete check", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun FlaggedScammerMiniCard(
    buyer: FlaggedBuyer,
    language: AppLanguage,
    onDelete: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, DangerCrimsonBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Surface(shape = CircleShape, color = DangerCrimsonContainer, modifier = Modifier.size(42.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.GppBad, contentDescription = null, tint = DangerCrimson)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(text = buyer.buyerName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (buyer.phoneNumber.isNotBlank()) {
                    Text(text = buyer.phoneNumber, style = MaterialTheme.typography.bodyMedium, color = DangerCrimson, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = scamReasonLabel(buyer.parsedReason, language) + if (buyer.notes.isNotBlank()) " | ${buyer.notes}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = onDelete,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, SafeEmerald.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = SafeEmerald),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .testTag("unflag_buyer_button_${buyer.id}")
            ) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(bi(language, "Unflag", "Unflag"), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
