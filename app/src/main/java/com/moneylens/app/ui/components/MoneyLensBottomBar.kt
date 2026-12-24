package com.moneylens.app.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.moneylens.app.navigation.MoneyLensDestination
import com.moneylens.app.ui.theme.MoneyLensDesign
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

private enum class BottomNavIconKind {
    HOME,
    TRANSACTIONS,
    ANALYTICS,
    PROFILE,
}

private data class BottomNavTabSpec(
    val slotIndex: Int,
    val destination: MoneyLensDestination,
    val label: String,
    val iconKind: BottomNavIconKind,
)

private val NonCameraTabs = listOf(
    BottomNavTabSpec(0, MoneyLensDestination.Home, "Home", BottomNavIconKind.HOME),
    BottomNavTabSpec(1, MoneyLensDestination.Transactions, "Giao dịch", BottomNavIconKind.TRANSACTIONS),
    BottomNavTabSpec(3, MoneyLensDestination.Analytics, "Thống kê", BottomNavIconKind.ANALYTICS),
    BottomNavTabSpec(4, MoneyLensDestination.Profile, "Tài khoản", BottomNavIconKind.PROFILE),
)

/**
 * Shared Morphing Bottom Navigation Bar — NAV-ANIM-02.
 *
 * Implements a genuine floating rounded dock whose top contour morphs continuously
 * using cubic Bézier curves around a circular elevated active bubble:
 * - Floating dock with horizontal margins (12dp) and rounded corners (22–26dp)
 * - Continuous cubic-Bézier curved notch tracking the active bubble frame-by-frame
 * - Active icon elevates (+23dp) into the floating circular bubble above the dock
 * - Fixed centered Camera button with opaque collar & independent shutter/halo motion
 * - Redesigned Playful Modern multi-part vector icon family with per-destination animation
 */
