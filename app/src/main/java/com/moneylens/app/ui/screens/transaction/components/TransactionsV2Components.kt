package com.moneylens.app.ui.screens.transaction.components

import com.moneylens.app.buddy.ui.buddyAvoid
import com.moneylens.app.buddy.ui.buddyHideWhenFocused

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import com.moneylens.app.buddy.ui.BuddyProtectedText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.R
import com.moneylens.app.data.money
import com.moneylens.app.ui.components.FigmaAsset
import com.moneylens.app.ui.components.MoneyLensTextButton
import com.moneylens.app.ui.screens.finance.categoryAsset
import com.moneylens.app.ui.screens.home.HomeSourceKind
import com.moneylens.app.ui.screens.home.components.HomeThumbnailImage
import com.moneylens.app.ui.screens.home.formatSignedMoney
import com.moneylens.app.ui.screens.transaction.TransactionCardUi
import com.moneylens.app.ui.screens.transaction.TransactionDayGroupUi
import com.moneylens.app.ui.screens.transaction.TransactionDisplayMode
import com.moneylens.app.ui.screens.transaction.TransactionPeriodFilter
import com.moneylens.app.ui.screens.transaction.TransactionSortOption
import com.moneylens.app.ui.screens.transaction.TransactionSourceFilter
import com.moneylens.app.ui.screens.transaction.TransactionTypeFilter
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionsSummaryUi
import com.moneylens.app.ui.theme.MoneyLensDesign
import java.time.YearMonth

