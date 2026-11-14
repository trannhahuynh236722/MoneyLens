package com.moneylens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import com.moneylens.app.ui.theme.MoneyLensDimens
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.moneylens.app.navigation.MoneyLensDestination
import com.moneylens.app.ui.theme.MoneyLensDesign

private data class BottomNavItem(
    val destination: MoneyLensDestination,
    val label: String,
    val iconFile: String,
    val iconSize: DpSize
)

/**
 * Shared Bottom Navigation Bar used by all five top-level destinations:
 * Home, Giao dịch, Camera (floating circle), Thống kê, Tài khoản.
 *
 * Theme-aware and normalized across Light & Dark palettes:
 *   - All 4 regular tabs use consistent Figma SVG icons, pill highlight on active,
 *     and adaptive theme colors (primaryContainer, secondary, onSurfaceVariant).
 *   - Center Camera tab renders as a primary floating circle with camera glyph.
 *   - Selected state is clearly indicated by pill container, tinted icon, and bold label.
 */
@Composable
fun MoneyLensBottomBar(
    currentRoute: String?,
    onNavigate: (MoneyLensDestination) -> Unit
) {
    val activeColor = MaterialTheme.colorScheme.secondary
    val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant
    val pillBackground = MaterialTheme.colorScheme.primaryContainer.copy(
        alpha = if (MoneyLensDesign.colors.isDark) 0.65f else 0.55f
    )

    val leftItems = listOf(
        BottomNavItem(MoneyLensDestination.Home, "Home", "3c920.svg", DpSize(22.dp, 26.dp)),
        BottomNavItem(MoneyLensDestination.Transactions, "Giao dịch", "447b2.svg", DpSize(22.dp, 16.dp))
    )

    val rightItems = listOf(
        BottomNavItem(MoneyLensDestination.Analytics, "Thống kê", "b43ab.svg", DpSize(22.dp, 20.dp)),
        BottomNavItem(MoneyLensDestination.Profile, "Tài khoản", "52bde.svg", DpSize(22.dp, 22.dp))
    )

    val isCameraActive = currentRoute == MoneyLensDestination.Camera.route

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MoneyLensDesign.colors.navigation)
            .navigationBarsPadding()
            .heightIn(min = MoneyLensDimens.BottomNavigationHeight)
            .height(IntrinsicSize.Min)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // ── Left tabs: Home, Transactions ──
        leftItems.forEach { item ->
            NavTabItem(
                item = item,
                isSelected = currentRoute == item.destination.route,
                activeColor = activeColor,
                inactiveColor = inactiveColor,
                pillBackground = pillBackground,
                onClick = { onNavigate(item.destination) },
                modifier = Modifier.weight(1f)
            )
        }

        // ── Center: Camera floating circle ──
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .selectable(selected = isCameraActive, role = Role.Tab) { onNavigate(MoneyLensDestination.Camera) }
                .semantics {
                    contentDescription = "Camera"
                    selected = isCameraActive
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .background(
                        if (isCameraActive)
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                        else
                            MaterialTheme.colorScheme.primary,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                // Figma 67:125/126: lens centered horizontally, 1.5dp below body center.
                Box(Modifier.size(36.3.dp, 23.3.dp), contentAlignment = Alignment.Center) {
                    FigmaAsset("93c3f.svg", Modifier.fillMaxSize(), Color.White)
                    FigmaAsset("99688.svg", Modifier.offset(y = 1.5.dp).size(12.6.dp), Color.White)
                }
            }
            Text(
                "Camera",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                fontWeight = if (isCameraActive) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isCameraActive) activeColor else inactiveColor,
                modifier = Modifier.padding(top = 1.dp)
            )
        }

        // ── Right tabs: Analytics, Profile ──
        rightItems.forEach { item ->
            NavTabItem(
                item = item,
                isSelected = currentRoute == item.destination.route,
                activeColor = activeColor,
                inactiveColor = inactiveColor,
                pillBackground = pillBackground,
                onClick = { onNavigate(item.destination) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun NavTabItem(
    item: BottomNavItem,
    isSelected: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    pillBackground: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = if (isSelected) activeColor else inactiveColor

    Column(
        modifier = modifier
            .fillMaxHeight()
            .selectable(selected = isSelected, role = Role.Tab, onClick = onClick)
            .semantics {
                contentDescription = item.label
                selected = isSelected
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom
    ) {
        Box(
            modifier = Modifier
                .height(34.dp)
                .widthIn(min = 54.dp)
                .then(
                    if (isSelected)
                        Modifier.background(pillBackground, RoundedCornerShape(17.dp))
                    else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            FigmaAsset(
                item.iconFile,
                Modifier.size(item.iconSize.width, item.iconSize.height),
                tint
            )
        }
        Text(
            item.label,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = tint
        )
    }
}
