package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AppLanguage
import com.example.data.CustomerOrder
import com.example.data.OrderSource
import com.example.data.OrderStatus
import com.example.data.OrderTrustLevel
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonContainer
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldContainer
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberContainer
import com.example.util.bi
import com.example.util.formatPkr
import com.example.util.formatShortDate
import com.example.util.orderStatusLabel
import com.example.util.orderTrustLabel

@Composable
fun TransactionOrderCard(
    order: CustomerOrder,
    language: AppLanguage,
    onShowQr: () -> Unit,
    onVerifyClick: () -> Unit,
    onRecordPaymentClick: () -> Unit,
    onDelete: () -> Unit,
    onUnflagOrder: (() -> Unit)? = null
) {
    val isPaid = order.parsedStatus == OrderStatus.PAID
    val rawProgress = if (order.totalAmount > 0L) {
        (order.paidAmount.toFloat() / order.totalAmount.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "order_progress")

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (isPaid) SafeEmerald.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("transaction_order_card_${order.id}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (order.parsedSource == OrderSource.WHATSAPP_BOT) {
                        SafeEmeraldContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (order.parsedSource == OrderSource.WHATSAPP_BOT) {
                            Icon(
                                imageVector = Icons.Filled.SmartToy,
                                contentDescription = "WhatsApp Bot Order",
                                tint = SafeEmerald,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Text(
                                text = order.customerName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "C",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = order.customerName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (order.parsedSource == OrderSource.WHATSAPP_BOT) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = SafeEmeraldContainer
                            ) {
                                Text(
                                    text = "Bot",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SafeEmerald,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    val meta = listOf(order.orderRef, order.itemNote, order.customerPhone)
                        .filter { it.isNotBlank() }
                        .joinToString(" | ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val statusBg = when (order.parsedStatus) {
                        OrderStatus.PAID -> SafeEmeraldContainer
                        OrderStatus.DISPUTED -> DangerCrimsonContainer
                        OrderStatus.EXPIRED -> MaterialTheme.colorScheme.surfaceVariant
                        else -> WarningAmberContainer
                    }
                    val statusFg = when (order.parsedStatus) {
                        OrderStatus.PAID -> SafeEmerald
                        OrderStatus.DISPUTED -> DangerCrimson
                        OrderStatus.EXPIRED -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> WarningAmber
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = statusBg
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = when (order.parsedStatus) {
                                    OrderStatus.PAID -> Icons.Filled.CheckCircle
                                    OrderStatus.DISPUTED -> Icons.Filled.GppBad
                                    else -> Icons.Filled.Schedule
                                },
                                contentDescription = null,
                                tint = statusFg,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = orderStatusLabel(order.parsedStatus, language),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusFg
                            )
                        }
                    }

                    val trustLevel = order.parsedTrustLevel
                    val (trustBg, trustFg, trustIcon) = when (trustLevel) {
                        OrderTrustLevel.VERIFIED -> Triple(SafeEmeraldContainer, SafeEmerald, Icons.Filled.VerifiedUser)
                        OrderTrustLevel.RED_FLAG -> Triple(DangerCrimsonContainer, DangerCrimson, Icons.Filled.GppBad)
                        OrderTrustLevel.UNCONFIRMED -> Triple(
                            MaterialTheme.colorScheme.surfaceVariant,
                            MaterialTheme.colorScheme.onSurfaceVariant,
                            Icons.Filled.Shield
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = trustBg
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Icon(
                                imageVector = trustIcon,
                                contentDescription = null,
                                tint = trustFg,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = orderTrustLabel(trustLevel, language),
                                style = MaterialTheme.typography.labelSmall,
                                color = trustFg,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    color = if (isPaid) SafeEmerald else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                )

                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "${formatPkr(order.paidAmount)} / ${formatPkr(order.totalAmount)}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    if (!isPaid) {
                        Text(
                            text = bi(
                                language,
                                "Left: ${formatPkr(order.remainingAmount)}",
                                "Baqi: ${formatPkr(order.remainingAmount)}"
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = DangerCrimson,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Text(
                            text = formatShortDate(order.updatedAt ?: order.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            val isRedFlagOrDisputed = order.parsedTrustLevel == OrderTrustLevel.RED_FLAG ||
                order.parsedStatus == OrderStatus.DISPUTED
            if (isRedFlagOrDisputed && onUnflagOrder != null) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = DangerCrimsonContainer,
                    border = BorderStroke(1.dp, DangerCrimson.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GppBad,
                            contentDescription = null,
                            tint = DangerCrimson,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = bi(
                                language,
                                "Marked Red Flag / Disputed.",
                                "Red Flag / Disputed mark hai."
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = DangerCrimson,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onUnflagOrder,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, SafeEmerald),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = SafeEmerald),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .testTag("order_unflag_button_${order.id}")
                        ) {
                            Text(bi(language, "Unflag", "Unflag"), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (!isPaid) {
                    FilledTonalButton(
                        onClick = onShowQr,
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("order_qr_button_${order.id}")
                    ) {
                        Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(bi(language, "QR / Link", "QR / Link"), style = MaterialTheme.typography.labelMedium)
                    }

                    Button(
                        onClick = onVerifyClick,
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("order_verify_button_${order.id}")
                    ) {
                        Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(bi(language, "Verify", "Verify Karein"), style = MaterialTheme.typography.labelMedium)
                    }

                    TextButton(
                        onClick = onRecordPaymentClick,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(bi(language, "+Cash", "+Cash"), style = MaterialTheme.typography.labelMedium)
                    }
                } else {
                    FilledTonalButton(
                        onClick = onShowQr,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(bi(language, "View Receipt QR", "Receipt QR Dekhein"), style = MaterialTheme.typography.labelMedium)
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_order_button_${order.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Delete order",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
