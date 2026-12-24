package com.moneylens.app.ui.screens.auth

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.moneylens.app.ui.theme.MoneyLensDesign
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Immutable
data class AuthV2Palette(
    val isDark: Boolean,
    val backdropTop: Color,
    val backdropMid: Color,
    val backdropBottom: Color,
    val orbApricot: Color,
    val orbLightBlue: Color,
    val orbSage: Color,
    val cardSurface: Color,
    val cardSubSurface: Color,
    val cardBorder: Color,
    val fieldSurface: Color,
    val fieldBorder: Color,
    val fieldFocusedBorder: Color,
    val primaryButton: Color,
    val onPrimaryButton: Color,
    val disabledPrimaryButton: Color,
    val onDisabledPrimaryButton: Color,
    val secondaryButton: Color,
    val secondaryButtonBorder: Color,
    val onSecondaryButton: Color,
    val socialSurface: Color,
    val socialBorder: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val inputIconMuted: Color,
    val accentPrimary: Color,
    val accentSecondary: Color,
    val successSurface: Color,
    val successInk: Color,
    val errorSurface: Color,
    val errorInk: Color,
    val goldAccent: Color
) {
    val backdropBrush: Brush
        get() = Brush.verticalGradient(
            0.0f to backdropTop,
            0.48f to backdropMid,
            1.0f to backdropBottom
        )
}

// MoneyLens Playful Modern — Dusty Blue + Cream (Balanced)
private val LightAuthV2Palette = AuthV2Palette(
    isDark = false,
    backdropTop = Color(0xFFDCE6EF),        // Light Blue
    backdropMid = Color(0xFFF1F3F0),        // Soft Light Blue -> Warm Cream blend
    backdropBottom = Color(0xFFFAF8F3),     // Warm Cream
    orbApricot = Color(0x45D9AD91),         // Apricot decorative accent
    orbLightBlue = Color(0x66DCE6EF),       // Light Blue decorative accent
    orbSage = Color(0x4CB5C2AE),            // Sage Green decorative accent
    cardSurface = Color(0xFFFCFBF8),
    cardSubSurface = Color(0xFFEDF2F7),
    cardBorder = Color(0xFFDCE6EF),         // Light Blue
    fieldSurface = Color(0xFFFAF8F3),       // Warm Cream
    fieldBorder = Color(0xFFDCE6EF),        // Light Blue
    fieldFocusedBorder = Color(0xFF829BB5), // Dusty Blue
    primaryButton = Color(0xFF829BB5),      // Dusty Blue
    onPrimaryButton = Color.White,
    disabledPrimaryButton = Color(0xFF829BB5).copy(alpha = 0.48f),
    onDisabledPrimaryButton = Color.White.copy(alpha = 0.85f),
    secondaryButton = Color(0xFFDCE6EF),    // Light Blue
    secondaryButtonBorder = Color(0xFFC5D5E4),
    onSecondaryButton = Color(0xFF37343D),  // Charcoal
    socialSurface = Color(0xFFFAF8F3),      // Warm Cream
    socialBorder = Color(0xFFDCE6EF),       // Light Blue
    inkPrimary = Color(0xFF37343D),         // Charcoal
    inkSecondary = Color(0xFF5F5C66),       // Accessible supporting Charcoal-Gray
    inkMuted = Color(0xFF85838A),           // Muted Gray
    inputIconMuted = Color(0xFF728395),     // Muted blue-gray derived from Dusty Blue
    accentPrimary = Color(0xFF4A6580),      // Accessible darker Dusty Blue for links/icons
    accentSecondary = Color(0xFF829BB5),    // Dusty Blue
    successSurface = Color(0xFFE5EDE1),     // Soft Sage Green tint
    successInk = Color(0xFF3E5E39),         // Accessible Sage Green ink
    errorSurface = Color(0xFFF9EAE6),       // Soft warm Apricot-coral tint
    errorInk = Color(0xFFA8423B),           // Accessible warm error ink
    goldAccent = Color(0xFFD9AD91)          // Apricot highlight
)

// MoneyLens Dusty Blue Night Mode (WCAG AA Verified)
private val DarkAuthV2Palette = AuthV2Palette(
    isDark = true,
    backdropTop = Color(0xFF232D38),
    backdropMid = Color(0xFF1D232B),
    backdropBottom = Color(0xFF17191E),
    orbApricot = Color(0x24D9AD91),
    orbLightBlue = Color(0x28829BB5),
    orbSage = Color(0x22B5C2AE),
    cardSurface = Color(0xFF232830),
    cardSubSurface = Color(0xFF2C343F),
    cardBorder = Color(0xFF627386),         // >= 3:1 UI border contrast on #232830
    fieldSurface = Color(0xFF29303A),
    fieldBorder = Color(0xFF718397),        // Official Input Border (>= 3:1 on #232830 & #29303A)
    fieldFocusedBorder = Color(0xFF8FA8C2),
    primaryButton = Color(0xFF829BB5),
    onPrimaryButton = Color(0xFF182028),
    disabledPrimaryButton = Color(0xFF394654),
    onDisabledPrimaryButton = Color(0xFFB5C0CC), // >= 4.5:1 on #394654
    secondaryButton = Color(0xFF2C343F),    // Official Secondary Surface
    secondaryButtonBorder = Color(0xFF718397),
    onSecondaryButton = Color(0xFFDCE6EF),
    socialSurface = Color(0xFF29303A),
    socialBorder = Color(0xFF718397),
    inkPrimary = Color(0xFFF5F3EE),
    inkSecondary = Color(0xFFC8CDD4),
    inkMuted = Color(0xFF969EA8),           // Official Muted Text (>= 4.5:1 on #29303A)
    inputIconMuted = Color(0xFF96A5B5),     // Accessible muted blue-gray (>= 5:1 on #29303A)
    accentPrimary = Color(0xFF9FB7CF),
    accentSecondary = Color(0xFFB5C2AE),
    successSurface = Color(0xFF233428),
    successInk = Color(0xFFA8CCA1),
    errorSurface = Color(0xFF3D2626),
    errorInk = Color(0xFFF0A69E),
    goldAccent = Color(0xFFD9AD91)
)

val LocalAuthV2Palette = staticCompositionLocalOf { LightAuthV2Palette }

object AuthV2Theme {
    val colors: AuthV2Palette
        @Composable get() = LocalAuthV2Palette.current
}

@Composable
fun AuthV2Background(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = if (MoneyLensDesign.colors.isDark) DarkAuthV2Palette else LightAuthV2Palette
    val transition = rememberInfiniteTransition(label = "auth_bg_orbs")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "auth_bg_phase"
    )

    CompositionLocalProvider(
        LocalAuthV2Palette provides palette,
        LocalContentColor provides palette.inkPrimary
    ) {
        ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(palette.backdropBrush)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val driftX = cos(phase) * size.width * 0.03f
                    val driftY = sin(phase) * size.height * 0.018f
                    drawCircle(
                        color = palette.orbLightBlue,
                        radius = size.width * 0.42f,
                        center = Offset(size.width * 0.88f + driftX, size.height * 0.12f - driftY)
                    )
                    drawCircle(
                        color = palette.orbApricot,
                        radius = size.width * 0.38f,
                        center = Offset(size.width * 0.12f - driftX, size.height * 0.34f + driftY)
                    )
                    drawCircle(
                        color = palette.orbSage,
                        radius = size.width * 0.46f,
                        center = Offset(size.width * 0.78f - driftX, size.height * 0.88f + driftY)
                    )
                }
                content()
            }
        }
    }
}
