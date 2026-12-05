package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.DonutLarge
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AppLanguage
import com.example.data.CustomerOrder
import com.example.data.FlaggedBuyer
import com.example.data.OrderSource
import com.example.data.OrderStatus
import com.example.data.PaymentCheck
import com.example.data.PaymentVerdict
import com.example.ui.theme.BerryRose
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonContainer
import com.example.ui.theme.MarigoldAccent
import com.example.ui.theme.RoseGold
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldContainer
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberContainer
import com.example.util.bi
import com.example.util.formatPkr
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class DailyRevenuePoint(
    val dayLabel: String,
    val totalValuePkr: Long,
    val collectedPkr: Long,
    val orderCount: Int
)

private data class TopItemStat(
    val name: String,
    val count: Int,
    val revenuePkr: Long
)

@Composable
fun DashboardAnalyticsSection(
    language: AppLanguage,
    ordersList: List<CustomerOrder>,
    checksList: List<PaymentCheck>,
    flaggedList: List<FlaggedBuyer>,
    modifier: Modifier = Modifier
) {
    val dailyPoints = remember(ordersList) { computeLast7DaysStats(ordersList) }
    val paidOrders = remember(ordersList) { ordersList.filter { it.parsedStatus == OrderStatus.PAID } }
    val pendingOrders = remember(ordersList) {
        ordersList.filter { it.parsedStatus == OrderStatus.PENDING || it.parsedStatus == OrderStatus.PARTIAL }
    }
    val issueOrders = remember(ordersList) {
        ordersList.filter { it.parsedStatus == OrderStatus.DISPUTED || it.parsedStatus == OrderStatus.EXPIRED }
    }
    val botOrderCount = remember(ordersList) { ordersList.count { it.parsedSource == OrderSource.WHATSAPP_BOT } }
    val manualOrderCount = remember(ordersList) { ordersList.count { it.parsedSource == OrderSource.MANUAL } }
    val avgOrderValuePkr = remember(ordersList) {
        if (ordersList.isEmpty()) 0L else ordersList.sumOf { it.totalAmount } / ordersList.size
    }

    val safeChecks = remember(checksList) { checksList.count { it.parsedVerdict == PaymentVerdict.SAFE } }
    val incompleteChecks = remember(checksList) { checksList.count { it.parsedVerdict == PaymentVerdict.INCOMPLETE } }
    val scamChecks = remember(checksList) { checksList.count { it.parsedVerdict == PaymentVerdict.SCAM_ALERT } }

    val topItems = remember(ordersList) {
        ordersList
            .mapNotNull { order ->
                val note = order.itemNote.trim()
                if (note.isBlank()) null else note to order.totalAmount
            }
            .groupBy({ it.first.lowercase(Locale.getDefault()) }, { it })
            .values
            .map { group ->
                TopItemStat(
                    name = group.first().first,
                    count = group.size,
                    revenuePkr = group.sumOf { it.second }
                )
            }
            .sortedByDescending { it.revenuePkr }
            .take(4)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("dashboard_analytics_section")
    ) {
        // Card 1: 7-Day Revenue & Collections Bar Chart
        SevenDayRevenueChartCard(
            language = language,
            points = dailyPoints
        )

        // Card 2: Order Status Breakdown Donut Chart
        OrderStatusDonutCard(
            language = language,
            totalOrders = ordersList.size,
            paidCount = paidOrders.size,
            paidPkr = paidOrders.sumOf { it.paidAmount },
            pendingCount = pendingOrders.size,
            pendingPkr = pendingOrders.sumOf { it.remainingAmount },
            issueCount = issueOrders.size,
            issuePkr = issueOrders.sumOf { it.totalAmount }
        )

        // Card 3: Order Sources, Average Value & Payment Security Stats
        BusinessInsightsCard(
            language = language,
            totalOrders = ordersList.size,
            botOrderCount = botOrderCount,
            manualOrderCount = manualOrderCount,
            avgOrderValuePkr = avgOrderValuePkr,
            safeChecks = safeChecks,
            incompleteChecks = incompleteChecks,
            scamChecks = scamChecks,
            watchlistCount = flaggedList.size
        )

        // Card 4: Top Items Sold (only when items exist)
        if (topItems.isNotEmpty()) {
            TopItemsStatsCard(
                language = language,
                items = topItems
            )
        }
    }
}

