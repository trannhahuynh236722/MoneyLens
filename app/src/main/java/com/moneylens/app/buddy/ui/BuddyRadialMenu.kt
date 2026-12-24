package com.moneylens.app.buddy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.moneylens.app.buddy.BuddyQuickAction
import kotlin.math.roundToInt

@Composable
internal fun BuddyRadialMenu(
    anchor: Offset,
    buddySizePx: Float,
    actions: Map<BuddyQuickAction, () -> Unit>,
    dismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    BackHandler(onBack = dismiss)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tile = minOf(82.dp, minOf(maxWidth, maxHeight) / 3)
        val cluster = tile * 3
        val radius = with(density) { (cluster / 2).toPx() }
        val halfBuddy = buddySizePx / 2
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val center = radialCenter(anchor, halfBuddy, radius, width, height)
        Box(Modifier.offset {
            IntOffset((center.x - radius).roundToInt(), (center.y - radius).roundToInt())
        }.size(cluster).testTag("buddy-radial-menu")) {
            val entries = listOf(
                Triple(BuddyQuickAction.CHAT_AI, Icons.Default.Chat, Alignment.TopCenter),
                Triple(BuddyQuickAction.ADD_TRANSACTION, Icons.Default.Add, Alignment.CenterEnd),
                Triple(BuddyQuickAction.SCAN_RECEIPT, Icons.Default.DocumentScanner, Alignment.BottomCenter),
                Triple(BuddyQuickAction.SAVINGS_GOALS, Icons.Default.Savings, Alignment.CenterStart)
            )
            for ((action, icon, alignment) in entries) {
                val launch = actions[action]
                Surface(
                    onClick = { dismiss(); launch?.invoke() },
                    enabled = launch != null,
                    modifier = Modifier.align(alignment).size(tile).testTag("buddy-action-${action.name}"),
                    shape = CircleShape,
                    color = if (launch != null) colors.primaryContainer else colors.surfaceVariant,
                    contentColor = if (launch != null) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    tonalElevation = 3.dp
                ) {
                    Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(minOf(22.dp,tile/3)))
                        Text(action.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)

                    }
                }
            }
        }
    }
}

internal fun radialCenter(anchor: Offset, halfBuddy: Float, radius: Float, width: Float, height: Float): Offset {
    val reach = radius + halfBuddy
    val candidate = when {
        anchor.y - reach >= radius -> anchor - Offset(0f, reach)
        anchor.y + reach <= height - radius -> anchor + Offset(0f, reach)
        anchor.x - reach >= radius -> anchor - Offset(reach, 0f)
        anchor.x + reach <= width - radius -> anchor + Offset(reach, 0f)
        else -> Offset(width / 2, height / 2)
    }
    return Offset(candidate.x.coerceIn(radius, (width - radius).coerceAtLeast(radius)),
        candidate.y.coerceIn(radius, (height - radius).coerceAtLeast(radius)))
}