@Composable
fun TransactionsV2Header(
    selectedMonth: YearMonth?,
    availableMonths: List<YearMonth>,
    summary: TransactionsSummaryUi,
    isLoggedIn: Boolean,
    useRemote: Boolean,
    hasActiveAdvancedFilters: Boolean,
    onSelectMonth: (YearMonth?) -> Unit,
    onOpenFilters: () -> Unit,
    onAddClick: () -> Unit,
    onOpenCamera: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    var monthMenuExpanded by remember { mutableStateOf(false) }

    Column(modifier = modifier.buddyAvoid().fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Giao dịch",
                    fontSize = 25.sp,
                    lineHeight = 31.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.textPrimary
                )
                if (useRemote) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Cloud,
                            contentDescription = null,
                            tint = colors.primaryAccessible,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Đồng bộ máy chủ",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.primaryAccessible
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(modifier = Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Surface(
                        onClick = onOpenFilters,
                        shape = CircleShape,
                        color = if (hasActiveAdvancedFilters) colors.lightBlueSurface else colors.cardSurface,
                        border = BorderStroke(1.dp, if (hasActiveAdvancedFilters) colors.interactiveBorder else colors.border),
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("transaction-filter-button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = "Bộ lọc nâng cao",
                                tint = if (hasActiveAdvancedFilters) colors.primaryAccessible else colors.textPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    if (hasActiveAdvancedFilters) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 4.dp, end = 4.dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(colors.apricot)
                                .border(1.5.dp, colors.cardSurface, CircleShape)
                        )
                    }
                }

                if (!isLoggedIn) {
                    Surface(
                        onClick = onOpenCamera,
                        shape = CircleShape,
                        color = colors.cardSurface,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.PhotoCamera,
                                contentDescription = "Camera",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }

                FilledIconButton(
                    onClick = onAddClick,
                    modifier = Modifier.size(40.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primaryDustyBlue,
                        contentColor = colors.onPrimary
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = if (isLoggedIn) "Thêm giao dịch máy chủ" else "Thêm giao dịch",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Month selector & photo/transaction counts
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box {
                Surface(
                    onClick = { monthMenuExpanded = true },
                    shape = RoundedCornerShape(14.dp),
                    color = colors.secondarySurface,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier
                        .heightIn(min = 34.dp)
                        .testTag("transaction-month-selector")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (selectedMonth != null) {
                                "Tháng ${selectedMonth.monthValue}, ${selectedMonth.year}"
                            } else {
                                "Tất cả thời gian"
                            },
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primaryAccessible
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Chọn tháng",
                            tint = colors.primaryAccessible,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                DropdownMenu(
                    expanded = monthMenuExpanded,
                    onDismissRequest = { monthMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Tất cả thời gian",
                                fontWeight = if (selectedMonth == null) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        onClick = {
                            onSelectMonth(null)
                            monthMenuExpanded = false
                        }
                    )
                    availableMonths.forEach { ym ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Tháng ${ym.monthValue}, ${ym.year}",
                                    fontWeight = if (selectedMonth == ym) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                onSelectMonth(ym)
                                monthMenuExpanded = false
                            }
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.PhotoCamera,
                    contentDescription = null,
                    tint = colors.primaryAccessible,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "${summary.filteredCaptureCount} ảnh  •  ${summary.filteredTransactionCount} giao dịch",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun TransactionsV2MonthlySummaryCard(
    summary: TransactionsSummaryUi,
    hasActiveFilters: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val cardBrush = if (colors.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF2A3442), Color(0xFF21262E)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFE9F1F7), Color(0xFFFFFFFF)))
    }

    Surface(
        modifier = modifier.fillMaxWidth().buddyAvoid(),
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(cardBrush)
                .padding(horizontal = 16.dp, vertical = 11.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tổng quan ${summary.scopeLabel}",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (hasActiveFilters) {
                            "Số tổng cả kỳ  •  Đang hiển thị ${summary.filteredTransactionCount}/${summary.monthlyTransactionCount}"
                        } else {
                            "${summary.monthlyCaptureCount} ảnh đã chụp  •  ${summary.monthlyTransactionCount} giao dịch"
                        },
                        fontSize = 11.5.sp,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(9.dp))
            HorizontalDivider(color = colors.border.copy(alpha = 0.7f))
            Spacer(Modifier.height(9.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Expense column
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(colors.expenseSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowUpward,
                            contentDescription = null,
                            tint = colors.expenseText,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tổng chi tiêu",
                            fontSize = 11.5.sp,
                            color = colors.textSecondary,
                            maxLines = 1
                        )
                        Text(
                            text = if (summary.monthlyHasOverflow) "—" else money(summary.monthlyExpenseTotal),
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.expenseText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .width(1.dp)
                        .height(32.dp)
                        .background(colors.border)
                )

                // Income column
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(colors.incomeSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowDownward,
                            contentDescription = null,
                            tint = colors.incomeText,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tổng thu nhập",
                            fontSize = 11.5.sp,
                            color = colors.textSecondary,
                            maxLines = 1
                        )
                        Text(
                            text = if (summary.monthlyHasOverflow) "—" else money(summary.monthlyIncomeTotal),
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.incomeText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TransactionsV2SearchBar(
    query: String,
    animatorsEnabled: Boolean,
    onQueryChange: (String) -> Unit,
    onSearchAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val borderColor by animateColorAsState(
        targetValue = if (isFocused) colors.interactiveBorder else colors.border,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 180 else 0),
        label = "searchFocusBorder"
    )

    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.buddyAvoid()
            .fillMaxWidth()
            .testTag("transaction-search").buddyHideWhenFocused(),
        singleLine = true,
        interactionSource = interactionSource,
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Tìm kiếm",
                tint = if (isFocused) colors.primaryAccessible else colors.textMuted
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Xóa tìm kiếm",
                        tint = colors.textSecondary
                    )
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearchAction() }),
        placeholder = {
            Text(
                text = "Tìm tên, cửa hàng, danh mục, ghi chú, số tiền...",
                fontSize = 13.sp,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors.cardSurface,
            unfocusedContainerColor = colors.cardSurface,
            focusedBorderColor = borderColor,
            unfocusedBorderColor = borderColor,
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary
        )
    )
}

@Composable
fun TransactionsV2ClassificationChips(
    sourceFilter: TransactionSourceFilter,
    typeFilter: TransactionTypeFilter,
    onResetAll: () -> Unit,
    onSelectSource: (TransactionSourceFilter) -> Unit,
    onSelectType: (TransactionTypeFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val allSelected = sourceFilter == TransactionSourceFilter.ALL && typeFilter == TransactionTypeFilter.ALL

    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = colors.cardSurface,
        labelColor = colors.textSecondary,
        iconColor = colors.textSecondary,
        selectedContainerColor = if (colors.isDark) colors.activeAccent else colors.heroSurfaceTop,
        selectedLabelColor = if (colors.isDark) colors.onPrimary else Color.White,
        selectedLeadingIconColor = if (colors.isDark) colors.onPrimary else Color.White
    )
    val chipBorder = FilterChipDefaults.filterChipBorder(
        enabled = true,
        selected = false,
        borderColor = colors.border,
        selectedBorderColor = Color.Transparent
    )

    LazyRow(
        modifier = modifier.buddyAvoid()
            .fillMaxWidth()
            .testTag("transaction-options"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "all") {
            FilterChip(
                modifier = Modifier.testTag("type-Mọi loại"),
                selected = allSelected,
                onClick = onResetAll,
                label = { Text("Tất cả", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                shape = RoundedCornerShape(14.dp),
                colors = chipColors,
                border = chipBorder
            )
        }
        item(key = "product") {
            val selected = sourceFilter == TransactionSourceFilter.PRODUCT
            FilterChip(
                modifier = Modifier.testTag("source-PRODUCT"),
                selected = selected,
                onClick = {
                    onSelectSource(if (selected) TransactionSourceFilter.ALL else TransactionSourceFilter.PRODUCT)
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.PhotoCamera,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                },
                label = { Text("Sản phẩm", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                shape = RoundedCornerShape(14.dp),
                colors = chipColors,
                border = chipBorder
            )
        }
        item(key = "receipt") {
            val selected = sourceFilter == TransactionSourceFilter.RECEIPT
            FilterChip(
                modifier = Modifier.testTag("source-RECEIPT"),
                selected = selected,
                onClick = {
                    onSelectSource(if (selected) TransactionSourceFilter.ALL else TransactionSourceFilter.RECEIPT)
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ReceiptLong,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                },
                label = { Text("Hóa đơn", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                shape = RoundedCornerShape(14.dp),
                colors = chipColors,
                border = chipBorder
            )
        }
        item(key = "expense") {
            val selected = typeFilter == TransactionTypeFilter.EXPENSE
            FilterChip(
                modifier = Modifier.testTag("type-Chi tiêu"),
                selected = selected,
                onClick = {
                    onSelectType(if (selected) TransactionTypeFilter.ALL else TransactionTypeFilter.EXPENSE)
                },
                label = { Text("Chi tiêu", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                shape = RoundedCornerShape(14.dp),
                colors = chipColors,
                border = chipBorder
            )
        }
        item(key = "income") {
            val selected = typeFilter == TransactionTypeFilter.INCOME
            FilterChip(
                modifier = Modifier.testTag("type-Thu nhập"),
                selected = selected,
                onClick = {
                    onSelectType(if (selected) TransactionTypeFilter.ALL else TransactionTypeFilter.INCOME)
                },
                label = { Text("Thu nhập", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                shape = RoundedCornerShape(14.dp),
                colors = chipColors,
                border = chipBorder
            )
        }
    }
}

@Composable
fun TransactionsV2ViewToggle(
    mode: TransactionDisplayMode,
    animatorsEnabled: Boolean,
    onModeChange: (TransactionDisplayMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    Surface(
        modifier = modifier.buddyAvoid()
            .fillMaxWidth()
            .height(40.dp),
        shape = RoundedCornerShape(14.dp),
        color = colors.secondarySurface,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TransactionDisplayMode.entries.forEach { option ->
                val isSelected = option == mode
                val bg by animateColorAsState(
                    targetValue = if (isSelected) colors.cardSurface else Color.Transparent,
                    animationSpec = tween(durationMillis = if (animatorsEnabled) 200 else 0),
                    label = "toggleBg"
                )
                val fg by animateColorAsState(
                    targetValue = if (isSelected) colors.primaryAccessible else colors.textSecondary,
                    animationSpec = tween(durationMillis = if (animatorsEnabled) 200 else 0),
                    label = "toggleFg"
                )
                val tag = if (option == TransactionDisplayMode.GALLERY) "view-mode-gallery" else "view-mode-list"
                val icon = if (option == TransactionDisplayMode.GALLERY) {
                    Icons.Outlined.GridView
                } else {
                    Icons.AutoMirrored.Outlined.ViewList
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag(tag)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bg)
                        .then(
                            if (isSelected) Modifier.border(0.75.dp, colors.border, RoundedCornerShape(12.dp))
                            else Modifier
                        )
                        .clickable(role = Role.RadioButton) { onModeChange(option) }
                        .semantics { selected = isSelected },
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = option.label,
                            fontSize = 12.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TransactionV2DayHeader(
    group: TransactionDayGroupUi,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    Row(
        modifier = modifier.buddyAvoid()
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = group.headerLabel,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )
            group.dateSubLabel?.let { sub ->
                Text(
                    text = sub,
                    fontSize = 12.sp,
                    color = colors.textMuted
                )
            }
        }

        if (group.filteredExpenseTotal > 0L) {
            Text(
                text = "-${money(group.filteredExpenseTotal)}",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.expenseText
            )
        } else if (group.filteredIncomeTotal > 0L) {
            Text(
                text = "+${money(group.filteredIncomeTotal)}",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.incomeText
            )
        }
    }
}

@Composable
fun TransactionPhotoGridCard(
    card: TransactionCardUi,
    animatorsEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val largeText = LocalDensity.current.fontScale > 1.2f
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && animatorsEnabled) 0.97f else 1f,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 130 else 0),
        label = "txCardScale"
    )
    val tileBg = colors.quickColors[card.colorIndex.coerceIn(0, colors.quickColors.lastIndex)]
    val isIncome = card.type == TransactionTypeUi.INCOME

    val (badgeBg, badgeText) = when (card.sourceKind) {
        HomeSourceKind.PRODUCT_PHOTO -> if (colors.isDark) {
            Color(0xFF3A3127) to Color(0xFFE8BE9E)
        } else {
            Color(0xFFFAF0E3) to Color(0xFF6E4424)
        }
        HomeSourceKind.RECEIPT -> if (colors.isDark) {
            Color(0xFF243444) to Color(0xFF9FB7CF)
        } else {
            Color(0xFFDCE6EF) to Color(0xFF354F66)
        }
        HomeSourceKind.MANUAL -> if (colors.isDark) {
            colors.secondarySurface to colors.textSecondary
        } else {
            colors.inputSurface to colors.textSecondary
        }
    }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier.buddyAvoid()
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = RoundedCornerShape(18.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Large rounded thumbnail or honest category/source fallback
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(98.dp)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(tileBg)
            ) {
                if (card.hasPhotoAttachment && !card.isImageBroken && card.imagePath != null) {
                    HomeThumbnailImage(
                        path = card.imagePath,
                        isBroken = false,
                        contentDescription = card.title,
                        modifier = Modifier.fillMaxSize(),
                        targetSizeDp = 140.dp
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        FigmaAsset(
                            file = categoryAsset(card.iconKey),
                            modifier = Modifier.size(34.dp)
                        )
                        if (card.isImageBroken) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.BrokenImage,
                                    contentDescription = "Không tải được ảnh",
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Ảnh không sẵn có",
                                    fontSize = 10.sp,
                                    color = colors.textMuted,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Source badge pill top-left
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = badgeBg.copy(alpha = 0.94f),
                    border = BorderStroke(0.75.dp, colors.cardSurface.copy(alpha = 0.65f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        val sourceIcon = when (card.sourceKind) {
                            HomeSourceKind.PRODUCT_PHOTO -> Icons.Outlined.PhotoCamera
                            HomeSourceKind.RECEIPT -> Icons.AutoMirrored.Outlined.ReceiptLong
                            HomeSourceKind.MANUAL -> Icons.Outlined.EditNote
                        }
                        Icon(
                            imageVector = sourceIcon,
                            contentDescription = null,
                            tint = badgeText,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = card.sourceKind.label,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeText,
                            maxLines = 1
                        )
                    }
                }

                // Category icon badge top-right
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(tileBg)
                        .border(1.5.dp, colors.cardSurface, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    FigmaAsset(
                        file = categoryAsset(card.iconKey),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 10.dp)
            ) {
                Text(
                    text = card.title,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = if (largeText) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )

                val metaText = buildString {
                    val detail = card.merchant?.takeIf { !it.equals(card.title, ignoreCase = true) }
                        ?: card.categoryName
                    append(detail)
                    if (card.timeLabel.isNotBlank()) {
                        append("  •  ")
                        append(card.timeLabel)
                    }
                }
                Text(
                    text = metaText,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatSignedMoney(card.amount, card.type),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (isIncome) colors.incomeText else colors.expenseText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun TransactionV2ListCard(
    card: TransactionCardUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val largeText = LocalDensity.current.fontScale > 1.2f
    val badgeColor = colors.quickColors[card.colorIndex.coerceIn(0, colors.quickColors.lastIndex)]
    val isIncome = card.type == TransactionTypeUi.INCOME

    Surface(
        onClick = onClick,
        modifier = modifier.buddyAvoid().fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 66.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (card.hasPhotoAttachment) {
                Box(modifier = Modifier.size(width = 58.dp, height = 46.dp)) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(width = 48.dp, height = 38.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = colors.secondarySurface,
                        border = BorderStroke(1.dp, colors.border)
                    ) {
                        HomeThumbnailImage(
                            path = card.imagePath,
                            isBroken = card.isImageBroken,
                            contentDescription = card.title,
                            modifier = Modifier.fillMaxSize(),
                            targetSizeDp = 48.dp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(badgeColor)
                            .border(1.5.dp, colors.cardSurface, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        FigmaAsset(
                            file = categoryAsset(card.iconKey),
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier.size(width = 58.dp, height = 46.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(badgeColor),
                        contentAlignment = Alignment.Center
                    ) {
                        FigmaAsset(
                            file = categoryAsset(card.iconKey),
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = card.title,
                    fontSize = 14.5.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = if (largeText) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val sourceIcon = when (card.sourceKind) {
                        HomeSourceKind.PRODUCT_PHOTO -> Icons.Outlined.PhotoCamera
                        HomeSourceKind.RECEIPT -> Icons.AutoMirrored.Outlined.ReceiptLong
                        HomeSourceKind.MANUAL -> Icons.Outlined.EditNote
                    }
                    Icon(
                        imageVector = sourceIcon,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    val subtitle = buildString {
                        append(card.sourceKind.label)
                        append("  •  ")
                        append(card.categoryName)
                        if (card.timeLabel.isNotBlank()) {
                            append("  •  ")
                            append(card.timeLabel)
                        }
                    }
                    Text(
                        text = subtitle,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = formatSignedMoney(card.amount, card.type),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isIncome) colors.incomeText else colors.expenseText,
                    maxLines = 1,
                    softWrap = false
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransactionsV2AdvancedFilterSheetContent(
    categoryOptions: List<String>,
    selectedCategory: String,
    selectedPeriod: TransactionPeriodFilter,
    selectedSort: TransactionSortOption,
    onSelectCategory: (String) -> Unit,
    onSelectPeriod: (TransactionPeriodFilter) -> Unit,
    onSelectSort: (TransactionSortOption) -> Unit,
    onResetFilters: () -> Unit,
    onDismiss: () -> Unit
) {
    com.moneylens.app.buddy.ui.BuddyHideWhileComposed()
    val colors = MoneyLensDesign.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Bộ lọc nâng cao",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )
            MoneyLensTextButton(
                onClick = onResetFilters,
                modifier = Modifier.testTag("filter-reset-button")
            ) {
                Text("Đặt lại", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.primaryAccessible)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Danh mục", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.textSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                (listOf("Tất cả") + categoryOptions).distinct().forEach { name ->
                    val isSelected = name == selectedCategory
                    FilterChip(
                        modifier = Modifier.testTag("filter-category-$name"),
                        selected = isSelected,
                        onClick = { onSelectCategory(name) },
                        label = { Text(name, fontSize = 12.sp) },
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Khoảng thời gian", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.textSecondary)
            FlowRow(
                modifier = Modifier.testTag("transaction-period"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TransactionPeriodFilter.entries.forEach { option ->
                    FilterChip(
                        selected = option == selectedPeriod,
                        onClick = { onSelectPeriod(option) },
                        label = { Text(option.label, fontSize = 12.sp) },
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sắp xếp theo", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.textSecondary)
            FlowRow(
                modifier = Modifier.testTag("transaction-sort"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TransactionSortOption.entries.forEach { option ->
                    FilterChip(
                        selected = option == selectedSort,
                        onClick = { onSelectSort(option) },
                        label = { Text(option.label, fontSize = 12.sp) },
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            }
        }

        Button(
            onClick = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("filter-apply-button"),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.primaryDustyBlue,
                contentColor = colors.onPrimary
            )
        ) {
            Text("Áp dụng", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun TransactionsV2EmptyOrErrorCard(
    title: String,
    subtitle: String,
    primaryActionLabel: String?,
    onPrimaryAction: (() -> Unit)?,
    modifier: Modifier = Modifier,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    showMascot: Boolean = true,
    iconType: String = "mascot"
) {
    val colors = MoneyLensDesign.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (iconType) {
                "auth" -> Icon(Icons.Default.Lock, contentDescription = null, tint = colors.primaryAccessible, modifier = Modifier.size(32.dp))
                "offline" -> Icon(Icons.Default.WifiOff, contentDescription = null, tint = colors.expenseText, modifier = Modifier.size(32.dp))
                "error" -> Icon(Icons.Default.Warning, contentDescription = null, tint = colors.expenseText, modifier = Modifier.size(32.dp))
                else -> if (showMascot) {
                    Icon(Icons.AutoMirrored.Outlined.ReceiptLong, contentDescription = null, tint = colors.primaryAccessible, modifier = Modifier.size(32.dp))
                }
            }

            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )

            if (primaryActionLabel != null && onPrimaryAction != null) {
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (secondaryActionLabel != null && onSecondaryAction != null) {
                        OutlinedButton(
                            onClick = onSecondaryAction,
                            modifier = Modifier.buddyAvoid(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(secondaryActionLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Button(
                        onClick = onPrimaryAction,
                        modifier = Modifier.buddyAvoid(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryDustyBlue,
                            contentColor = colors.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        if (iconType == "error" || iconType == "offline") {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(primaryActionLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