@Composable
private fun SevenDayRevenueChartCard(
    language: AppLanguage,
    points: List<DailyRevenuePoint>
) {
    val maxDayValue = remember(points) {
        points.maxOfOrNull { maxOf(it.totalValuePkr, it.collectedPkr) } ?: 0L
    }
    val total7DayCollected = remember(points) { points.sumOf { it.collectedPkr } }
    val total7DayOrders = remember(points) { points.sumOf { it.orderCount } }
    val primaryColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analytics_7day_chart_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = primaryContainer,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.BarChart,
                                contentDescription = null,
                                tint = primaryColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = bi(language, "7-Day Sales & Collections", "7 Din Ki Sales Aur Wasooli"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = bi(
                                language,
                                "$total7DayOrders orders | ${formatPkr(total7DayCollected)} collected",
                                "$total7DayOrders orders | ${formatPkr(total7DayCollected)} wasool"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (maxDayValue <= 0L) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = bi(
                            language,
                            "No order activity in the last 7 days yet. New orders from Payments or WhatsApp Bot will chart here.",
                            "Pichle 7 din mein abhi koi order nahi. Naye orders ki graphs yahan dikhen gi."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            } else {
                // Legend
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChartLegendItem(
                        color = BerryRose.copy(alpha = 0.28f),
                        label = bi(language, "Order Total", "Order Rakam")
                    )
                    ChartLegendItem(
                        color = SafeEmerald,
                        label = bi(language, "Collected", "Mili Rakam")
                    )
                }

                // Bar Chart Canvas
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(144.dp)
                ) {
                    val chartHeight = size.height
                    val groupCount = points.size.coerceAtLeast(1)
                    val groupWidth = size.width / groupCount
                    val barWidth = (groupWidth * 0.48f).coerceIn(14f, 44f)
                    val radius = CornerRadius(10f, 10f)

                    // Subtle baseline & mid-grid line
                    drawLine(
                        color = trackColor,
                        start = Offset(0f, chartHeight * 0.5f),
                        end = Offset(size.width, chartHeight * 0.5f),
                        strokeWidth = 1.5f
                    )
                    drawLine(
                        color = trackColor,
                        start = Offset(0f, chartHeight - 2f),
                        end = Offset(size.width, chartHeight - 2f),
                        strokeWidth = 2f
                    )

                    points.forEachIndexed { index, point ->
                        val centerX = groupWidth * index + groupWidth / 2f
                        val left = centerX - barWidth / 2f

                        // Background track pill
                        drawRoundRect(
                            color = trackColor.copy(alpha = 0.45f),
                            topLeft = Offset(left, 4f),
                            size = Size(barWidth, chartHeight - 6f),
                            cornerRadius = radius
                        )

                        // Total order value bar
                        val totalRatio = (point.totalValuePkr.toFloat() / maxDayValue.toFloat()).coerceIn(0f, 1f)
                        val totalH = ((chartHeight - 8f) * totalRatio).coerceAtLeast(if (point.totalValuePkr > 0L) 8f else 0f)
                        if (totalH > 0f) {
                            drawRoundRect(
                                color = BerryRose.copy(alpha = 0.30f),
                                topLeft = Offset(left, chartHeight - 2f - totalH),
                                size = Size(barWidth, totalH),
                                cornerRadius = radius
                            )
                        }

                        // Collected bar overlaid from bottom
                        val collectedRatio = (point.collectedPkr.toFloat() / maxDayValue.toFloat()).coerceIn(0f, 1f)
                        val collectedH = ((chartHeight - 8f) * collectedRatio).coerceAtLeast(if (point.collectedPkr > 0L) 8f else 0f)
                        if (collectedH > 0f) {
                            drawRoundRect(
                                color = SafeEmerald,
                                topLeft = Offset(left, chartHeight - 2f - collectedH),
                                size = Size(barWidth, collectedH),
                                cornerRadius = radius
                            )
                        }
                    }
                }

                // Day labels row
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    points.forEach { pt ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = pt.dayLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (pt.orderCount > 0) FontWeight.Bold else FontWeight.Normal,
                                color = if (pt.orderCount > 0) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                textAlign = TextAlign.Center
                            )
                            if (pt.orderCount > 0) {
                                Text(
                                    text = "${pt.orderCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SafeEmerald,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderStatusDonutCard(
    language: AppLanguage,
    totalOrders: Int,
    paidCount: Int,
    paidPkr: Long,
    pendingCount: Int,
    pendingPkr: Long,
    issueCount: Int,
    issuePkr: Long
) {
    val emptyTrack = MaterialTheme.colorScheme.surfaceVariant
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analytics_order_donut_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = SafeEmeraldContainer,
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.DonutLarge,
                            contentDescription = null,
                            tint = SafeEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Column {
                    Text(
                        text = bi(language, "Order Status Breakdown", "Order Status Ki Tafseel"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = bi(language, "$totalOrders total orders tracked", "Kul $totalOrders orders record mein"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Donut Ring
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(116.dp)
                ) {
                    Canvas(modifier = Modifier.size(112.dp)) {
                        val strokeWidth = 22f
                        val inset = strokeWidth / 2f
                        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                        val topLeft = Offset(inset, inset)

                        if (totalOrders <= 0) {
                            drawArc(
                                color = emptyTrack,
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                            )
                        } else {
                            val slices = listOf(
                                paidCount to SafeEmerald,
                                pendingCount to WarningAmber,
                                issueCount to DangerCrimson
                            ).filter { it.first > 0 }

                            var startAngle = -90f
                            val gap = if (slices.size > 1) 4f else 0f
                            slices.forEach { (count, color) ->
                                val sweep = (count.toFloat() / totalOrders.toFloat()) * 360f
                                drawArc(
                                    color = color,
                                    startAngle = startAngle + gap / 2f,
                                    sweepAngle = (sweep - gap).coerceAtLeast(4f),
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
                                )
                                startAngle += sweep
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = totalOrders.toString(),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = bi(language, "Orders", "Orders"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Breakdown rows
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    StatusBreakdownRow(
                        color = SafeEmerald,
                        label = bi(language, "Paid", "Ada Shuda"),
                        count = paidCount,
                        amountText = formatPkr(paidPkr)
                    )
                    StatusBreakdownRow(
                        color = WarningAmber,
                        label = bi(language, "Pending / Partial", "Baqi / Adha"),
                        count = pendingCount,
                        amountText = formatPkr(pendingPkr)
                    )
                    StatusBreakdownRow(
                        color = DangerCrimson,
                        label = bi(language, "Disputed / Expired", "Tanaza / Khatam"),
                        count = issueCount,
                        amountText = formatPkr(issuePkr)
                    )
                }
            }
        }
    }
}

@Composable
private fun BusinessInsightsCard(
    language: AppLanguage,
    totalOrders: Int,
    botOrderCount: Int,
    manualOrderCount: Int,
    avgOrderValuePkr: Long,
    safeChecks: Int,
    incompleteChecks: Int,
    scamChecks: Int,
    watchlistCount: Int
) {
    val totalChecks = safeChecks + incompleteChecks + scamChecks
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analytics_insights_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = WarningAmberContainer,
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Insights,
                            contentDescription = null,
                            tint = MarigoldAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    text = bi(language, "Channels & Security Insights", "Channels Aur Security Maloomat"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            // Two compact stat boxes: Average Order Value + Watchlist
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = bi(language, "Avg. Order Value", "Ausat Order Rakam"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatPkr(avgOrderValuePkr),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = if (watchlistCount > 0) DangerCrimsonContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Shield,
                                contentDescription = null,
                                tint = if (watchlistCount > 0) DangerCrimson else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = bi(language, "Scam Watchlist", "Scam Watchlist"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = bi(language, "$watchlistCount flagged", "$watchlistCount flagged"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (watchlistCount > 0) DangerCrimson else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            // Order Source Split Bar (WhatsApp Bot vs Manual)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Filled.SmartToy, contentDescription = null, tint = SafeEmerald, modifier = Modifier.size(15.dp))
                        Text(
                            text = bi(language, "WhatsApp Bot: $botOrderCount", "WhatsApp Bot: $botOrderCount"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = SafeEmerald
                        )
                    }
                    Text(
                        text = bi(language, "Manual: $manualOrderCount", "Manual: $manualOrderCount"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = RoseGold
                    )
                }

                val botRatio = if (totalOrders > 0) {
                    botOrderCount.toFloat() / totalOrders.toFloat()
                } else 0f
                val trackColor = MaterialTheme.colorScheme.surfaceVariant
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(50))
                ) {
                    drawRect(color = trackColor)
                    if (totalOrders > 0) {
                        val botWidth = size.width * botRatio
                        if (botWidth > 0f) {
                            drawRect(
                                color = SafeEmerald,
                                topLeft = Offset.Zero,
                                size = Size(botWidth, size.height)
                            )
                        }
                        val manualWidth = size.width - botWidth
                        if (manualWidth > 0f) {
                            drawRect(
                                color = RoseGold,
                                topLeft = Offset(botWidth, 0f),
                                size = Size(manualWidth, size.height)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            // Receipt Verification Stacked Bar
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = bi(
                        language,
                        "Receipt Verification Results ($totalChecks checks)",
                        "Receipt Tasdeeq Ke Nataij ($totalChecks checks)"
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                val trackColor = MaterialTheme.colorScheme.surfaceVariant
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(50))
                ) {
                    drawRect(color = trackColor)
                    if (totalChecks > 0) {
                        val safeW = size.width * (safeChecks.toFloat() / totalChecks.toFloat())
                        val incW = size.width * (incompleteChecks.toFloat() / totalChecks.toFloat())
                        val scamW = size.width - safeW - incW
                        var x = 0f
                        if (safeW > 0f) {
                            drawRect(color = SafeEmerald, topLeft = Offset(x, 0f), size = Size(safeW, size.height))
                            x += safeW
                        }
                        if (incW > 0f) {
                            drawRect(color = WarningAmber, topLeft = Offset(x, 0f), size = Size(incW, size.height))
                            x += incW
                        }
                        if (scamW > 0f) {
                            drawRect(color = DangerCrimson, topLeft = Offset(x, 0f), size = Size(scamW, size.height))
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ChartLegendItem(color = SafeEmerald, label = bi(language, "Safe ($safeChecks)", "Safe ($safeChecks)"))
                    ChartLegendItem(color = WarningAmber, label = bi(language, "Partial ($incompleteChecks)", "Adha ($incompleteChecks)"))
                    ChartLegendItem(color = DangerCrimson, label = bi(language, "Scam ($scamChecks)", "Scam ($scamChecks)"))
                }
            }
        }
    }
}

@Composable
private fun TopItemsStatsCard(
    language: AppLanguage,
    items: List<TopItemStat>
) {
    val maxRevenue = remember(items) { items.maxOfOrNull { it.revenuePkr }?.coerceAtLeast(1L) ?: 1L }
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analytics_top_items_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.ShoppingBag,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    text = bi(language, "Top Ordered Items", "Zyada Bikne Wali Cheezein"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            items.forEach { stat ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "${stat.name} (${stat.count}x)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = formatPkr(stat.revenuePkr),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (stat.revenuePkr.toFloat() / maxRevenue.toFloat()).coerceIn(0f, 1f) },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusBreakdownRow(
    color: Color,
    label: String,
    count: Int,
    amountText: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(
                text = "$label ($count)",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = amountText,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

@Composable
private fun ChartLegendItem(
    color: Color,
    label: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun computeLast7DaysStats(orders: List<CustomerOrder>): List<DailyRevenuePoint> {
    val dayFmt = SimpleDateFormat("EEE", Locale.getDefault())
    val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    val cal = Calendar.getInstance()
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)

    // Ordered oldest -> today (7 slots)
    val dayBuckets = LinkedHashMap<String, DailyRevenuePoint>(7)
    val dayCal = cal.clone() as Calendar
    dayCal.add(Calendar.DAY_OF_YEAR, -6)
    repeat(7) {
        val date = dayCal.time
        val key = keyFmt.format(date)
        dayBuckets[key] = DailyRevenuePoint(
            dayLabel = dayFmt.format(date),
            totalValuePkr = 0L,
            collectedPkr = 0L,
            orderCount = 0
        )
        dayCal.add(Calendar.DAY_OF_YEAR, 1)
    }

    orders.forEach { order ->
        val tsMs = when {
            order.createdAtMs > 0L -> order.createdAtMs
            order.createdAt != null -> order.createdAt.toDate().time
            order.updatedAt != null -> order.updatedAt.toDate().time
            else -> 0L
        }
        if (tsMs <= 0L) return@forEach
        val key = keyFmt.format(Date(tsMs))
        val existing = dayBuckets[key] ?: return@forEach
        dayBuckets[key] = existing.copy(
            totalValuePkr = existing.totalValuePkr + order.totalAmount,
            collectedPkr = existing.collectedPkr + order.paidAmount,
            orderCount = existing.orderCount + 1
        )
    }

    return dayBuckets.values.toList()
}
