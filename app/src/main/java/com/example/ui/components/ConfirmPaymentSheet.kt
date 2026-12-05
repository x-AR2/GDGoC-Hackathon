package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AppLanguage
import com.example.data.CustomerOrder
import com.example.data.EvidenceSource
import com.example.data.EvidenceStrength
import com.example.data.OrderStatus
import com.example.data.ParserConfidence
import com.example.data.PaymentEvidence
import com.example.payment.matcher.CandidateMatch
import com.example.payment.matcher.MatchEvaluation
import com.example.payment.matcher.MatchOutcomeType
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonBorder
import com.example.ui.theme.DangerCrimsonContainer
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldBorder
import com.example.ui.theme.SafeEmeraldContainer
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberBorder
import com.example.ui.theme.WarningAmberContainer
import com.example.util.bi
import com.example.util.evidenceStrengthLabel
import com.example.util.formatPkr
import com.example.util.formatShortDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmPaymentSheet(
    language: AppLanguage,
    evidence: PaymentEvidence,
    evaluation: MatchEvaluation,
    allOrders: List<CustomerOrder>,
    onConfirmMatch: (CustomerOrder) -> Unit,
    onRejectMatch: () -> Unit,
    onOpenWalletApp: (provider: String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val openOrders = remember(allOrders) {
        allOrders.filter { it.parsedStatus != OrderStatus.PAID && it.remainingAmount > 0L }
    }
    val initialSelectedOrderId = remember(evidence.id, evaluation.candidates) {
        when (evaluation.outcome) {
            MatchOutcomeType.AMBIGUOUS -> ""
            else -> evidence.matchedOrderId.takeIf { id -> openOrders.any { it.id == id } }
                ?: evaluation.candidates.firstOrNull()?.order?.id.orEmpty()
        }
    }
    var selectedOrderId by remember(evidence.id) { mutableStateOf(initialSelectedOrderId) }
    val selectedOrder = remember(selectedOrderId, openOrders) {
        openOrders.firstOrNull { it.id == selectedOrderId }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp)
                .testTag("confirm_payment_sheet")
        ) {
            // 1. Header & Source Strength Badge
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = bi(language, "Review Payment Evidence", "Payment Saboot Check Karein"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = formatShortDate(evidence.receivedAt ?: evidence.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SourceStrengthPill(
                    source = evidence.parsedSource,
                    strength = evidence.parsedStrength,
                    language = language
                )
            }

            // 2. Extracted Evidence Summary Card (never stores raw message text)
            val isStrongHigh = evidence.parsedStrength == EvidenceStrength.STRONG &&
                evidence.parsedConfidence == ParserConfidence.HIGH
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = if (isStrongHigh) SafeEmeraldContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                ),
                border = BorderStroke(
                    1.dp,
                    if (isStrongHigh) SafeEmeraldBorder else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = formatPkr(evidence.amountPkr),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isStrongHigh) SafeEmerald else MaterialTheme.colorScheme.primary
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Text(
                                text = evidence.provider.ifBlank { "Wallet / Bank" },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (isStrongHigh) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = SafeEmerald, modifier = Modifier.size(16.dp))
                            Text(
                                text = bi(
                                    language,
                                    "Verified from your wallet notification",
                                    "Aap ki wallet notification se tasdeeq shuda"
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = SafeEmerald,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    DetailKeyValueRow(
                        label = bi(language, "Sender", "Bhejne Wala"),
                        value = listOf(evidence.senderName, evidence.senderPhoneMasked)
                            .filter { it.isNotBlank() }
                            .joinToString(" | ")
                            .ifBlank { bi(language, "Not shown in alert", "Alert mein mojood nahi") }
                    )
                    DetailKeyValueRow(
                        label = bi(language, "Transaction ID (TID)", "TID Number"),
                        value = evidence.transactionId.ifBlank { bi(language, "Not present", "Mojood nahi") }
                    )
                    DetailKeyValueRow(
                        label = bi(language, "Parser", "Parser"),
                        value = "${evidence.parserId.ifBlank { "generic" }} (${evidence.parserConfidence})"
                    )
                }
            }

            // 3. Warnings: SMS spoofing, LOW parser confidence, RED FLAG
            if (evidence.parsedSource == EvidenceSource.SMS) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = WarningAmberContainer,
                    border = BorderStroke(1.dp, WarningAmberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = WarningAmber, modifier = Modifier.size(18.dp))
                        Text(
                            text = bi(
                                language,
                                "SMS sender names can be spoofed. Confirm this money arrived in your wallet app before dispatching.",
                                "SMS bhejne wale ka naam badla ja sakta hai. Parcel bhejne se pehle wallet app mein check karein."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = WarningAmber
                        )
                    }
                }
            }

            if (evidence.parsedConfidence == ParserConfidence.LOW) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text(
                            text = bi(
                                language,
                                "Generic reader used: verify the amount, sender, and TID above before confirming.",
                                "Generic parser istemal hua hai: confirm karne se pehle upar di gayi rakam aur TID check karein."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (evaluation.outcome == MatchOutcomeType.RED_FLAG) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = DangerCrimsonContainer,
                    border = BorderStroke(1.5.dp, DangerCrimsonBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(Icons.Filled.GppBad, contentDescription = null, tint = DangerCrimson, modifier = Modifier.size(20.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = bi(language, "RED FLAG DETECTED", "KHATRA ALERT"),
                                style = MaterialTheme.typography.labelMedium,
                                color = DangerCrimson,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = evaluation.redFlagReason,
                                style = MaterialTheme.typography.bodySmall,
                                color = DangerCrimson
                            )
                        }
                    }
                }
            }

            // 4. Candidate Picker: Ambiguous side-by-side, Matched detail, or Manual list
            when {
                evaluation.outcome == MatchOutcomeType.AMBIGUOUS && evaluation.candidates.size >= 2 -> {
                    Text(
                        text = bi(
                            language,
                            "Multiple orders match ${formatPkr(evidence.amountPkr)}. Pick the right customer:",
                            "Kai orders par ${formatPkr(evidence.amountPkr)} baqi hain. Sahi customer chunein:"
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    SideBySideCandidatePicker(
                        candidates = evaluation.candidates,
                        selectedOrderId = selectedOrderId,
                        language = language,
                        onSelect = { selectedOrderId = it }
                    )
                }

                evaluation.candidates.isNotEmpty() -> {
                    val primary = evaluation.candidates.first()
                    val matchedOrder = openOrders.firstOrNull { it.id == primary.order.id }
                    if (matchedOrder != null) {
                        selectedOrderId = matchedOrder.id
                        CandidateMatchDetailCard(
                            candidate = primary,
                            order = matchedOrder,
                            evaluation = evaluation,
                            language = language
                        )
                    }
                }

                else -> {
                    Text(
                        text = bi(
                            language,
                            "No automatic match found. Select a pending order to attach:",
                            "Khudkar match nahi mila. Niche se pending order chunein:"
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (openOrders.isEmpty()) {
                        Text(
                            text = bi(
                                language,
                                "No unpaid or partial orders are open right now.",
                                "Is waqt koi unpaid ya partial order khula nahi hai."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            openOrders.take(6).forEach { order ->
                                val isSelected = order.id == selectedOrderId
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    border = BorderStroke(
                                        if (isSelected) 2.dp else 1.dp,
                                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable(role = Role.RadioButton) { selectedOrderId = order.id }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.padding(12.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${order.orderRef} | ${order.customerName}",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (order.itemNote.isNotBlank()) {
                                                Text(
                                                    text = order.itemNote,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Text(
                                            text = bi(
                                                language,
                                                "Left ${formatPkr(order.remainingAmount)}",
                                                "Baqi ${formatPkr(order.remainingAmount)}"
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5. Mandatory Large Order Safety Reminder
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(10.dp)
                ) {
                    Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
                    Text(
                        text = bi(
                            language,
                            "For large orders, check your wallet balance before shipping.",
                            "Baray orders ke liye parcel bhejne se pehle apna wallet balance zaroor check karein."
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 6. Action Buttons (equal width for siblings, 48dp+ height)
            val willFullyPay = selectedOrder != null && evidence.amountPkr >= selectedOrder.remainingAmount
            Button(
                onClick = { selectedOrder?.let(onConfirmMatch) },
                enabled = selectedOrder != null,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = SafeEmerald),
                contentPadding = PaddingValues(vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("confirm_mark_paid_button")
            ) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (selectedOrder == null) {
                        bi(language, "Select an Order to Confirm", "Confirm Karne Ke Liye Order Chunein")
                    } else if (willFullyPay) {
                        bi(language, "Confirm and mark PAID", "Tasdeeq Karein aur PAID Mark Karein")
                    } else {
                        bi(language, "Confirm Partial Payment", "Partial Payment Save Karein")
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onRejectMatch,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("not_this_order_button")
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = bi(language, "Not this order", "Yeh order nahi"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = { onOpenWalletApp(evidence.provider) },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("open_wallet_app_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = bi(language, "Open wallet app", "Wallet app kholein"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SideBySideCandidatePicker(
    candidates: List<CandidateMatch>,
    selectedOrderId: String,
    language: AppLanguage,
    onSelect: (String) -> Unit
) {
    val rows = remember(candidates) { candidates.chunked(2) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        rows.forEach { pair ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                pair.forEach { candidate ->
                    val isSelected = candidate.order.id == selectedOrderId
                    Card(
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                        ),
                        border = BorderStroke(
                            if (isSelected) 2.dp else 1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 104.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(role = Role.RadioButton) { onSelect(candidate.order.id) }
                            .testTag("ambiguous_candidate_${candidate.order.id}")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Text(
                                text = candidate.order.orderRef,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = candidate.order.customerName,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = bi(
                                    language,
                                    "Due: ${formatPkr(candidate.order.remainingBalance)}",
                                    "Baqi: ${formatPkr(candidate.order.remainingBalance)}"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                            if (candidate.reasons.isNotEmpty()) {
                                Text(
                                    text = candidate.reasons.first(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CandidateMatchDetailCard(
    candidate: CandidateMatch,
    order: CustomerOrder,
    evaluation: MatchEvaluation,
    language: AppLanguage
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "${order.orderRef} | ${order.customerName}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${formatPkr(order.paidAmount)} / ${formatPkr(order.totalAmount)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (order.itemNote.isNotBlank()) {
                Text(
                    text = order.itemNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (evaluation.outcome == MatchOutcomeType.PARTIAL) {
                Text(
                    text = bi(
                        language,
                        "Partial payment: ${formatPkr(evaluation.shortfallAfterPkr)} will remain due after confirming.",
                        "Adhi rakam: confirm karne ke baad ${formatPkr(evaluation.shortfallAfterPkr)} baqi rahega."
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = WarningAmber,
                    fontWeight = FontWeight.SemiBold
                )
            } else if (evaluation.outcome == MatchOutcomeType.OVERPAID) {
                Text(
                    text = bi(
                        language,
                        "Overpaid by ${formatPkr(evaluation.overpaidDiffPkr)} above order balance.",
                        "Order se ${formatPkr(evaluation.overpaidDiffPkr)} zyada aaye hain."
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = WarningAmber,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (candidate.reasons.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = bi(language, "Why it matched:", "Match ki waja:"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
                candidate.reasons.forEach { reason ->
                    Text(
                        text = "* $reason",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun SourceStrengthPill(
    source: EvidenceSource,
    strength: EvidenceStrength,
    language: AppLanguage
) {
    val (bg, fg, icon) = when {
        source == EvidenceSource.NOTIFICATION && strength == EvidenceStrength.STRONG ->
            Triple(SafeEmeraldContainer, SafeEmerald, Icons.Filled.NotificationsActive)
        source == EvidenceSource.SMS || strength == EvidenceStrength.MEDIUM ->
            Triple(WarningAmberContainer, WarningAmber, Icons.Filled.Sms)
        else ->
            Triple(DangerCrimsonContainer, DangerCrimson, Icons.Filled.Warning)
    }
    Surface(shape = RoundedCornerShape(50), color = bg) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
            Text(
                text = evidenceStrengthLabel(strength, source, language),
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun DetailKeyValueRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
