package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppLanguage
import com.example.data.PaymentVerdict
import com.example.ui.theme.DangerCrimson
import com.example.ui.theme.DangerCrimsonBorder
import com.example.ui.theme.DangerCrimsonContainer
import com.example.ui.theme.RoseSilkEnd
import com.example.ui.theme.RoseSilkStart
import com.example.ui.theme.SafeEmerald
import com.example.ui.theme.SafeEmeraldBorder
import com.example.ui.theme.SafeEmeraldContainer
import com.example.ui.theme.SoftRoseGlow
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberBorder
import com.example.ui.theme.WarningAmberContainer
import com.example.util.bi
import com.example.util.verdictBadge

data class VerdictPalette(
    val accent: Color,
    val container: Color,
    val border: Color,
    val icon: ImageVector
)

fun verdictPalette(verdict: PaymentVerdict): VerdictPalette = when (verdict) {
    PaymentVerdict.SAFE -> VerdictPalette(
        accent = SafeEmerald,
        container = SafeEmeraldContainer,
        border = SafeEmeraldBorder,
        icon = Icons.Filled.CheckCircle
    )
    PaymentVerdict.INCOMPLETE -> VerdictPalette(
        accent = WarningAmber,
        container = WarningAmberContainer,
        border = WarningAmberBorder,
        icon = Icons.Filled.WarningAmber
    )
    PaymentVerdict.SCAM_ALERT -> VerdictPalette(
        accent = DangerCrimson,
        container = DangerCrimsonContainer,
        border = DangerCrimsonBorder,
        icon = Icons.Filled.GppBad
    )
}

/**
 * Adds a delicate rose-petal atmospheric radial glow to boutique surfaces.
 */
fun Modifier.boutiqueAtmosphere(glowColor: Color = SoftRoseGlow): Modifier = this.drawBehind {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                glowColor.copy(alpha = 0.24f),
                glowColor.copy(alpha = 0.0f)
            ),
            center = Offset(size.width * 0.85f, size.height * 0.08f),
            radius = size.width * 0.72f
        ),
        center = Offset(size.width * 0.85f, size.height * 0.08f),
        radius = size.width * 0.72f
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                glowColor.copy(alpha = 0.14f),
                glowColor.copy(alpha = 0.0f)
            ),
            center = Offset(size.width * 0.12f, size.height * 0.28f),
            radius = size.width * 0.55f
        ),
        center = Offset(size.width * 0.12f, size.height * 0.28f),
        radius = size.width * 0.55f
    )
}

@Composable
fun PulsingStatusDot(
    color: Color = SafeEmerald,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "pulse_dot")
    val ringAlpha by transition.animateFloat(
        initialValue = 0.65f,
        targetValue = 0.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = ringAlpha))
        )
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
    }
}

fun copyTextToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun LanguageTogglePill(
    language: AppLanguage,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onToggle)
            .testTag("language_toggle_button")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Translate,
                contentDescription = "Switch language",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = if (language == AppLanguage.ENGLISH) "اردو / EN" else "English",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun VerdictBadgeChip(
    verdict: PaymentVerdict,
    language: AppLanguage,
    modifier: Modifier = Modifier
) {
    val palette = verdictPalette(verdict)
    Surface(
        shape = RoundedCornerShape(50),
        color = palette.container,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Icon(
                imageVector = palette.icon,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = verdictBadge(verdict, language),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = palette.accent
            )
        }
    }
}

@Composable
fun SakhiEmptyStateCard(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(144.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                            )
                        )
                    )
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_safe_empty_1795950403665),
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(126.dp)
                        .clip(CircleShape)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun InlineErrorBanner(
    message: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = DangerCrimsonContainer,
        border = BorderStroke(1.dp, DangerCrimsonBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = "Error",
                tint = DangerCrimson,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = DangerCrimson,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun StepNumberBadge(
    number: String,
    completed: Boolean = false,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(
                if (completed) {
                    Brush.linearGradient(listOf(SafeEmerald, SafeEmerald))
                } else {
                    Brush.linearGradient(listOf(RoseSilkStart, RoseSilkEnd))
                }
            )
    ) {
        if (completed) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = "Completed",
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        } else {
            Text(
                text = number,
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun SandboxModeBanner(
    language: AppLanguage,
    modifier: Modifier = Modifier
) {
    Surface(
        color = WarningAmberContainer,
        border = BorderStroke(1.dp, WarningAmberBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("sandbox_mode_banner")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.BugReport,
                contentDescription = "Sandbox mode active",
                tint = WarningAmber,
                modifier = Modifier.size(18.dp)
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = WarningAmber
            ) {
                Text(
                    text = "SANDBOX",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
            Text(
                text = bi(
                    language,
                    "Synthetic test data only. Isolated from real orders & WhatsApp.",
                    "Sirf test data chal raha hai. Asli orders aur WhatsApp se alag hai."
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = WarningAmber,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
