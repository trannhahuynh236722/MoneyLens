package com.moneylens.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush

@Immutable
data class MoneyLensPalette(
    val gradientStart: Color, val gradientMid: Color, val gradientEnd: Color,
    val expense: Color, val subtle: Color, val navigation: Color
) {
    val isDark: Boolean get() = gradientEnd == Color(0xFF191727)
    val quickColors: List<Color> get() = if (isDark) listOf(Color(0xFF433629), Color(0xFF25394C), Color(0xFF422C3D), Color(0xFF342C4A), Color(0xFF243B35))
        else listOf(Color(0xFFFFF1DC), Color(0xFFE7F1F8), Color(0xFFFCE8ED), Color(0xFFF0EBFC), Color(0xFFE5F2E9))
    val summaryExpense: Color get() = if (isDark) Color(0xFF422C3D) else Color(0xFFFCE8ED)
    val income: Color get() = if (isDark) Color(0xFF243B35) else Color(0xFFE5F2E9)
    val incomeText: Color get() = if (isDark) Color(0xFFA4E3BF) else Color(0xFF27684B)
    val expenseText: Color get() = if (isDark) Color(0xFFFFB2C8) else Color(0xFFA33C60)
    val background: Brush get() = Brush.verticalGradient(
        0f to gradientStart, .452f to gradientMid, 1f to gradientEnd
    )
}
private val LightPalette = MoneyLensPalette(Color(0xFFB8A9ED), Color(0xFFF2E5F4), Color(0xFFFFFDF9),
    Color(0xFFFCE8EF), Color(0xFFF0EBFC), Color.White)
private val DarkPalette = MoneyLensPalette(Color(0xFF453762), Color(0xFF2B243F), Color(0xFF191727),
    Color(0xFF493243), Color(0xFF393148), Color(0xFF211D32))
val LocalMoneyLensPalette = staticCompositionLocalOf { LightPalette }
object MoneyLensDesign {
    val colors: MoneyLensPalette @Composable get() = LocalMoneyLensPalette.current
}
private val LightColors = lightColorScheme(
    primary = Color(0xFFE9ACBB), onPrimary = Color(0xFF292936),
    primaryContainer = Color(0xFFFCE8ED), onPrimaryContainer = Color(0xFFC56C88),
    secondary = Color(0xFFC56C88), onSecondary = Color.White,
    secondaryContainer = Color(0xFFEEEFE8), onSecondaryContainer = Color(0xFF292936),
    background = Color(0xFFF8F5FB), onBackground = Color(0xFF292936),
    surface = Color.White, onSurface = Color(0xFF292936),
    surfaceVariant = Color(0xFFF0EBFC), onSurfaceVariant = Color(0xFF777890),
    outline = Color(0xFFE4E7E3), error = Color(0xFFB52357)
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFE9ACBB), onPrimary = Color(0xFF292936),
    primaryContainer = Color(0xFF493B60), onPrimaryContainer = Color(0xFFFFDCE8),
    secondary = Color(0xFFE9ACBB), onSecondary = Color(0xFF292936),
    secondaryContainer = Color(0xFF393148), onSecondaryContainer = Color(0xFFF7F3FF),
    background = Color(0xFF191727), onBackground = Color(0xFFF7F3FF),
    surface = Color(0xFF302B43), onSurface = Color(0xFFF7F3FF),
    surfaceVariant = Color(0xFF393148), onSurfaceVariant = Color(0xFFD4CCE4),
    outline = Color(0xFF5A506A), error = Color(0xFFFFABC8)
)
@Composable
fun MoneyLensTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMoneyLensPalette provides if (darkTheme) DarkPalette else LightPalette) {
        MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = MoneyLensTypography, content = content)
    }
}
