package com.moneylens.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

@Immutable
data class MoneyLensPalette(
    val isDark: Boolean,
    val gradientStart: Color,
    val gradientMid: Color,
    val gradientEnd: Color,
    val cardSurface: Color,
    val secondarySurface: Color,
    val inputSurface: Color,
    val lightBlueSurface: Color,
    val border: Color,
    val interactiveBorder: Color,
    val primaryDustyBlue: Color,
    val primaryAccessible: Color,
    val activeAccent: Color,
    val onPrimary: Color,
    val sage: Color,
    val apricot: Color,
    val lavender: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val incomeText: Color,
    val incomeSurface: Color,
    val expenseText: Color,
    val expenseSurface: Color,
    val navigation: Color,
    val expense: Color,
    val subtle: Color,
    val heroSurfaceTop: Color,
    val heroSurfaceBottom: Color,
    val heroTextPrimary: Color,
    val heroTextSecondary: Color,
    val heroProgressActive: Color,
    val heroProgressTrack: Color,
    val heroPillSurface: Color,
    val heroPillText: Color,
    val heroWarningText: Color
) {
    val quickColors: List<Color>
        get() = if (isDark) {
            listOf(
                Color(0xFF3A3127), // Muted Apricot dark tile
                Color(0xFF243444), // Muted Dusty Blue dark tile
                Color(0xFF3B2B31), // Muted Coral/Rose dark tile
                Color(0xFF2F2D3E), // Muted Lavender dark tile
                Color(0xFF26352B)  // Muted Sage dark tile
            )
        } else {
            listOf(
                Color(0xFFFAF0E3), // Soft Apricot tile
                Color(0xFFE6EFF7), // Soft Light Blue tile
                Color(0xFFF9EAEE), // Soft Dusty Coral tile
                Color(0xFFEEEAF7), // Soft Lavender tile
                Color(0xFFE9F1E7)  // Soft Sage tile
            )
        }

    val summaryExpense: Color get() = expenseSurface
    val income: Color get() = incomeSurface

    val background: Brush
        get() = Brush.verticalGradient(
            0f to gradientStart,
            0.35f to gradientMid,
            1f to gradientEnd
        )
}

private val LightPalette = MoneyLensPalette(
    isDark = false,
    gradientStart = Color(0xFFF3F5F7),
    gradientMid = Color(0xFFFAF8F3),
    gradientEnd = Color(0xFFFAF8F3),
    cardSurface = Color(0xFFFFFFFF),
    secondarySurface = Color(0xFFEAF0F5),
    inputSurface = Color(0xFFFAF8F3),
    lightBlueSurface = Color(0xFFDCE6EF),
    border = Color(0xFFDCE5EE),
    interactiveBorder = Color(0xFF829BB5),
    primaryDustyBlue = Color(0xFF829BB5),
    primaryAccessible = Color(0xFF496782),
    activeAccent = Color(0xFF496782),
    onPrimary = Color(0xFF182028),
    sage = Color(0xFFB5C2AE),
    apricot = Color(0xFFD9AD91),
    lavender = Color(0xFFB9B4D0),
    textPrimary = Color(0xFF28292A),
    textSecondary = Color(0xFF5F5C66),
    textMuted = Color(0xFF7D7B84),
    incomeText = Color(0xFF3C734E),
    incomeSurface = Color(0xFFE3EFE7),
    expenseText = Color(0xFFA34B53),
    expenseSurface = Color(0xFFF7E7E8),
    navigation = Color(0xFF28292A),
    expense = Color(0xFFEAF0F5),
    subtle = Color(0xFFDCE6EF),
    heroSurfaceTop = Color(0xFF55748F),
    heroSurfaceBottom = Color(0xFF4B6882),
    heroTextPrimary = Color(0xFFFFFFFF),
    heroTextSecondary = Color(0xFFE7EDF2),
    heroProgressActive = Color(0xFFF3E8D7),
    heroProgressTrack = Color(0xFF849BAD),
    heroPillSurface = Color(0xFFFAF8F3),
    heroPillText = Color(0xFF354F66),
    heroWarningText = Color(0xFFFFDADE)
)