@Composable
fun MoneyLensBottomBar(
    currentRoute: String?,
    animationsEnabled: Boolean? = null,
    onNavigate: (MoneyLensDestination) -> Unit,
) {
    val (isDark) = MoneyLensDesign.colors
    val isInspection = LocalInspectionMode.current
    val animatorsEnabled = animationsEnabled ?: (
        remember {
            runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(defaultValue = true)
        } && !isInspection
    )

    // Section 8 Official Light & Dark Color Tokens (WCAG AA compliant)
    val dockBackground = if (isDark) Color(0xFF232830) else Color(0xFF28292A)
    val activeBubbleColor = if (isDark) Color(0xFF9FB7CF) else Color(0xFF829BB5)
    val onActiveIconColor = Color(0xFF182028)
    val activeLabelColor = if (isDark) Color(0xFFF5F3EE) else Color.White
    val inactiveIconColor = if (isDark) Color(0xFFAEB7C2) else Color(0xFFBFC2C9)
    val inactiveLabelColor = if (isDark) Color(0xFFAEB7C2) else Color(0xFFBFC2C9)
    val cameraButtonColor = if (isDark) Color(0xFF9FB7CF) else Color(0xFF829BB5)
    val cameraInactiveColor = if (isDark) Color(0xFF829BB5) else Color(0xFF829BB5)
    val cameraOuterRingColor = if (isDark) Color(0xFF465568) else Color(0xFFDCE6EF)
    val cameraActiveHaloColor = Color(0xFFD9AD91)

    val targetNonCameraSlot = remember(currentRoute) {
        NonCameraTabs.firstOrNull { it.destination.route == currentRoute }?.slotIndex
    }
    val isCameraActive = currentRoute == MoneyLensDestination.Camera.route
    val largeFont = LocalDensity.current.fontScale > 1.2f

    // Continuous spring-physics bubble & notch tracking (420–550ms travel with gentle overshoot)
    val bubbleSlot = remember { Animatable((targetNonCameraSlot ?: 0).toFloat()) }
    val notchPresence = remember { Animatable(if (targetNonCameraSlot != null) 1f else 0f) }
    var travelSpan by remember { mutableFloatStateOf(1f) }
    var previousNonCameraSlot by remember { mutableStateOf(targetNonCameraSlot) }

    LaunchedEffect(targetNonCameraSlot, animatorsEnabled) {
        if (targetNonCameraSlot == null) {
            if (animatorsEnabled) {
                notchPresence.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing)
                )
            } else {
                notchPresence.snapTo(0f)
            }
            previousNonCameraSlot = null
            return@LaunchedEffect
        }

        val targetFloat = targetNonCameraSlot.toFloat()
        if (!animatorsEnabled) {
            bubbleSlot.snapTo(targetFloat)
            travelSpan = 1f
            notchPresence.snapTo(1f)
            previousNonCameraSlot = targetNonCameraSlot
            return@LaunchedEffect
        }

        // Entering a non-Camera tab from Camera/sub-route emerges smoothly on the target side
        // of the fixed center Camera button without overlapping Camera.
        if ((previousNonCameraSlot == null) || (notchPresence.value < 0.05f)) {
            val entryOrigin = if (targetNonCameraSlot < 2) 1.38f else 2.62f
            bubbleSlot.snapTo(entryOrigin)
            notchPresence.snapTo(0.15f)
        }

        val distance = abs(targetFloat - bubbleSlot.value).coerceAtLeast(0.45f)
        travelSpan = distance
        coroutineScope {
            launch {
                notchPresence.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 320, easing = LinearOutSlowInEasing)
                )
            }
            launch {
                bubbleSlot.animateTo(
                    targetValue = targetFloat,
                    animationSpec = spring(
                        dampingRatio = 0.72f,
                        stiffness = if (distance > 2f) 165f else 195f
                    )
                )
            }
        }
        previousNonCameraSlot = targetNonCameraSlot
    }

    // Organic droplet velocity stretch synced with bubble flight
    val rawStretch = if (targetNonCameraSlot != null && animatorsEnabled && travelSpan > 0.05f) {
        val remaining = (abs(targetNonCameraSlot.toFloat() - bubbleSlot.value) / travelSpan).coerceIn(0f, 1f)
        kotlin.math.sin(remaining * Math.PI).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }
    val smoothMorph by animateFloatAsState(
        targetValue = rawStretch,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 90 else 0, easing = FastOutSlowInEasing),
        label = "navMorphStretch"
    )

    // Floating dock geometry targets (Section 4)
    val dockOuterMargin = 12.dp
    val dockInnerRowPadding = 14.dp
    val bottomFloatMargin = 8.dp
    val headroom = 26.dp
    val dockHeight = if (largeFont) 72.dp else 66.dp
    val totalBarHeight = headroom + dockHeight
    val bubbleDiameter = 46.dp
    val dockTopOffset = headroom

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = dockOuterMargin)
            .padding(bottom = bottomFloatMargin)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(totalBarHeight)
        ) {
            val density = LocalDensity.current
            val barWidthPx = with(density) { maxWidth.toPx() }
            val dockTopPx = with(density) { dockTopOffset.toPx() }
            val dockBottomPx = with(density) { totalBarHeight.toPx() }
            val dockHeightPx = dockBottomPx - dockTopPx
            val rowPadPx = with(density) { dockInnerRowPadding.toPx() }
            val rowWidthPx = (barWidthPx - 2f * rowPadPx).coerceAtLeast(1f)
            val slotWidthPx = rowWidthPx / 5f

            val currentSlotPos = bubbleSlot.value
            val presence = notchPresence.value.coerceIn(0f, 1f)
            val centerProximity = (1f - (abs(currentSlotPos - 2f) / 0.80f)).coerceIn(0f, 1f)

            val notchCenterX = rowPadPx + slotWidthPx * (currentSlotPos + 0.5f)
            val maxNotchDepthPx = with(density) { 27.dp.toPx() }
            val activeNotchDepthPx = maxNotchDepthPx * presence * (1f - 0.58f * centerProximity)
            val notchHalfSpanPx = with(density) { 33.dp.toPx() }

            val dockPath = remember { Path() }
            val shadowPath = remember { Path() }

            // Layer 1: Curved Morphing Floating Dock (Canvas + Cubic Bézier Notch)
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("nav_dock_canvas")
                    .clearAndSetSemantics { }
            ) {
                val w = size.width
                val h = size.height
                val bottomR = 26.dp.toPx().coerceAtMost(dockHeightPx * 0.45f)
                val baseTopR = 20.dp.toPx().coerceAtMost(dockHeightPx * 0.40f)

                val rawX0 = notchCenterX - notchHalfSpanPx
                val rawX3 = notchCenterX + notchHalfSpanPx
                val topLeftR = if (activeNotchDepthPx > 1f) {
                    minOf(baseTopR, (rawX0 - 2.dp.toPx()).coerceAtLeast(10.dp.toPx()))
                } else {
                    baseTopR
                }
                val topRightR = if (activeNotchDepthPx > 1f) {
                    minOf(baseTopR, (w - rawX3 - 2.dp.toPx()).coerceAtLeast(10.dp.toPx()))
                } else {
                    baseTopR
                }
                val x0 = rawX0.coerceAtLeast(topLeftR)
                val x3 = rawX3.coerceAtMost(w - topRightR)

                fun buildDockPath(target: Path, yShift: Float) {
                    val top = dockTopPx + yShift
                    val bottom = h + yShift
                    val notchBottom = top + activeNotchDepthPx
                    target.reset()
                    target.moveTo(0f, top + topLeftR)
                    target.quadraticTo(0f, top, topLeftR, top)
                    if (activeNotchDepthPx > 0.5f && x3 > x0 + 4f) {
                        target.lineTo(x0, top)
                        val leftSpan = (notchCenterX - x0).coerceAtLeast(1f)
                        val rightSpan = (x3 - notchCenterX).coerceAtLeast(1f)
                        target.cubicTo(
                            x0 + leftSpan * 0.44f, top,
                            notchCenterX - leftSpan * 0.48f, notchBottom,
                            notchCenterX, notchBottom
                        )
                        target.cubicTo(
                            notchCenterX + rightSpan * 0.48f, notchBottom,
                            x3 - rightSpan * 0.44f, top,
                            x3, top
                        )
                    }
                    target.lineTo(w - topRightR, top)
                    target.quadraticTo(w, top, w, top + topRightR)
                    target.lineTo(w, bottom - bottomR)
                    target.quadraticTo(w, bottom, w - bottomR, bottom)
                    target.lineTo(bottomR, bottom)
                    target.quadraticTo(0f, bottom, 0f, bottom - bottomR)
                    target.close()
                }

                // Soft floating elevation shadow
                buildDockPath(shadowPath, 3.dp.toPx())
                drawPath(
                    path = shadowPath,
                    color = Color.Black.copy(alpha = if (isDark) 0.34f else 0.16f)
                )

                // Dock body
                buildDockPath(dockPath, 0f)
                drawPath(
                    path = dockPath,
                    color = dockBackground
                )

                // Subtle rim highlight along the curved silhouette
                drawPath(
                    path = dockPath,
                    color = Color.White.copy(alpha = if (isDark) 0.08f else 0.07f),
                    style = Stroke(width = 0.9.dp.toPx())
                )
            }

            // Layer 2: Floating Circular Active Bubble sitting in the curved cradle
            if (presence > 0.01f) {
                val bubbleCenterX = dockInnerRowPadding +
                    ((maxWidth - dockInnerRowPadding * 2f) / 5f) * (currentSlotPos + 0.5f)
                val bubbleX = (bubbleCenterX - bubbleDiameter / 2f).coerceIn(
                    0.dp,
                    (maxWidth - bubbleDiameter).coerceAtLeast(0.dp)
                )
                // Sits centered at y = 26dp (right along the dock neckline, cradled inside the 27dp notch)
                val bubbleY = 3.dp + (12.dp * (1f - presence)) + (6.dp * centerProximity)
                val centerAvoidanceScale = 1f - 0.32f * centerProximity
                val centerAvoidanceAlpha = 1f - 0.78f * centerProximity

                Box(
                    modifier = Modifier
                        .offset(x = bubbleX, y = bubbleY)
                        .size(bubbleDiameter)
                        .zIndex(1f)
                        .testTag("nav_active_bubble")
                        .graphicsLayer {
                            val baseScale = (0.58f + 0.42f * presence) * centerAvoidanceScale
                            scaleX = baseScale * (1f + 0.14f * smoothMorph)
                            scaleY = baseScale * (1f - 0.07f * smoothMorph)
                            alpha = presence * centerAvoidanceAlpha
                        }
                        .shadow(elevation = 7.dp, shape = CircleShape, clip = false)
                        .background(color = activeBubbleColor, shape = CircleShape)
                        .border(
                            width = 1.5.dp,
                            color = Color.White.copy(alpha = if (isDark) 0.25f else 0.22f),
                            shape = CircleShape
                        )
                        .clearAndSetSemantics { }
                )
            }

            // Layer 3: Foreground 5 Navigation Tabs (4 Morphing Tabs + Fixed Center Camera)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = dockInnerRowPadding)
                    .zIndex(2f)
                    .selectableGroup(),
                verticalAlignment = Alignment.Bottom
            ) {
                NonCameraTabs.take(2).forEach { tab ->
                    MorphingNavTabItem(
                        spec = tab,
                        isSelected = currentRoute == tab.destination.route,
                        headroom = headroom,
                        onActiveIconColor = onActiveIconColor,
                        activeLabelColor = activeLabelColor,
                        inactiveIconColor = inactiveIconColor,
                        inactiveLabelColor = inactiveLabelColor,
                        largeFont = largeFont,
                        animatorsEnabled = animatorsEnabled,
                        onClick = { onNavigate(tab.destination) },
                        modifier = Modifier.weight(1f)
                    )
                }

                FixedCenterCameraTab(
                    isSelected = isCameraActive,
                    dockBackground = dockBackground,
                    cameraBackground = if (isCameraActive) cameraButtonColor else cameraInactiveColor,
                    cameraIconColor = onActiveIconColor,
                    cameraOuterRingColor = cameraOuterRingColor,
                    cameraActiveHaloColor = cameraActiveHaloColor,
                    activeLabelColor = activeLabelColor,
                    inactiveLabelColor = inactiveLabelColor,
                    largeFont = largeFont,
                    animatorsEnabled = animatorsEnabled,
                    onClick = { onNavigate(MoneyLensDestination.Camera) },
                    modifier = Modifier
                        .weight(1f)
                        .zIndex(3f)
                )

                NonCameraTabs.drop(2).forEach { tab ->
                    MorphingNavTabItem(
                        spec = tab,
                        isSelected = currentRoute == tab.destination.route,
                        headroom = headroom,
                        onActiveIconColor = onActiveIconColor,
                        activeLabelColor = activeLabelColor,
                        inactiveIconColor = inactiveIconColor,
                        inactiveLabelColor = inactiveLabelColor,
                        largeFont = largeFont,
                        animatorsEnabled = animatorsEnabled,
                        onClick = { onNavigate(tab.destination) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun MorphingNavTabItem(
    spec: BottomNavTabSpec,
    isSelected: Boolean,
    headroom: Dp,
    onActiveIconColor: Color,
    activeLabelColor: Color,
    inactiveIconColor: Color,
    inactiveLabelColor: Color,
    largeFont: Boolean,
    animatorsEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconTint by animateColorAsState(
        targetValue = if (isSelected) onActiveIconColor else inactiveIconColor,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 220 else 0),
        label = "navIconTint_${spec.destination.route}"
    )
    val labelColor by animateColorAsState(
        targetValue = if (isSelected) activeLabelColor else inactiveLabelColor,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 200 else 0),
        label = "navLabelColor_${spec.destination.route}"
    )
    // Section 4: Active icon elevates 18–24dp (22dp) out of dock into the floating circular bubble center
    val iconElevationY by animateDpAsState(
        targetValue = if (isSelected) (-22).dp else 0.dp,
        animationSpec = if (animatorsEnabled) {
            spring(dampingRatio = 0.68f, stiffness = 260f)
        } else {
            tween(durationMillis = 0)
        },
        label = "navIconElevation_${spec.destination.route}"
    )
    val labelScale by animateFloatAsState(
        targetValue = if (isSelected && animatorsEnabled) 1.04f else 1f,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 200 else 0),
        label = "navLabelScale_${spec.destination.route}"
    )

    Column(
        modifier = modifier
            .fillMaxHeight()
            .selectable(
                selected = isSelected,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(bottom = 7.dp)
            .semantics {
                contentDescription = spec.label
                selected = isSelected
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom
    ) {
        Spacer(modifier = Modifier.height(headroom - 14.dp))

        // Icon anchor sits inside dock at rest, rises 23dp when active into the bubble center
        Box(
            modifier = Modifier
                .size(34.dp)
                .offset(y = iconElevationY)
                .testTag("nav_icon_${spec.destination.route}"),
            contentAlignment = Alignment.Center
        ) {
            when (spec.iconKind) {
                BottomNavIconKind.HOME -> HomeModernIcon(
                    tint = iconTint,
                    isSelected = isSelected,
                    animatorsEnabled = animatorsEnabled
                )
                BottomNavIconKind.TRANSACTIONS -> ReceiptLedgerIcon(
                    tint = iconTint,
                    isSelected = isSelected,
                    animatorsEnabled = animatorsEnabled
                )
                BottomNavIconKind.ANALYTICS -> BarsChartIcon(
                    tint = iconTint,
                    isSelected = isSelected,
                    animatorsEnabled = animatorsEnabled
                )
                BottomNavIconKind.PROFILE -> AccountAvatarIcon(
                    tint = iconTint,
                    isSelected = isSelected,
                    animatorsEnabled = animatorsEnabled
                )
            }
        }

        Text(
            text = spec.label,
            fontSize = 10.sp,
            lineHeight = 13.sp,
            letterSpacing = if (largeFont) (-0.25).sp else 0.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = labelColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(top = 6.dp)
                .graphicsLayer {
                    scaleX = labelScale
                    scaleY = labelScale
                }
        )
    }
}

@Composable
private fun FixedCenterCameraTab(
    isSelected: Boolean,
    dockBackground: Color,
    cameraBackground: Color,
    cameraIconColor: Color,
    cameraOuterRingColor: Color,
    cameraActiveHaloColor: Color,
    activeLabelColor: Color,
    inactiveLabelColor: Color,
    largeFont: Boolean,
    animatorsEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val pressScale = remember { Animatable(1f) }
    val lensPulse = remember { Animatable(1f) }
    val flashPulse = remember { Animatable(if (isSelected) 1f else 0f) }

    LaunchedEffect(pressed, isSelected, animatorsEnabled) {
        if (!animatorsEnabled) {
            pressScale.snapTo(1f)
            lensPulse.snapTo(1f)
            flashPulse.snapTo(if (isSelected) 1f else 0f)
            return@LaunchedEffect
        }
        if (pressed) {
            coroutineScope {
                launch { pressScale.animateTo(0.90f, tween(90, easing = FastOutSlowInEasing)) }
                launch { lensPulse.animateTo(0.78f, tween(90)) }
            }
        } else {
            coroutineScope {
                launch {
                    pressScale.animateTo(
                        targetValue = 1f,
                        animationSpec = keyframes {
                            durationMillis = 250
                            1.07f at 100 using FastOutSlowInEasing
                            1.0f at 250
                        }
                    )
                }
                launch {
                    lensPulse.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
                launch {
                    flashPulse.animateTo(
                        targetValue = if (isSelected) 1f else 0f,
                        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                    )
                }
            }
        }
    }

    val ringBorderColor by animateColorAsState(
        targetValue = if (isSelected) cameraActiveHaloColor else cameraOuterRingColor,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 220 else 0),
        label = "cameraRingColor"
    )
    val ringBorderWidth by animateDpAsState(
        targetValue = if (isSelected) 3.dp else 2.dp,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 220 else 0),
        label = "cameraRingWidth"
    )
    val cameraLiftY by animateDpAsState(
        targetValue = if (isSelected) (-3).dp else 0.dp,
        animationSpec = if (animatorsEnabled) {
            spring(dampingRatio = 0.70f, stiffness = 280f)
        } else {
            tween(durationMillis = 0)
        },
        label = "cameraLiftY"
    )
    val outerGlowScale by animateFloatAsState(
        targetValue = when {
            !animatorsEnabled -> if (isSelected) 1.04f else 0f
            isSelected -> 1.12f
            pressed -> 0.96f
            else -> 0f
        },
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 320f),
        label = "cameraOuterGlow"
    )
    val labelColor by animateColorAsState(
        targetValue = if (isSelected) activeLabelColor else inactiveLabelColor,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 200 else 0),
        label = "cameraLabelColor"
    )

    Column(
        modifier = modifier
            .fillMaxHeight()
            .selectable(
                selected = isSelected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(bottom = 7.dp)
            .semantics {
                contentDescription = "Camera"
                selected = isSelected
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .offset(y = cameraLiftY),
            contentAlignment = Alignment.Center
        ) {
            if (outerGlowScale > 0.02f) {
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .graphicsLayer {
                            scaleX = outerGlowScale
                            scaleY = outerGlowScale
                            alpha = (outerGlowScale * 0.42f).coerceIn(0f, 0.45f)
                        }
                        .background(cameraActiveHaloColor, CircleShape)
                )
            }

            // Opaque dock collar prevents any underlying morphing bubble from touching Camera
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(dockBackground, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier
                        .size(52.dp)
                        .graphicsLayer {
                            scaleX = pressScale.value
                            scaleY = pressScale.value
                        },
                    shape = CircleShape,
                    color = cameraBackground,
                    border = BorderStroke(ringBorderWidth, ringBorderColor),
                    shadowElevation = 6.dp
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CameraLensIcon(
                            tint = cameraIconColor,
                            accentDotColor = cameraActiveHaloColor,
                            lensScale = lensPulse.value,
                            flashGlow = flashPulse.value
                        )
                    }
                }
            }
        }

        Text(
            text = "Camera",
            fontSize = 10.sp,
            lineHeight = 13.sp,
            letterSpacing = if (largeFont) (-0.25).sp else 0.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            color = labelColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

/**
 * 1. Home — Soft Rounded Cottage with Chimney & Arch Doorway.
 * Animation (400ms): Roof + chimney lift subtly while house walls spring-bounce and arch fills.
 */
@Composable
fun HomeModernIcon(
    tint: Color,
    isSelected: Boolean,
    animatorsEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(if (isSelected) 1f else 0f) }
    var wasSelected by remember { mutableStateOf(isSelected) }

    LaunchedEffect(isSelected, animatorsEnabled) {
        if (isSelected && !wasSelected && animatorsEnabled) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 400, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(if (isSelected) 1f else 0f)
        }
        wasSelected = isSelected
    }

    val p = progress.value
    val wave = if (isSelected && animatorsEnabled && p < 1f) kotlin.math.sin(p * Math.PI).toFloat() else 0f
    val wallSquashX = 1f + 0.09f * wave
    val wallSquashY = 1f - 0.08f * wave + (if (isSelected && animatorsEnabled) 0.06f * kotlin.math.sin(p * Math.PI * 2.0).toFloat() else 0f)
    val roofLiftFraction = 0.14f * wave
    val roofTiltDeg = -4.5f * kotlin.math.sin(p * Math.PI * 2.0).toFloat() * (1f - p)

    val wallsPath = remember { Path() }
    val roofPath = remember { Path() }
    val doorPath = remember { Path() }

    Canvas(modifier = modifier.size(26.dp)) {
        val w = size.width
        val h = size.height
        val strokeWidth = 2.2.dp.toPx()
        val roofLift = h * roofLiftFraction

        // Cozy cottage body with squash-and-stretch
        scale(scaleX = wallSquashX, scaleY = wallSquashY, pivot = Offset(w * 0.50f, h * 0.88f)) {
            wallsPath.reset()
            wallsPath.moveTo(w * 0.21f, h * 0.44f)
            wallsPath.lineTo(w * 0.21f, h * 0.78f)
            wallsPath.quadraticTo(w * 0.21f, h * 0.88f, w * 0.31f, h * 0.88f)
            wallsPath.lineTo(w * 0.69f, h * 0.88f)
            wallsPath.quadraticTo(w * 0.79f, h * 0.88f, w * 0.79f, h * 0.78f)
            wallsPath.lineTo(w * 0.79f, h * 0.44f)
            if (isSelected) {
                wallsPath.lineTo(w * 0.50f, h * 0.22f)
                wallsPath.close()
                drawPath(wallsPath, color = tint.copy(alpha = 0.20f))
                wallsPath.reset()
                wallsPath.moveTo(w * 0.21f, h * 0.44f)
                wallsPath.lineTo(w * 0.21f, h * 0.78f)
                wallsPath.quadraticTo(w * 0.21f, h * 0.88f, w * 0.31f, h * 0.88f)
                wallsPath.lineTo(w * 0.69f, h * 0.88f)
                wallsPath.quadraticTo(w * 0.79f, h * 0.88f, w * 0.79f, h * 0.78f)
                wallsPath.lineTo(w * 0.79f, h * 0.44f)
            }
            drawPath(
                path = wallsPath,
                color = tint,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // Rounded arch doorway
            doorPath.reset()
            doorPath.moveTo(w * 0.41f, h * 0.88f)
            doorPath.lineTo(w * 0.41f, h * 0.65f)
            doorPath.quadraticTo(w * 0.41f, h * 0.55f, w * 0.50f, h * 0.55f)
            doorPath.quadraticTo(w * 0.59f, h * 0.55f, w * 0.59f, h * 0.65f)
            doorPath.lineTo(w * 0.59f, h * 0.88f)
            if (isSelected) {
                doorPath.close()
                drawPath(doorPath, color = tint.copy(alpha = 0.82f))
            } else {
                drawPath(
                    path = doorPath,
                    color = tint,
                    style = Stroke(width = strokeWidth * 0.85f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }

        // Lifted soft roof + right-side chimney
        rotate(degrees = roofTiltDeg, pivot = Offset(w * 0.50f, h * 0.34f - roofLift)) {
            // Chimney accent
            drawRoundRect(
                color = tint,
                topLeft = Offset(w * 0.66f, h * 0.16f - roofLift),
                size = Size(w * 0.11f, h * 0.16f),
                cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
            )

            roofPath.reset()
            roofPath.moveTo(w * 0.11f, h * 0.48f - roofLift * 0.65f)
            roofPath.quadraticTo(w * 0.47f, h * 0.13f - roofLift, w * 0.50f, h * 0.14f - roofLift)
            roofPath.quadraticTo(w * 0.53f, h * 0.13f - roofLift, w * 0.89f, h * 0.48f - roofLift * 0.65f)
            drawPath(
                path = roofPath,
                color = tint,
                style = Stroke(width = strokeWidth * 1.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

/**
 * 2. Giao dịch — Wavy-Bottom Receipt / Expense Voucher.
 * Animation (420ms): Receipt gently tilts & springs while the 3 receipt entries cascade in.
 */
@Composable
fun ReceiptLedgerIcon(
    tint: Color,
    isSelected: Boolean,
    animatorsEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(1f) }
    var wasSelected by remember { mutableStateOf(isSelected) }

    LaunchedEffect(isSelected, animatorsEnabled) {
        if (isSelected && !wasSelected && animatorsEnabled) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 420, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(1f)
        }
        wasSelected = isSelected
    }

    val p = progress.value
    val wave = if (isSelected && animatorsEnabled && p < 1f) kotlin.math.sin(p * Math.PI).toFloat() else 0f
    val tiltDeg = -6.5f * kotlin.math.sin(p * Math.PI * 1.5).toFloat() * (1f - p)
    val receiptScale = 1f + 0.10f * wave
    val receiptPath = remember { Path() }

    Canvas(
        modifier = modifier
            .size(26.dp)
            .graphicsLayer {
                scaleX = receiptScale
                scaleY = receiptScale
                rotationZ = tiltDeg
            }
    ) {
        val w = size.width
        val h = size.height
        val strokeWidth = 2.1.dp.toPx()

        // Rounded top + scalloped receipt bottom edge
        receiptPath.reset()
        receiptPath.moveTo(w * 0.22f, h * 0.22f)
        receiptPath.quadraticTo(w * 0.22f, h * 0.12f, w * 0.32f, h * 0.12f)
        receiptPath.lineTo(w * 0.68f, h * 0.12f)
        receiptPath.quadraticTo(w * 0.78f, h * 0.12f, w * 0.78f, h * 0.22f)
        receiptPath.lineTo(w * 0.78f, h * 0.86f)
        // 3 scalloped teeth along receipt bottom
        receiptPath.lineTo(w * 0.69f, h * 0.79f)
        receiptPath.lineTo(w * 0.60f, h * 0.87f)
        receiptPath.lineTo(w * 0.50f, h * 0.79f)
        receiptPath.lineTo(w * 0.40f, h * 0.87f)
        receiptPath.lineTo(w * 0.31f, h * 0.79f)
        receiptPath.lineTo(w * 0.22f, h * 0.86f)
        receiptPath.close()

        if (isSelected) {
            drawPath(receiptPath, color = tint.copy(alpha = 0.18f))
        }
        drawPath(
            path = receiptPath,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Sequential receipt line entries (cascade slide & draw)
        val lineYs = listOf(h * 0.33f, h * 0.48f, h * 0.63f)
        val startOffsets = listOf(0.0f, 0.22f, 0.44f)
        val endXs = listOf(w * 0.67f, w * 0.60f, w * 0.67f)

        lineYs.forEachIndexed { idx, y ->
            val localP = if (isSelected && animatorsEnabled) {
                ((p - startOffsets[idx]) / (1f - startOffsets[idx])).coerceIn(0f, 1f)
            } else {
                1f
            }
            val startX = w * 0.33f + (1f - localP) * w * 0.08f
            val endX = startX + (endXs[idx] - w * 0.33f) * (0.25f + 0.75f * localP)
            drawLine(
                color = tint.copy(alpha = 0.35f + 0.65f * localP),
                start = Offset(startX, y),
                end = Offset(endX.coerceAtLeast(startX + 1f), y),
                strokeWidth = if (idx == 2) strokeWidth * 1.05f else strokeWidth * 0.88f,
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * 3. Camera — Soft Squircle Camera with Viewfinder Bump, Flash Indicator & Dual-Ring Lens.
 */
@Composable
fun CameraLensIcon(
    tint: Color,
    accentDotColor: Color,
    lensScale: Float,
    flashGlow: Float,
    modifier: Modifier = Modifier,
) {
    val bodyPath = remember { Path() }
    Canvas(modifier = modifier.size(26.dp)) {
        val w = size.width
        val h = size.height
        val strokeWidth = 2.1.dp.toPx()

        // Smooth camera silhouette with rounded viewfinder crest
        bodyPath.reset()
        bodyPath.moveTo(w * 0.16f, h * 0.31f)
        bodyPath.lineTo(w * 0.28f, h * 0.31f)
        bodyPath.quadraticTo(w * 0.33f, h * 0.31f, w * 0.36f, h * 0.22f)
        bodyPath.quadraticTo(w * 0.38f, h * 0.17f, w * 0.43f, h * 0.17f)
        bodyPath.lineTo(w * 0.57f, h * 0.17f)
        bodyPath.quadraticTo(w * 0.62f, h * 0.17f, w * 0.64f, h * 0.22f)
        bodyPath.quadraticTo(w * 0.67f, h * 0.31f, w * 0.72f, h * 0.31f)
        bodyPath.lineTo(w * 0.84f, h * 0.31f)
        bodyPath.quadraticTo(w * 0.93f, h * 0.31f, w * 0.93f, h * 0.41f)
        bodyPath.lineTo(w * 0.93f, h * 0.76f)
        bodyPath.quadraticTo(w * 0.93f, h * 0.86f, w * 0.83f, h * 0.86f)
        bodyPath.lineTo(w * 0.17f, h * 0.86f)
        bodyPath.quadraticTo(w * 0.07f, h * 0.86f, w * 0.07f, h * 0.76f)
        bodyPath.lineTo(w * 0.07f, h * 0.41f)
        bodyPath.quadraticTo(w * 0.07f, h * 0.31f, w * 0.16f, h * 0.31f)
        bodyPath.close()

        drawPath(
            path = bodyPath,
            color = tint.copy(alpha = 0.14f)
        )
        drawPath(
            path = bodyPath,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Flash indicator pill
        drawCircle(
            color = if (flashGlow > 0.3f) accentDotColor else tint,
            radius = w * (0.045f + 0.015f * flashGlow),
            center = Offset(w * 0.78f, h * 0.44f)
        )

        // Concentric shutter lens + animated iris
        val lensCenter = Offset(w * 0.50f, h * 0.59f)
        val outerR = w * 0.175f * lensScale
        drawCircle(
            color = tint,
            radius = outerR,
            center = lensCenter,
            style = Stroke(width = strokeWidth)
        )
        drawCircle(
            color = tint,
            radius = outerR * (0.42f + 0.12f * flashGlow),
            center = lensCenter
        )
    }
}

/**
 * 4. Thống kê — Soft Baseline + 3 Plump Pill Bars + Peak Sparkle Dot.
 * Animation (440ms): Bars grow sequentially from baseline with light overshoot.
 */
@Composable
fun BarsChartIcon(
    tint: Color,
    isSelected: Boolean,
    animatorsEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(1f) }
    var wasSelected by remember { mutableStateOf(isSelected) }

    LaunchedEffect(isSelected, animatorsEnabled) {
        if (isSelected && !wasSelected && animatorsEnabled) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 440, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(1f)
        }
        wasSelected = isSelected
    }

    val p = progress.value
    Canvas(modifier = modifier.size(26.dp)) {
        val w = size.width
        val h = size.height
        val strokeWidth = 2.0.dp.toPx()
        val baselineY = h * 0.85f
        val barWidth = 4.2.dp.toPx()
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

        // Soft rounded baseline
        drawLine(
            color = tint.copy(alpha = if (isSelected) 0.90f else 0.72f),
            start = Offset(w * 0.14f, baselineY),
            end = Offset(w * 0.86f, baselineY),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )

        val xCenters = listOf(w * 0.25f, w * 0.50f, w * 0.75f)
        val maxHeights = listOf(h * 0.34f, h * 0.60f, h * 0.46f)
        val startOffsets = listOf(0.0f, 0.16f, 0.32f)

        maxHeights.forEachIndexed { idx, targetH ->
            val local = if (isSelected && animatorsEnabled) {
                ((p - startOffsets[idx]) / (1f - startOffsets[idx])).coerceIn(0f, 1f)
            } else {
                1f
            }
            val overshoot = if (isSelected && animatorsEnabled && local < 1f) {
                0.15f * kotlin.math.sin(local * Math.PI).toFloat()
            } else {
                0f
            }
            val heightFactor = (0.18f + 0.82f * local + overshoot).coerceAtLeast(0.18f)
            val barH = targetH * heightFactor
            val barTop = baselineY - strokeWidth * 0.6f - barH

            if (isSelected) {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(xCenters[idx] - barWidth / 2f, barTop),
                    size = Size(barWidth, barH),
                    cornerRadius = corner
                )
            } else {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(xCenters[idx] - barWidth / 2f, barTop),
                    size = Size(barWidth, barH),
                    cornerRadius = corner,
                    style = Stroke(width = strokeWidth * 0.90f)
                )
            }
        }

        // Peak accent dot popping above center bar when active
        if (isSelected) {
            val dotP = ((p - 0.55f) / 0.45f).coerceIn(0f, 1f)
            if (dotP > 0.05f) {
                drawCircle(
                    color = tint,
                    radius = 1.9.dp.toPx() * dotP,
                    center = Offset(w * 0.50f, h * 0.14f)
                )
            }
        }
    }
}

/**
 * 5. Tài khoản — Playful Friendly Avatar (Closed Head + Soft Rounded Torso Capsule).
 * Animation (380ms): Head pops via spring curve while shoulders expand cleanly.
 */
@Composable
fun AccountAvatarIcon(
    tint: Color,
    isSelected: Boolean,
    animatorsEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(1f) }
    var wasSelected by remember { mutableStateOf(isSelected) }

    LaunchedEffect(isSelected, animatorsEnabled) {
        if (isSelected && !wasSelected && animatorsEnabled) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 380, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(1f)
        }
        wasSelected = isSelected
    }

    val p = progress.value
    val wave = if (isSelected && animatorsEnabled && p < 1f) kotlin.math.sin(p * Math.PI).toFloat() else 0f
    val headScale = if (isSelected && animatorsEnabled) (0.78f + 0.22f * p + 0.18f * wave) else 1f
    val headBounceY = (-2.6f) * wave
    val shoulderExpand = if (isSelected && animatorsEnabled) (0.82f + 0.18f * p + 0.06f * wave) else 1f
    val torsoPath = remember { Path() }

    Canvas(modifier = modifier.size(26.dp)) {
        val w = size.width
        val h = size.height
        val strokeWidth = 2.2.dp.toPx()

        // Head
        val headCenter = Offset(w * 0.50f, h * 0.30f + headBounceY.dp.toPx())
        val headR = w * 0.165f * headScale
        if (isSelected) {
            drawCircle(
                color = tint.copy(alpha = 0.22f),
                radius = headR,
                center = headCenter
            )
        }
        drawCircle(
            color = tint,
            radius = headR,
            center = headCenter,
            style = Stroke(width = strokeWidth)
        )

        // Closed soft dome shoulders capsule
        val halfSpan = w * 0.33f * shoulderExpand
        val left = w * 0.50f - halfSpan
        val right = w * 0.50f + halfSpan
        val topY = h * 0.56f
        val bottomY = h * 0.87f

        torsoPath.reset()
        torsoPath.moveTo(left + w * 0.05f, bottomY)
        torsoPath.quadraticTo(left, bottomY, left, bottomY - h * 0.08f)
        torsoPath.cubicTo(
            left, topY,
            right, topY,
            right, bottomY - h * 0.08f
        )
        torsoPath.quadraticTo(right, bottomY, right - w * 0.05f, bottomY)
        torsoPath.close()

        if (isSelected) {
            drawPath(torsoPath, color = tint.copy(alpha = 0.22f))
        }
        drawPath(
            path = torsoPath,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFFAF8F3, name = "NAV-ANIM-02 Light (Home)")
@Composable
private fun MoneyLensBottomBarLightPreview() {
    MoneyLensTheme(darkTheme = false) {
        Box(modifier = Modifier.padding(top = 12.dp)) {
            MoneyLensBottomBar(currentRoute = MoneyLensDestination.Home.route) {}
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFFAF8F3, name = "NAV-ANIM-02 Light (Transactions)")
@Composable
private fun MoneyLensBottomBarTransactionsPreview() {
    MoneyLensTheme(darkTheme = false) {
        Box(modifier = Modifier.padding(top = 12.dp)) {
            MoneyLensBottomBar(currentRoute = MoneyLensDestination.Transactions.route) {}
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF17191E, name = "NAV-ANIM-02 Dark (Profile)")
@Composable
private fun MoneyLensBottomBarDarkPreview() {
    MoneyLensTheme(darkTheme = true) {
        Box(modifier = Modifier.padding(top = 12.dp)) {
            MoneyLensBottomBar(currentRoute = MoneyLensDestination.Profile.route) {}
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF28292A, name = "NAV-ANIM-02 Icons Active/Inactive")
@Composable
private fun MoneyLensIconFamilyPreview() {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            HomeModernIcon(tint = Color(0xFF182028), isSelected = true, animatorsEnabled = false)
            ReceiptLedgerIcon(tint = Color(0xFF182028), isSelected = true, animatorsEnabled = false)
            CameraLensIcon(tint = Color(0xFF182028), accentDotColor = Color(0xFFD9AD91), lensScale = 1f, flashGlow = 1f)
            BarsChartIcon(tint = Color(0xFF182028), isSelected = true, animatorsEnabled = false)
            AccountAvatarIcon(tint = Color(0xFF182028), isSelected = true, animatorsEnabled = false)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            HomeModernIcon(tint = Color(0xFFBFC2C9), isSelected = false, animatorsEnabled = false)
            ReceiptLedgerIcon(tint = Color(0xFFBFC2C9), isSelected = false, animatorsEnabled = false)
            CameraLensIcon(tint = Color(0xFF182028), accentDotColor = Color(0xFFD9AD91), lensScale = 1f, flashGlow = 0f)
            BarsChartIcon(tint = Color(0xFFBFC2C9), isSelected = false, animatorsEnabled = false)
            AccountAvatarIcon(tint = Color(0xFFBFC2C9), isSelected = false, animatorsEnabled = false)
        }
    }
}
