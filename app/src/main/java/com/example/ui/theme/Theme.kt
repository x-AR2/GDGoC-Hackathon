package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightColorScheme = lightColorScheme(
    primary = BerryRose,
    onPrimary = Color.White,
    primaryContainer = PetalPink,
    onPrimaryContainer = DeepPlum,
    secondary = RoseGold,
    onSecondary = Color.White,
    secondaryContainer = SoftBlushContainer,
    onSecondaryContainer = DeepPlum,
    tertiary = MarigoldAccent,
    onTertiary = Color.White,
    tertiaryContainer = MarigoldSoft,
    onTertiaryContainer = DeepPlum,
    background = BlushIvoryBackground,
    onBackground = DeepPlum,
    surface = PearlWhiteSurface,
    onSurface = DeepPlum,
    surfaceVariant = SoftPetalSurfaceVariant,
    onSurfaceVariant = MutedMauveText,
    outline = PetalOutline,
    outlineVariant = PetalOutlineVariant,
    error = DangerCrimson,
    onError = Color.White,
    errorContainer = DangerCrimsonContainer,
    onErrorContainer = DangerCrimson
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkRosePrimary,
    onPrimary = DarkOnRosePrimary,
    primaryContainer = DarkRoseContainer,
    onPrimaryContainer = DarkOnRoseContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnRoseContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    background = DarkBlushBackground,
    onBackground = DarkOnSurface,
    surface = DarkBlushSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkBlushSurfaceVariant,
    onSurfaceVariant = DarkMutedText,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer
)

val SakhiShapes = Shapes(
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun SakhiSafeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = SakhiShapes,
        content = content
    )
}