private val DarkPalette = MoneyLensPalette(
    isDark = true,
    gradientStart = Color(0xFF1F262F),
    gradientMid = Color(0xFF1A1F26),
    gradientEnd = Color(0xFF17191E),
    cardSurface = Color(0xFF232830),
    secondarySurface = Color(0xFF2C343F),
    inputSurface = Color(0xFF29303A),
    lightBlueSurface = Color(0xFF2C343F),
    border = Color(0xFF414C59),
    interactiveBorder = Color(0xFF718397),
    primaryDustyBlue = Color(0xFF829BB5),
    primaryAccessible = Color(0xFF9FB7CF),
    activeAccent = Color(0xFF9FB7CF),
    onPrimary = Color(0xFF182028),
    sage = Color(0xFFB5C2AE),
    apricot = Color(0xFFD9AD91),
    lavender = Color(0xFFB9B4D0),
    textPrimary = Color(0xFFF5F3EE),
    textSecondary = Color(0xFFC8CDD4),
    textMuted = Color(0xFF969EA8),
    incomeText = Color(0xFFA8CCA1),
    incomeSurface = Color(0xFF233428),
    expenseText = Color(0xFFF0A69E),
    expenseSurface = Color(0xFF3D2626),
    navigation = Color(0xFF1D222B),
    expense = Color(0xFF232830),
    subtle = Color(0xFF2C343F),
    heroSurfaceTop = Color(0xFF30485D),
    heroSurfaceBottom = Color(0xFF273B4E),
    heroTextPrimary = Color(0xFFF5F3EE),
    heroTextSecondary = Color(0xFFC8CDD4),
    heroProgressActive = Color(0xFF9FB7CF),
    heroProgressTrack = Color(0xFF465868),
    heroPillSurface = Color(0xFF213140),
    heroPillText = Color(0xFFF5F3EE),
    heroWarningText = Color(0xFFF0A69E)
)

val LocalMoneyLensPalette = staticCompositionLocalOf { LightPalette }

object MoneyLensDesign {
    val colors: MoneyLensPalette @Composable get() = LocalMoneyLensPalette.current
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF829BB5),
    onPrimary = Color(0xFF182028),
    primaryContainer = Color(0xFFDCE6EF),
    onPrimaryContainer = Color(0xFF496782),
    secondary = Color(0xFF496782),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAF0F5),
    onSecondaryContainer = Color(0xFF28292A),
    tertiary = Color(0xFFB5C2AE),
    onTertiary = Color(0xFF182028),
    background = Color(0xFFFAF8F3),
    onBackground = Color(0xFF28292A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF28292A),
    surfaceVariant = Color(0xFFEAF0F5),
    onSurfaceVariant = Color(0xFF5F5C66),
    outline = Color(0xFFDCE5EE),
    error = Color(0xFFA34B53),
    onError = Color.White
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF829BB5),
    onPrimary = Color(0xFF182028),
    primaryContainer = Color(0xFF2C343F),
    onPrimaryContainer = Color(0xFF9FB7CF),
    secondary = Color(0xFF9FB7CF),
    onSecondary = Color(0xFF182028),
    secondaryContainer = Color(0xFF29303A),
    onSecondaryContainer = Color(0xFFF5F3EE),
    tertiary = Color(0xFFB5C2AE),
    onTertiary = Color(0xFF182028),
    background = Color(0xFF17191E),
    onBackground = Color(0xFFF5F3EE),
    surface = Color(0xFF232830),
    onSurface = Color(0xFFF5F3EE),
    surfaceVariant = Color(0xFF2C343F),
    onSurfaceVariant = Color(0xFFC8CDD4),
    outline = Color(0xFF414C59),
    error = Color(0xFFF0A69E),
    onError = Color(0xFF182028)
)

@Composable
fun MoneyLensTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMoneyLensPalette provides if (darkTheme) DarkPalette else LightPalette) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = MoneyLensTypography,
            content = content
        )
    }
}
