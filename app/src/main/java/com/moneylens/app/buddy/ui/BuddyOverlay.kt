package com.moneylens.app.buddy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.buddy.BuddyAnimationCatalog
import com.moneylens.app.buddy.BuddyEvent
import com.moneylens.app.buddy.BuddyFrameRepository
import com.moneylens.app.buddy.BuddyQuickAction
import com.moneylens.app.buddy.BuddyStateController
import kotlin.math.roundToInt

/**
 * Interactive Buddy overlay with:
 * - Gesture arbitration (tap vs long-press menu vs head pet vs body drag).
 * - Safe-area clamping respecting status bar, navigation bar, and IME insets.
 * - 4-action quick menu (Chat AI, Thêm giao dịch, Quét hóa đơn, Mục tiêu tiết kiệm) rendered as Compose UI.
 * - Accessibility custom actions and outside-tap / Back dismiss.
 */
@Composable
fun BuddyOverlay(
    catalog: BuddyAnimationCatalog,
    repository: BuddyFrameRepository,
    controller: BuddyStateController,
    onQuickAction: (BuddyQuickAction) -> Unit = {},
    buddySize: Dp = 104.dp,
    enableMenu: Boolean = true,
    enablePet: Boolean = true,
    applySystemBarInsets: Boolean = true,
    initialXFraction: Float = 1f,
    initialYFraction: Float = 1f,
    onPositionFractionChanged: ((Float, Float) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isVisible by remember(controller) {
        controller.state.map { it.isVisible }.distinctUntilChanged()
    }.collectAsState(initial = controller.state.value.isVisible)
    val isMenuOpen by remember(controller) {
        controller.state.map { it.isMenuOpen }.distinctUntilChanged()
    }.collectAsState(initial = controller.state.value.isMenuOpen)
    val reducedMotion by remember(controller) {
        controller.state.map { it.reducedMotion }.distinctUntilChanged()
    }.collectAsState(initial = controller.state.value.reducedMotion)
    if (!isVisible) return

    val density = LocalDensity.current
    val buddySizePx = with(density) { buddySize.toPx() }
    val statusTopPx = if (applySystemBarInsets) WindowInsets.statusBars.getTop(density).toFloat() else 0f
    val navBottomPx = if (applySystemBarInsets) WindowInsets.navigationBars.getBottom(density).toFloat() else 0f
    val imeBottomPx = WindowInsets.ime.getBottom(density).toFloat()
    val bottomInsetPx = maxOf(navBottomPx, imeBottomPx)

    var xFraction by remember(initialXFraction) {
        mutableFloatStateOf(initialXFraction.coerceIn(0f, 1f))
    }
    var yFraction by remember(initialYFraction) {
        mutableFloatStateOf(initialYFraction.coerceIn(0f, 1f))
    }
    var isDragging by remember { mutableStateOf(false) }
    var isPetting by remember { mutableStateOf(false) }

    if (enableMenu && isMenuOpen) {
        BackHandler {
            controller.dispatch(BuddyEvent.MenuClose)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val edgePadPx = with(density) { 12.dp.toPx() }
        val minX = edgePadPx
        val maxX = (maxWidthPx - buddySizePx - edgePadPx).coerceAtLeast(minX)
        val minY = statusTopPx + edgePadPx
        val maxY = (maxHeightPx - buddySizePx - bottomInsetPx - edgePadPx).coerceAtLeast(minY)

        val rangeX = (maxX - minX).coerceAtLeast(1f)
        val rangeY = (maxY - minY).coerceAtLeast(1f)
        val offsetX = (minX + rangeX * xFraction).coerceIn(minX, maxX)
        val offsetY = (minY + rangeY * yFraction).coerceIn(minY, maxY)

        // Outside tap scrim ONLY when menu is open (never consumes gestures outside hitbox otherwise)
        if (enableMenu && isMenuOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = {
                            controller.dispatch(BuddyEvent.MenuClose)
                        })
                    }
            )
        }

        val clampedX = offsetX.roundToInt()
        val clampedY = offsetY.roundToInt()
        val menuWidthPx = with(density) { 196.dp.toPx() }
        val menuHeightPx = with(density) { 210.dp.toPx() }

        // 4-action quick menu positioned near Buddy within safe bounds
        AnimatedVisibility(
            visible = enableMenu && isMenuOpen,
            enter = if (reducedMotion) fadeIn() else fadeIn() + scaleIn(initialScale = 0.88f),
            exit = if (reducedMotion) fadeOut() else fadeOut() + scaleOut(targetScale = 0.88f),
            modifier = Modifier
                .offset {
                    val menuOnLeft = clampedX > (maxWidthPx / 2f)
                    val menuX = if (menuOnLeft) {
                        (clampedX - menuWidthPx - 12f).coerceAtLeast(12f)
                    } else {
                        (clampedX + buddySizePx + 12f).coerceAtMost((maxWidthPx - menuWidthPx - 12f).coerceAtLeast(12f))
                    }.roundToInt()
                    val maxMenuY = (maxHeightPx - bottomInsetPx - menuHeightPx - 8f).coerceAtLeast(minY)
                    val menuY = (clampedY - menuHeightPx * 0.45f).coerceIn(minY, maxMenuY).roundToInt()
                    IntOffset(menuX, menuY)
                }
        ) {
            BuddyQuickMenu(
                onSelect = { action ->
                    controller.dispatch(BuddyEvent.MenuClose)
                    onQuickAction(action)
                }
            )
        }

        // Buddy Hitbox
        Box(
            modifier = Modifier
                .offset { IntOffset(clampedX, clampedY) }
                .size(buddySize)
                .semantics {
                    contentDescription = "MoneyLens Buddy"
                    customActions = listOf(
                        CustomAccessibilityAction("Mở menu Buddy") {
                            controller.dispatch(BuddyEvent.MenuOpen)
                            true
                        },
                        CustomAccessibilityAction("Vuốt ve Buddy") {
                            controller.dispatch(BuddyEvent.PetStart)
                            true
                        },
                        CustomAccessibilityAction("Chat AI") {
                            onQuickAction(BuddyQuickAction.CHAT_AI)
                            true
                        },
                        CustomAccessibilityAction("Thêm giao dịch") {
                            onQuickAction(BuddyQuickAction.ADD_TRANSACTION)
                            true
                        },
                        CustomAccessibilityAction("Quét hóa đơn") {
                            onQuickAction(BuddyQuickAction.SCAN_RECEIPT)
                            true
                        },
                        CustomAccessibilityAction("Mục tiêu tiết kiệm") {
                            onQuickAction(BuddyQuickAction.SAVINGS_GOALS)
                            true
                        }
                    )
                }
                .pointerInput(enableMenu, isMenuOpen) {
                    detectTapGestures(
                        onTap = {
                            if (!isDragging && !isPetting) {
                                if (enableMenu && isMenuOpen) {
                                    controller.dispatch(BuddyEvent.MenuClose)
                                } else {
                                    controller.dispatch(BuddyEvent.Tap)
                                }
                            }
                        },
                        onLongPress = {
                            if (enableMenu && !isDragging) {
                                controller.dispatch(BuddyEvent.MenuOpen)
                            }
                        }
                    )
                }
                .pointerInput(enablePet, rangeX, rangeY, minX, maxX, minY, maxY) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            // Upper 42% of hitbox is head pet zone only when pet is enabled; otherwise always drag
                            if (enablePet && startOffset.y < buddySizePx * 0.42f) {
                                isPetting = true
                                controller.dispatch(BuddyEvent.PetStart)
                            } else {
                                isDragging = true
                            }
                        },
                        onDragEnd = {
                            if (isPetting) {
                                isPetting = false
                                controller.dispatch(BuddyEvent.PetEnd)
                            }
                            if (isDragging) {
                                isDragging = false
                                onPositionFractionChanged?.invoke(xFraction, yFraction)
                            }
                        },
                        onDragCancel = {
                            if (isPetting) {
                                isPetting = false
                                controller.dispatch(BuddyEvent.PetEnd)
                            }
                            if (isDragging) {
                                isDragging = false
                                onPositionFractionChanged?.invoke(xFraction, yFraction)
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (isDragging) {
                                xFraction = ((xFraction * rangeX + dragAmount.x) / rangeX).coerceIn(0f, 1f)
                                yFraction = ((yFraction * rangeY + dragAmount.y) / rangeY).coerceIn(0f, 1f)
                            }
                        }
                    )
                }
        ) {
            BuddySpritePlayer(
                catalog = catalog,
                repository = repository,
                controller = controller,
                displaySize = buddySize
            )
        }
    }
}

@Composable
private fun BuddyQuickMenu(
    onSelect: (BuddyQuickAction) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            BuddyQuickAction.entries.forEach { action ->
                val icon = when (action) {
                    BuddyQuickAction.CHAT_AI -> Icons.Outlined.AutoAwesome
                    BuddyQuickAction.ADD_TRANSACTION -> Icons.Outlined.AddCircleOutline
                    BuddyQuickAction.SCAN_RECEIPT -> Icons.Outlined.DocumentScanner
                    BuddyQuickAction.SAVINGS_GOALS -> Icons.Outlined.Savings
                }
                Surface(
                    onClick = { onSelect(action) },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    interactionSource = remember { MutableInteractionSource() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = action.label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}
