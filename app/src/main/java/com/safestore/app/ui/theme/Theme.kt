package com.safestore.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.safestore.app.R

val Amber = Color(0xFFE0A030)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE3B76B),
    onPrimary = Color(0xFF2B1E05),
    primaryContainer = Color(0xFF3A2E17),
    onPrimaryContainer = Color(0xFFF6DDAE),
    secondary = Color(0xFF9DB4E0),
    onSecondary = Color(0xFF0E1A30),
    secondaryContainer = Color(0xFF243149),
    onSecondaryContainer = Color(0xFFD6E2FA),
    background = Color(0xFF0D1016),
    onBackground = Color(0xFFE9EBF1),
    surface = Color(0xFF151A23),
    onSurface = Color(0xFFE9EBF1),
    surfaceVariant = Color(0xFF1E2531),
    onSurfaceVariant = Color(0xFFA3ABBB),
    surfaceContainerLowest = Color(0xFF0B0E13),
    surfaceContainerLow = Color(0xFF131821),
    surfaceContainer = Color(0xFF171C26),
    surfaceContainerHigh = Color(0xFF1B212C),
    surfaceContainerHighest = Color(0xFF222936),
    outline = Color(0xFF3A4354),
    outlineVariant = Color(0xFF262E3B),
    error = Color(0xFFFF6B6B),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF8A5F17),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF5E6C8),
    onPrimaryContainer = Color(0xFF2B1E05),
    secondary = Color(0xFF3F5B8C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE6F8),
    onSecondaryContainer = Color(0xFF0E1A30),
    background = Color(0xFFF7F5F1),
    onBackground = Color(0xFF151922),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF151922),
    surfaceVariant = Color(0xFFEFECE6),
    onSurfaceVariant = Color(0xFF5F6675),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFBFAF7),
    surfaceContainer = Color(0xFFF7F5F1),
    surfaceContainerHigh = Color(0xFFF3F0EA),
    surfaceContainerHighest = Color(0xFFEDE9E2),
    outline = Color(0xFFD3CEC4),
    outlineVariant = Color(0xFFE6E2DA),
    error = Color(0xFFC62828),
)

private val AppFont = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

private fun TextStyle.app(weight: FontWeight, tracking: TextUnit = TextUnit.Unspecified): TextStyle = copy(
    fontFamily = AppFont,
    fontWeight = weight,
    letterSpacing = if (tracking == TextUnit.Unspecified) letterSpacing else tracking,
)

private val AppTypography: Typography = Typography().let { t ->
    t.copy(
        displayLarge = t.displayLarge.app(FontWeight.Bold, (-0.5).sp),
        displayMedium = t.displayMedium.app(FontWeight.Bold, (-0.5).sp),
        displaySmall = t.displaySmall.app(FontWeight.Bold, (-0.4).sp),
        headlineLarge = t.headlineLarge.app(FontWeight.Bold, (-0.4).sp),
        headlineMedium = t.headlineMedium.app(FontWeight.Bold, (-0.3).sp),
        headlineSmall = t.headlineSmall.app(FontWeight.SemiBold, (-0.2).sp),
        titleLarge = t.titleLarge.app(FontWeight.SemiBold),
        titleMedium = t.titleMedium.app(FontWeight.SemiBold),
        titleSmall = t.titleSmall.app(FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.app(FontWeight.Normal),
        bodyMedium = t.bodyMedium.app(FontWeight.Normal),
        bodySmall = t.bodySmall.app(FontWeight.Normal),
        labelLarge = t.labelLarge.app(FontWeight.Medium),
        labelMedium = t.labelMedium.app(FontWeight.Medium),
        labelSmall = t.labelSmall.app(FontWeight.Medium),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun SafeStoreTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
