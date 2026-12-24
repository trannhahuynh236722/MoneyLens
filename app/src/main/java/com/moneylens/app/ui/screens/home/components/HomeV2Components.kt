package com.moneylens.app.ui.screens.home.components

import com.moneylens.app.buddy.ui.BuddyTourStep
import com.moneylens.app.buddy.ui.buddyTourTarget

import com.moneylens.app.buddy.ui.buddyAvoid

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import com.moneylens.app.buddy.ui.BuddyProtectedText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.moneylens.app.R
import com.moneylens.app.data.FinanceCategory
import com.moneylens.app.data.money
import com.moneylens.app.ui.components.FigmaAsset
import com.moneylens.app.ui.components.MoneyLensCard
import com.moneylens.app.ui.components.MoneyLensTextButton
import com.moneylens.app.ui.screens.finance.categoryAsset
import com.moneylens.app.ui.screens.home.HomeCaptureItem
import com.moneylens.app.ui.screens.home.HomeDaySummary
import com.moneylens.app.ui.screens.home.HomeMonthlyOverviewUi
import com.moneylens.app.ui.screens.home.HomeOverviewRange
import com.moneylens.app.ui.screens.home.HomePeriodOption
import com.moneylens.app.ui.screens.home.HomeRecentTransactionUi
import com.moneylens.app.ui.screens.home.HomeSourceKind
import com.moneylens.app.ui.screens.home.HomeWeeklySnapshot
import com.moneylens.app.ui.screens.home.formatCompactChartAmount
import com.moneylens.app.ui.screens.home.formatDayCardCaptureBreakdown
import com.moneylens.app.ui.screens.home.formatOverviewCardTitle
import com.moneylens.app.ui.screens.home.formatOverviewPillLabel
import com.moneylens.app.ui.screens.home.formatRangePickerSummary
import com.moneylens.app.ui.screens.home.formatSignedMoney
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.theme.MoneyLensDesign
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.moneylens.app.ui.components.TabThumbnailCache

private val WEEK_DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM")

@Composable
fun rememberAreAnimatorsEnabled(): Boolean {
    return remember {
        runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
    }
}

@Composable
fun rememberIsScreenResumed(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return isResumed
}

@Composable
fun rememberAnimatedLongValue(
    targetValue: Long,
    enabled: Boolean,
    durationMillis: Int = 420
): Long {
    if (!enabled) return targetValue
    var displayed by remember { mutableLongStateOf(targetValue) }
    var previousTarget by remember { mutableLongStateOf(targetValue) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(targetValue) {
        if (targetValue == previousTarget) {
            displayed = targetValue
            return@LaunchedEffect
        }
        val startValue = displayed
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = durationMillis, easing = FastOutSlowInEasing)
        ) {
            displayed = if (value >= 1f) {
                targetValue
            } else {
                val delta = targetValue - startValue
                startValue + (delta.toDouble() * value).toLong()
            }
        }
        displayed = targetValue
        previousTarget = targetValue
    }
    return displayed
}

@Composable
fun HomeV2Header(
    displayName: String,
    notificationCount: Int,
    animatorsEnabled: Boolean,
    onOpenNotifications: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors

    Row(
        modifier = modifier.buddyAvoid()
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Xin chào,",
                color = colors.textSecondary,
                fontSize = 13.5.sp,
                lineHeight = 18.sp
            )
            Text(
                text = "$displayName!",
                color = colors.textPrimary,
                fontSize = 22.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(8.dp))

        Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                onClick = onOpenNotifications,
                shape = CircleShape,
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .size(44.dp)
                    .semantics {
                        contentDescription = if (notificationCount > 0) {
                            "Thông báo, có $notificationCount thông báo mới"
                        } else {
                            "Thông báo"
                        }
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Notifications,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = notificationCount > 0,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 5.dp, end = 5.dp),
                enter = if (animatorsEnabled) scaleIn(tween(180)) + fadeIn(tween(180)) else fadeIn(tween(0)),
                exit = if (animatorsEnabled) scaleOut(tween(140)) + fadeOut(tween(140)) else fadeOut(tween(0))
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(colors.expenseText)
                        .border(1.5.dp, colors.cardSurface, CircleShape)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeV2MonthlyOverviewCard(
    overview: HomeMonthlyOverviewUi,
    selectedRange: HomeOverviewRange,
    referenceDate: LocalDate,
    compact: Boolean,
    largeText: Boolean,
    animatorsEnabled: Boolean,
    onSelectRange: (HomeOverviewRange) -> Unit,
    onOpenBudget: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    var showDateRangePicker by rememberSaveable { mutableStateOf(false) }

    val cardBrush = Brush.verticalGradient(
        listOf(colors.heroSurfaceTop, colors.heroSurfaceBottom)
    )
    val cardBorderColor = if (colors.isDark) {
        Color(0xFF4A6278)
    } else {
        Color.White.copy(alpha = 0.20f)
    }

    val animatedExpense = rememberAnimatedLongValue(
        targetValue = if (overview.isAvailable) overview.expenseTotal else 0L,
        enabled = animatorsEnabled && overview.isAvailable
    )
    val animatedIncome = rememberAnimatedLongValue(
        targetValue = if (overview.isAvailable) overview.incomeTotal else 0L,
        enabled = animatorsEnabled && overview.isAvailable
    )

    val budget = overview.budget
    val targetProgress = if (budget.isSet && budget.isAvailable && !budget.isLoading) {
        budget.progressFraction.coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 500 else 0, easing = FastOutSlowInEasing),
        label = "budgetProgress"
    )

    Surface(
        onClick = onOpenBudget,
        modifier = modifier.buddyAvoid().fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, cardBorderColor),
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(cardBrush)
                .padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatOverviewCardTitle(overview.range),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.heroTextSecondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.width(8.dp))

                Surface(
                    onClick = { showDateRangePicker = true },
                    shape = RoundedCornerShape(16.dp),
                    color = colors.heroPillSurface,
                    modifier = Modifier.heightIn(min = 34.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = formatOverviewPillLabel(selectedRange, referenceDate),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.heroPillText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Chọn khoảng ngày báo cáo",
                            tint = colors.heroPillText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (showDateRangePicker) {
                HomeDateRangePickerDialog(
                    initialRange = selectedRange,
                    referenceDate = referenceDate,
                    onDismiss = { showDateRangePicker = false },
                    onApplyRange = { newRange ->
                        showDateRangePicker = false
                        onSelectRange(newRange)
                    }
                )
            }

            Text(
                text = when {
                    overview.isLoading && !overview.isAvailable -> "Đang tải..."
                    overview.isAvailable -> money(animatedExpense)
                    else -> "—"
                },
                fontSize = if (compact && largeText) 27.sp else 33.sp,
                lineHeight = if (compact && largeText) 35.sp else 41.sp,
                fontWeight = FontWeight.ExtraBold,
                color = colors.heroTextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp, bottom = 12.dp)
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (colors.isDark) Color.Black.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(if (colors.isDark) Color(0xFF233428) else Color(0xFFDCEBE0)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowDownward,
                                contentDescription = "Thu nhập",
                                tint = if (colors.isDark) Color(0xFFA8CCA1) else Color(0xFF2E603E),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Thu nhập",
                                fontSize = 11.5.sp,
                                color = colors.heroTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (overview.isAvailable) money(animatedIncome) else "—",
                                fontSize = 14.5.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.heroTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .padding(horizontal = 10.dp)
                            .width(1.dp)
                            .height(30.dp)
                            .background(Color.White.copy(alpha = 0.22f))
                    )

                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(if (colors.isDark) Color(0xFF3D2626) else Color(0xFFF7E1E3)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = "Chi tiêu",
                                tint = if (colors.isDark) Color(0xFFF0A69E) else Color(0xFF9C3D46),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Chi tiêu",
                                fontSize = 11.5.sp,
                                color = colors.heroTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (overview.isAvailable) money(animatedExpense) else "—",
                                fontSize = 14.5.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.heroTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(13.dp))

            val trackColor = colors.heroProgressTrack
            val fillColor = when {
                budget.isOverspent -> if (colors.isDark) Color(0xFFF0A69E) else Color(0xFFF6B8BD)
                else -> colors.heroProgressActive
            }

            if (budget.isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(99.dp)),
                    color = colors.heroProgressActive,
                    trackColor = trackColor
                )
            } else if (budget.isSet) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(trackColor)
                ) {
                    if (animatedProgress > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(animatedProgress)
                                .clip(RoundedCornerShape(99.dp))
                                .background(fillColor)
                        )
                    }
                }
            }

            Spacer(Modifier.height(if (budget.isSet || budget.isLoading) 10.dp else 2.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val budgetStatusText = when {
                    overview.hasOverflow -> "Không thể tính tổng chi tiêu"
                    budget.isLoading -> "Đang tải dữ liệu ngân sách..."
                    !budget.isAvailable -> budget.errorMessage ?: "Chưa đọc được ngân sách"
                    !budget.isSet -> "Chưa thiết lập ngân sách"
                    budget.isOverspent -> "Vượt ${budget.overspentAmount?.let(::money) ?: "—"} so với ngân sách"
                    else -> "Còn ${budget.remaining?.let(::money) ?: "—"} trong ngân sách"
                }
                Text(
                    text = budgetStatusText,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = if (budget.isOverspent || overview.hasOverflow) colors.heroWarningText else colors.heroTextSecondary,
                    fontWeight = if (budget.isOverspent) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(end = 8.dp)
                )

                Text(
                    text = "Xem ngân sách ›",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.heroTextPrimary
                )
            }

            if (overview.invalidDateCount > 0) {
                Text(
                    text = "${overview.invalidDateCount} giao dịch có ngày không hợp lệ chưa được tính.",
                    fontSize = 11.sp,
                    color = colors.heroWarningText,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            if (!overview.isLoading && overview.errorMessage != null && !budget.isOverspent) {
                Text(
                    text = overview.errorMessage,
                    fontSize = 11.sp,
                    color = colors.heroWarningText,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

sealed interface QuickActionTileModel {
    val label: String
    data class Category(val name: String, val iconKey: String, val colorIndex: Int) : QuickActionTileModel {
        override val label: String get() = name
    }
    data object ScanReceipt : QuickActionTileModel {
        override val label: String get() = "Quét hóa đơn"
    }
    data object AddManual : QuickActionTileModel {
        override val label: String get() = "Thêm"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeV2QuickActionsSection(
    quickCategories: List<String>,
    expenseCategories: List<FinanceCategory>,
    compact: Boolean,
    largeText: Boolean,
    animatorsEnabled: Boolean,
    onCustomize: () -> Unit,
    onQuickCategory: (String) -> Unit,
    onOpenCamera: () -> Unit,
    onAddTransaction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val categoryTiles = quickCategories.mapIndexed { idx, name ->
        val cat = expenseCategories.firstOrNull { it.name == name }
        val iconKey = cat?.icon ?: when (name) {
            "Ăn uống" -> "food"
            "Di chuyển" -> "car"
            "Mua sắm" -> "bag"
            "Giải trí" -> "game"
            "Nhà ở" -> "home"
            "Sức khỏe" -> "health"
            "Học tập" -> "study"
            else -> "other"
        }
        QuickActionTileModel.Category(
            name = name,
            iconKey = iconKey,
            colorIndex = cat?.color ?: idx
        )
    }
    val allTiles: List<QuickActionTileModel> = categoryTiles +
        QuickActionTileModel.ScanReceipt +
        QuickActionTileModel.AddManual

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Thêm nhanh",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            MoneyLensTextButton(
                onClick = onCustomize,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text(
                    text = "Tùy chỉnh",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primaryAccessible
                )
            }
        }

        val useWrappedGrid = largeText || compact || allTiles.size > 6
        if (useWrappedGrid) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                maxItemsInEachRow = if (largeText || compact) 3 else 4,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                allTiles.forEachIndexed { index, tile ->
                    QuickActionTile(
                        tile = tile,
                        index = index,
                        animatorsEnabled = animatorsEnabled,
                        modifier = Modifier
                            .widthIn(min = 84.dp, max = 108.dp)
                            .heightIn(min = 76.dp),
                        onClick = {
                            when (tile) {
                                is QuickActionTileModel.Category -> onQuickCategory(tile.name)
                                QuickActionTileModel.ScanReceipt -> onOpenCamera()
                                QuickActionTileModel.AddManual -> onAddTransaction()
                            }
                        }
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                allTiles.forEachIndexed { index, tile ->
                    QuickActionTile(
                        tile = tile,
                        index = index,
                        animatorsEnabled = animatorsEnabled,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 76.dp),
                        onClick = {
                            when (tile) {
                                is QuickActionTileModel.Category -> onQuickCategory(tile.name)
                                QuickActionTileModel.ScanReceipt -> onOpenCamera()
                                QuickActionTileModel.AddManual -> onAddTransaction()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    tile: QuickActionTileModel,
    index: Int,
    animatorsEnabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = MoneyLensDesign.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && animatorsEnabled) 0.96f else 1f,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 140 else 0),
        label = "quickActionScale"
    )

    val tileColor = when (tile) {
        is QuickActionTileModel.Category -> when (tile.iconKey.lowercase()) {
            "food", "restaurant" -> colors.quickColors[0] // Warm Apricot
            "car", "transport" -> colors.quickColors[1]   // Soft Blue
            "bag", "shopping" -> colors.quickColors[2]    // Soft Dusty Coral
            "game", "study" -> colors.quickColors[3]      // Soft Lavender
            else -> colors.quickColors[index % colors.quickColors.size]
        }
        QuickActionTileModel.ScanReceipt -> colors.quickColors[3] // Lavender/Blue accent
        QuickActionTileModel.AddManual -> colors.quickColors[4]   // Soft Sage
    }

    val highlightedModifier = when (tile) {
        QuickActionTileModel.ScanReceipt -> modifier.buddyTourTarget(BuddyTourStep.CAMERA)
        QuickActionTileModel.AddManual -> modifier.buddyTourTarget(BuddyTourStep.ADD)
        is QuickActionTileModel.Category -> modifier
    }
    Column(
        modifier = highlightedModifier.buddyAvoid()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(16.dp),
            color = tileColor,
            border = BorderStroke(1.dp, colors.border.copy(alpha = 0.7f))
        ) {
            Box(contentAlignment = Alignment.Center) {
                when (tile) {
                    is QuickActionTileModel.Category -> {
                        FigmaAsset(
                            file = categoryAsset(tile.iconKey),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    QuickActionTileModel.ScanReceipt -> {
                        Icon(
                            imageVector = Icons.Outlined.QrCodeScanner,
                            contentDescription = null,
                            tint = if (colors.isDark) colors.lavender else Color(0xFF6B5B95),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    QuickActionTileModel.AddManual -> {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = colors.incomeText,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
        Text(
            text = tile.label,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 5.dp)
        )
    }
}

@Composable
fun HomeV2WeeklyOverviewCard(
    snapshot: HomeWeeklySnapshot,
    selectedDate: LocalDate,
    compact: Boolean,
    animatorsEnabled: Boolean,
    onSelectDate: (LocalDate) -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenCaptureGallery: () -> Unit,
    onOpenDayDetail: (HomeDaySummary) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val selectedDaySummary = snapshot.days.firstOrNull { it.date == selectedDate }
        ?: snapshot.days.lastOrNull()
        ?: HomeDaySummary(
            date = selectedDate,
            dayShortLabel = "",
            dayDateLabel = selectedDate.format(WEEK_DATE_FORMATTER),
            expenseTotal = 0L,
            transactionCount = 0,
            captureCount = 0,
            productCaptureCount = 0,
            receiptCaptureCount = 0,
            captures = emptyList(),
            transactions = emptyList()
        )

    val animatedWeeklyExpense = rememberAnimatedLongValue(
        targetValue = if (snapshot.isAvailable) snapshot.weeklyExpenseTotal else 0L,
        enabled = animatorsEnabled && snapshot.isAvailable
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Chi tiêu trong tuần",
                        fontSize = if (compact) 16.sp else 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DateRange,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Từ ${snapshot.weekStart.format(WEEK_DATE_FORMATTER)} đến ${snapshot.weekEndInclusive.format(WEEK_DATE_FORMATTER)}",
                            fontSize = 12.5.sp,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                MoneyLensTextButton(
                    onClick = onOpenCalendar,
                    modifier = Modifier.buddyAvoid().heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text(
                        text = "Xem tháng ›",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primaryAccessible,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            snapshot.isLoading && !snapshot.isAvailable -> "Đang tải..."
                            snapshot.hasOverflow -> "Vượt giới hạn số"
                            !snapshot.isAvailable -> "—"
                            else -> money(animatedWeeklyExpense)
                        },
                        fontSize = if (compact) 23.sp else 26.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.activeAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PhotoCamera,
                            contentDescription = null,
                            tint = colors.primaryDustyBlue,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "${snapshot.weeklyCaptureCount} lần chụp  •  ${snapshot.weeklyTransactionCount} giao dịch",
                            fontSize = 12.sp,
                            color = colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(10.dp))

                WeeklyCapturePhotoStack(
                    captures = snapshot.captures,
                    totalCaptureCount = snapshot.weeklyCaptureCount,
                    animatorsEnabled = animatorsEnabled,
                    onClick = onOpenCaptureGallery
                )
            }

            if (snapshot.errorMessage != null && !snapshot.isLoading) {
                Text(
                    text = snapshot.errorMessage,
                    fontSize = 11.sp,
                    color = colors.expenseText,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            Spacer(Modifier.height(14.dp))

            val hasChartSpending = snapshot.isAvailable && snapshot.maxDailyExpense > 0L
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                snapshot.days.forEach { day ->
                    WeeklyBarColumn(
                        day = day,
                        maxExpense = snapshot.maxDailyExpense,
                        hasChartSpending = hasChartSpending,
                        isSelected = day.date == selectedDaySummary.date,
                        isAvailable = snapshot.isAvailable,
                        animatorsEnabled = animatorsEnabled,
                        onClick = { onSelectDate(day.date) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            AnimatedContent(
                targetState = selectedDaySummary,
                transitionSpec = {
                    if (animatorsEnabled) {
                        fadeIn(tween(220)) togetherWith fadeOut(tween(150))
                    } else {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    }
                },
                label = "selectedDayCard"
            ) { day ->
                SelectedDayDetailSubCard(
                    day = day,
                    onClick = { onOpenDayDetail(day) }
                )
            }
        }
    }
}

@Composable
private fun WeeklyCapturePhotoStack(
    captures: List<HomeCaptureItem>,
    totalCaptureCount: Int,
    animatorsEnabled: Boolean,
    onClick: () -> Unit
) {
    val colors = MoneyLensDesign.colors
    if (captures.isEmpty()) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(16.dp),
            color = colors.secondarySurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.buddyAvoid().size(width = 88.dp, height = 62.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.PhotoLibrary,
                    contentDescription = "Chưa có ảnh chụp trong tuần",
                    tint = colors.textMuted,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (totalCaptureCount > 0) "$totalCaptureCount lượt quét" else "Chưa có ảnh",
                    fontSize = 10.sp,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        return
    }

    val visibleCaptures = captures.take(3)
    val extraCount = (captures.size - 1).coerceAtLeast(0)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && animatorsEnabled) 0.96f else 1f,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 180 else 0),
        label = "stackScale"
    )

    Box(
        modifier = Modifier
            .buddyAvoid().size(width = 114.dp, height = 74.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .semantics {
                contentDescription = "Xem ${captures.size} ảnh đã chụp trong tuần"
            }
    ) {
        // Subtle sparkle burst lines at top-left matching reference design
        Canvas(
            modifier = Modifier
                .size(24.dp)
                .align(Alignment.TopStart)
        ) {
            val stroke = 2.dp.toPx()
            val c = colors.primaryDustyBlue
            drawLine(c, Offset(size.width * 0.2f, size.height * 0.65f), Offset(size.width * 0.05f, size.height * 0.45f), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(c, Offset(size.width * 0.52f, size.height * 0.35f), Offset(size.width * 0.42f, size.height * 0.1f), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(c, Offset(size.width * 0.85f, size.height * 0.25f), Offset(size.width * 0.9f, size.height * 0.02f), strokeWidth = stroke, cap = StrokeCap.Round)
        }

        // Back-to-front fanned photos so newest (index 0) sits on top-left
        val orderedForDrawing = visibleCaptures.reversed()
        orderedForDrawing.forEachIndexed { drawIdx, item ->
            val depthFromFront = (visibleCaptures.size - 1) - drawIdx
            val offsetX = (14 + depthFromFront * 16).dp
            val offsetY = (10 - depthFromFront * 3).dp
            val angle = when (depthFromFront) {
                0 -> -5f
                1 -> 4f
                else -> 10f
            }
            Surface(
                modifier = Modifier
                    .offset(x = offsetX, y = offsetY)
                    .size(56.dp)
                    .rotate(angle),
                shape = RoundedCornerShape(14.dp),
                color = colors.cardSurface,
                border = BorderStroke(2.dp, colors.cardSurface),
                shadowElevation = if (depthFromFront == 0) 4.dp else 1.dp
            ) {
                HomeThumbnailImage(
                    path = item.filePath,
                    isBroken = item.isFileMissingOrInvalid,
                    contentDescription = item.title,
                    modifier = Modifier.fillMaxSize(),
                    targetSizeDp = 56.dp
                )
            }
        }

        if (extraCount > 0) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 6.dp, bottom = 2.dp)
                    .size(30.dp),
                shape = CircleShape,
                color = if (colors.isDark) colors.activeAccent else colors.primaryAccessible,
                border = BorderStroke(2.dp, colors.cardSurface),
                shadowElevation = 3.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "+$extraCount",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (colors.isDark) colors.onPrimary else Color.White,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun WeeklyBarColumn(
    day: HomeDaySummary,
    maxExpense: Long,
    hasChartSpending: Boolean,
    isSelected: Boolean,
    isAvailable: Boolean,
    animatorsEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val targetFraction = if (isAvailable && maxExpense > 0L && day.expenseTotal > 0L) {
        (day.expenseTotal.toDouble() / maxExpense.toDouble()).toFloat().coerceIn(0.14f, 1f)
    } else {
        0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 400 else 0, easing = FastOutSlowInEasing),
        label = "barHeight"
    )

    val containerBg by animateColorAsState(
        targetValue = if (isSelected) {
            if (colors.isDark) Color(0xFF2C3441) else Color(0xFFEDF3F8)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = if (animatorsEnabled) 180 else 0),
        label = "dayContainerBg"
    )
    val barColor by animateColorAsState(
        targetValue = when {
            day.expenseTotal == 0L -> if (colors.isDark) Color(0xFF333C49) else Color(0xFFE3EAF1)
            isSelected -> if (colors.isDark) colors.activeAccent else colors.heroSurfaceTop
            else -> if (colors.isDark) Color(0xFF44566B) else Color(0xFFCBD8E6)
        },
        animationSpec = tween(durationMillis = if (animatorsEnabled) 180 else 0),
        label = "dayBarColor"
    )
    val labelColor by animateColorAsState(
        targetValue = if (isSelected) colors.activeAccent else colors.textSecondary,
        animationSpec = tween(durationMillis = if (animatorsEnabled) 180 else 0),
        label = "dayLabelColor"
    )

    val amountLabel = if (isAvailable && day.expenseTotal > 0L) {
        formatCompactChartAmount(day.expenseTotal)
    } else {
        ""
    }
    val semanticLabel = if (isAvailable) {
        "${day.dayShortLabel} ${day.dayDateLabel}: ${money(day.expenseTotal)}"
    } else {
        "${day.dayShortLabel} ${day.dayDateLabel}: Không khả dụng"
    }

    Column(
        modifier = modifier.buddyAvoid()
            .clip(RoundedCornerShape(14.dp))
            .background(containerBg)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp, horizontal = 2.dp)
            .semantics {
                contentDescription = semanticLabel
                selected = isSelected
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.height(if (hasChartSpending) 72.dp else 22.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom
            ) {
                if (amountLabel.isNotEmpty()) {
                    Text(
                        text = amountLabel,
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (isSelected) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
                val barHeightDp: Dp = if (animatedFraction > 0f) {
                    (52f * animatedFraction).dp.coerceAtLeast(6.dp)
                } else {
                    4.dp
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.74f)
                        .height(barHeightDp)
                        .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
                        .background(barColor)
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.border.copy(alpha = 0.6f))
        )

        Spacer(Modifier.height(6.dp))

        Text(
            text = day.dayShortLabel,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = labelColor,
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = day.dayDateLabel,
            fontSize = 10.sp,
            lineHeight = 13.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            color = labelColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun SelectedDayDetailSubCard(
    day: HomeDaySummary,
    onClick: () -> Unit
) {
    val colors = MoneyLensDesign.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = colors.secondarySurface,
        border = BorderStroke(1.dp, colors.border.copy(alpha = 0.7f)),
        modifier = Modifier.buddyAvoid().fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Ngày ${day.dayDateLabel}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Chi tiêu: ",
                        fontSize = 12.5.sp,
                        color = colors.textSecondary
                    )
                    Text(
                        text = money(day.expenseTotal),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.activeAccent
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (day.captures.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        day.captures.take(2).forEach { capture ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = colors.cardSurface,
                                border = BorderStroke(1.dp, colors.border),
                                modifier = Modifier.size(width = 52.dp, height = 40.dp)
                            ) {
                                HomeThumbnailImage(
                                    path = capture.filePath,
                                    isBroken = capture.isFileMissingOrInvalid,
                                    contentDescription = capture.title,
                                    modifier = Modifier.fillMaxSize(),
                                    targetSizeDp = 52.dp
                                )
                            }
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${day.captureCount} ảnh đã chụp",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        formatDayCardCaptureBreakdown(day)?.let { breakdown ->
                            Text(
                                text = breakdown,
                                fontSize = 11.5.sp,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (day.captureCount > 0) {
                    // Remote scan transactions without image URLs
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.cardSurface,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.PhotoCamera,
                                contentDescription = null,
                                tint = colors.primaryAccessible,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${day.captureCount} lượt quét đã ghi nhận",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        formatDayCardCaptureBreakdown(day)?.let { breakdown ->
                            Text(
                                text = breakdown,
                                fontSize = 11.5.sp,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (day.transactionCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.cardSurface,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.EditNote,
                                contentDescription = null,
                                tint = colors.primaryAccessible,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${day.transactionCount} giao dịch nhập thủ công",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Không có ảnh đính kèm",
                            fontSize = 11.5.sp,
                            color = colors.textSecondary
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.cardSurface,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ReceiptLong,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Không có giao dịch",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Chưa ghi nhận chi tiêu trong ngày này",
                            fontSize = 11.5.sp,
                            color = colors.textSecondary
                        )
                    }
                }

                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Xem chi tiết ngày",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun HomeV2RecentTransactionsSection(
    transactions: List<HomeRecentTransactionUi>,
    isLoading: Boolean,
    errorMessage: String?,
    onOpenTransactions: () -> Unit,
    onAddTransaction: () -> Unit,
    onTransactionClick: (HomeRecentTransactionUi) -> Unit,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Giao dịch gần đây",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            MoneyLensTextButton(
                onClick = onOpenTransactions,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) {
                Text(
                    text = "Xem tất cả ›",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primaryAccessible,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        when {
            isLoading -> {
                MoneyLensCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = colors.primaryDustyBlue
                        )
                        Text(
                            text = "Đang tải giao dịch gần đây...",
                            fontSize = 13.sp,
                            color = colors.textSecondary
                        )
                    }
                }
            }
            errorMessage != null -> {
                MoneyLensCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = errorMessage,
                        fontSize = 13.sp,
                        color = colors.expenseText
                    )
                    onRetry?.let { retry ->
                        MoneyLensTextButton(
                            onClick = retry,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Thử lại", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            transactions.isEmpty() -> {
                MoneyLensCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Chưa có giao dịch",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "Thêm khoản thu chi đầu tiên của bạn.",
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    MoneyLensTextButton(
                        onClick = onAddTransaction,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Thêm giao dịch", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            else -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.border)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        transactions.forEachIndexed { index, item ->
                            HomeV2RecentTransactionRow(
                                item = item,
                                onClick = { onTransactionClick(item) }
                            )
                            if (index < transactions.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    thickness = 0.75.dp,
                                    color = colors.border.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HomeV2RecentTransactionRow(
    item: HomeRecentTransactionUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val badgeColor = colors.quickColors[item.colorIndex.coerceIn(0, colors.quickColors.lastIndex)]
    val isIncome = item.type == TransactionTypeUi.INCOME

    Row(
        modifier = modifier.buddyAvoid()
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 66.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (item.hasPhotoAttachment) {
            Box(modifier = Modifier.size(width = 60.dp, height = 46.dp)) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(width = 50.dp, height = 40.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = colors.secondarySurface,
                    border = BorderStroke(1.dp, colors.border)
                ) {
                    HomeThumbnailImage(
                        path = item.imagePath,
                        isBroken = item.isImageBroken,
                        contentDescription = item.title,
                        modifier = Modifier.fillMaxSize(),
                        targetSizeDp = 50.dp
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(badgeColor)
                        .border(1.5.dp, colors.cardSurface, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    FigmaAsset(
                        file = categoryAsset(item.iconKey),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .size(width = 60.dp, height = 46.dp),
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
                        file = categoryAsset(item.iconKey),
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                fontSize = 14.5.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                val sourceIcon = when (item.sourceKind) {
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
                    append(item.sourceSubtitle)
                    if (item.relativeTimeLabel.isNotBlank()) {
                        append("  •  ")
                        append(item.relativeTimeLabel)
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
                text = formatSignedMoney(item.amount, item.type),
                fontSize = 14.5.sp,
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

sealed interface ThumbnailState {
    data object Loading : ThumbnailState
    data class Loaded(val bitmap: ImageBitmap) : ThumbnailState
    data object Failed : ThumbnailState
}

@Composable
fun HomeThumbnailImage(
    path: String?,
    isBroken: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    targetSizeDp: Dp = 64.dp
) {
    val colors = MoneyLensDesign.colors
    val targetPx = with(LocalDensity.current) { targetSizeDp.roundToPx().coerceAtLeast(32) }

    val state by produceState<ThumbnailState>(
        initialValue = if (isBroken || path.isNullOrBlank()) ThumbnailState.Failed else ThumbnailState.Loading,
        key1 = path,
        key2 = isBroken,
        key3 = targetPx
    ) {
        if (isBroken || path.isNullOrBlank()) {
            value = ThumbnailState.Failed
            return@produceState
        }
        value = ThumbnailState.Loading
        val bitmap = withContext(Dispatchers.IO) {
            TabThumbnailCache.load(path, targetPx, targetPx) {
                decodeSampledBitmap(path = path, reqWidth = targetPx, reqHeight = targetPx)
            }
        }
        value = if (bitmap != null) {
            ThumbnailState.Loaded(bitmap.asImageBitmap())
        } else {
            ThumbnailState.Failed
        }
    }

    Box(
        modifier = modifier.background(colors.secondarySurface),
        contentAlignment = Alignment.Center
    ) {
        when (val current = state) {
            ThumbnailState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.lightBlueSurface.copy(alpha = 0.55f))
                )
            }
            is ThumbnailState.Loaded -> {
                Image(
                    bitmap = current.bitmap,
                    contentDescription = contentDescription,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
            ThumbnailState.Failed -> {
                Icon(
                    imageVector = Icons.Outlined.BrokenImage,
                    contentDescription = "Không tải được ảnh",
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

private fun decodeSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
    return runCatching {
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(file.absolutePath, boundsOptions)
        if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) return null

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(boundsOptions, reqWidth, reqHeight)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
    }.getOrNull()
}

private fun calculateInSampleSize(
    options: BitmapFactory.Options,
    reqWidth: Int,
    reqHeight: Int
): Int {
    val height = options.outHeight
    val width = options.outWidth
    var inSampleSize = 1
    if (height > reqHeight || width > reqWidth) {
        val halfHeight = height / 2
        val halfWidth = width / 2
        while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
            inSampleSize *= 2
        }
    }
    return inSampleSize.coerceAtLeast(1)
}

@Composable
fun HomeDateRangePickerDialog(
    initialRange: HomeOverviewRange,
    referenceDate: LocalDate,
    onDismiss: () -> Unit,
    onApplyRange: (HomeOverviewRange) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            HomeDateRangePickerContent(
                initialRange = initialRange,
                referenceDate = referenceDate,
                onDismiss = onDismiss,
                onApplyRange = onApplyRange,
                modifier = Modifier.widthIn(max = 400.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeDateRangePickerContent(
    initialRange: HomeOverviewRange,
    referenceDate: LocalDate,
    onDismiss: () -> Unit,
    onApplyRange: (HomeOverviewRange) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val initialKey = remember(initialRange) {
        "${initialRange.start}_${initialRange.endInclusive}"
    }
    var draftStartIso by rememberSaveable(initialKey) { mutableStateOf(initialRange.start.toString()) }
    var draftEndIso by rememberSaveable(initialKey) { mutableStateOf<String?>(initialRange.endInclusive.toString()) }
    var displayedMonthStr by rememberSaveable(initialKey) {
        mutableStateOf(
            (initialRange.fullMonthOrNull ?: YearMonth.from(initialRange.endInclusive)).toString()
        )
    }
    val draftStart = remember(draftStartIso) { LocalDate.parse(draftStartIso) }
    val draftEnd = remember(draftEndIso) { draftEndIso?.let(LocalDate::parse) }
    val displayedMonth = remember(displayedMonthStr) { YearMonth.parse(displayedMonthStr) }
    var monthDropdownExpanded by remember { mutableStateOf(false) }

    val quickMonths = remember(referenceDate, displayedMonth) {
        val base = YearMonth.from(referenceDate)
        buildSet {
            for (offset in 1 downTo -12) {
                add(base.plusMonths(offset.toLong()))
            }
            add(displayedMonth)
        }.sortedDescending()
    }

    val effectiveStart = draftStart
    val effectiveEnd = draftEnd ?: draftStart
    val bandColor = if (colors.isDark) Color(0xFF2D3A49) else colors.lightBlueSurface
    val endpointColor = if (colors.isDark) colors.activeAccent else colors.primaryDustyBlue
    val onEndpointColor = colors.onPrimary

    Column(
        modifier = modifier.buddyAvoid().fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Top Card: Selected date range display (pinned so always visible on small/large-font screens)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = colors.cardSurface,
            border = BorderStroke(1.dp, colors.border),
            shadowElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = "Khoảng ngày đã chọn",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textSecondary
                )
                Spacer(Modifier.height(6.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = colors.inputSurface,
                    border = BorderStroke(1.dp, colors.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatRangePickerSummary(draftStart, draftEnd),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Outlined.DateRange,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Bottom Card: Month navigator + calendar grid + quick presets + actions
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
            shape = RoundedCornerShape(24.dp),
            color = colors.cardSurface,
            border = BorderStroke(1.dp, colors.border),
            shadowElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                // Header: Month/year dropdown + < | > segmented pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { monthDropdownExpanded = true }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Tháng ${displayedMonth.monthValue}, ${displayedMonth.year}",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Chọn nhanh tháng",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = monthDropdownExpanded,
                            onDismissRequest = { monthDropdownExpanded = false }
                        ) {
                            quickMonths.forEach { ym ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Tháng ${ym.monthValue}, ${ym.year}",
                                            fontWeight = if (ym == displayedMonth) FontWeight.Bold else FontWeight.Normal,
                                            color = if (ym == displayedMonth) colors.primaryAccessible else colors.textPrimary
                                        )
                                    },
                                    onClick = {
                                        monthDropdownExpanded = false
                                        displayedMonthStr = ym.toString()
                                    }
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = if (colors.isDark) colors.secondarySurface else colors.cardSurface,
                        border = BorderStroke(1.dp, colors.border)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(width = 40.dp, height = 34.dp)
                                    .clip(RoundedCornerShape(topStart = 99.dp, bottomStart = 99.dp))
                                    .clickable(role = Role.Button) {
                                        displayedMonthStr = displayedMonth.minusMonths(1).toString()
                                    }
                                    .semantics { contentDescription = "Lùi 1 tháng" },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ChevronLeft,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(18.dp)
                                    .background(colors.border)
                            )
                            Box(
                                modifier = Modifier
                                    .size(width = 40.dp, height = 34.dp)
                                    .clip(RoundedCornerShape(topEnd = 99.dp, bottomEnd = 99.dp))
                                    .clickable(role = Role.Button) {
                                        displayedMonthStr = displayedMonth.plusMonths(1).toString()
                                    }
                                    .semantics { contentDescription = "Tiến 1 tháng" },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Weekday header (ISO Monday-first matching Home Weekly chart)
                Row(modifier = Modifier.fillMaxWidth()) {
                    listOf("T2", "T3", "T4", "T5", "T6", "T7", "CN").forEach { dayName ->
                        Text(
                            text = dayName,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.textMuted,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Calendar grid
                val firstDayOffset = displayedMonth.atDay(1).dayOfWeek.value - 1
                val daysInMonth = displayedMonth.lengthOfMonth()
                val rowCount = (firstDayOffset + daysInMonth + 6) / 7

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    repeat(rowCount) { rowIndex ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            repeat(7) { colIndex ->
                                val dayNumber = rowIndex * 7 + colIndex - firstDayOffset + 1
                                if (dayNumber !in 1..daysInMonth) {
                                    Spacer(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    )
                                } else {
                                    val date = displayedMonth.atDay(dayNumber)
                                    val isStart = date == effectiveStart
                                    val isEnd = date == effectiveEnd
                                    val isSingle = isStart && isEnd
                                    val isInRange = date in effectiveStart..effectiveEnd
                                    val isToday = date == referenceDate
                                    val isEndpoint = isStart || isEnd

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .clickable(role = Role.Button) {
                                                if (draftEnd != null) {
                                                    draftStartIso = date.toString()
                                                    draftEndIso = null
                                                } else if (date < draftStart) {
                                                    draftEndIso = draftStart.toString()
                                                    draftStartIso = date.toString()
                                                } else {
                                                    draftEndIso = date.toString()
                                                }
                                            }
                                            .semantics {
                                                contentDescription = "Ngày ${date.dayOfMonth} tháng ${date.monthValue}"
                                                selected = isInRange
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        // Range connection band
                                        if (isInRange && !isSingle) {
                                            when {
                                                isStart -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth(0.5f)
                                                            .height(36.dp)
                                                            .align(Alignment.CenterEnd)
                                                            .background(bandColor)
                                                    )
                                                }
                                                isEnd -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth(0.5f)
                                                            .height(36.dp)
                                                            .align(Alignment.CenterStart)
                                                            .background(bandColor)
                                                    )
                                                }
                                                else -> {
                                                    val startRadius = if (colIndex == 0) 18.dp else 0.dp
                                                    val endRadius = if (colIndex == 6) 18.dp else 0.dp
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(36.dp)
                                                            .align(Alignment.Center)
                                                            .background(
                                                                color = bandColor,
                                                                shape = RoundedCornerShape(
                                                                    topStart = startRadius,
                                                                    bottomStart = startRadius,
                                                                    topEnd = endRadius,
                                                                    bottomEnd = endRadius
                                                                )
                                                            )
                                                    )
                                                }
                                            }
                                        }

                                        // Endpoint circle
                                        if (isEndpoint) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(endpointColor)
                                            )
                                        }

                                        Text(
                                            text = dayNumber.toString(),
                                            fontSize = 14.sp,
                                            fontWeight = if (isEndpoint || isToday) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isEndpoint) onEndpointColor else colors.textPrimary,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1
                                        )

                                        if (isToday) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomCenter)
                                                    .padding(bottom = 1.dp)
                                                    .size(4.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (isEndpoint) onEndpointColor.copy(alpha = 0.7f)
                                                        else colors.primaryAccessible
                                                    )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(thickness = 0.75.dp, color = colors.border.copy(alpha = 0.7f))
                Spacer(Modifier.height(12.dp))

                // Quick full-month shortcuts (keeps 1-tap month switching & test compatibility)
                val activeFullMonth = initialRange.fullMonthOrNull
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HomePeriodOption.entries.forEach { option ->
                        val optionMonth = option.resolveMonth(referenceDate)
                        val isOptionSelected = activeFullMonth == optionMonth &&
                            draftStart == optionMonth.atDay(1) &&
                            draftEnd == optionMonth.atEndOfMonth()
                        Surface(
                            onClick = {
                                onApplyRange(HomeOverviewRange.forMonth(optionMonth))
                            },
                            shape = RoundedCornerShape(99.dp),
                            color = if (isOptionSelected) {
                                if (colors.isDark) colors.secondarySurface else colors.lightBlueSurface
                            } else {
                                colors.inputSurface
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isOptionSelected) colors.interactiveBorder else colors.border
                            )
                        ) {
                            Text(
                                text = option.label,
                                fontSize = 12.sp,
                                fontWeight = if (isOptionSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isOptionSelected) colors.primaryAccessible else colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Bottom Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MoneyLensTextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 42.dp)
                    ) {
                        Text(
                            text = "Hủy",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textSecondary
                        )
                    }
                    Button(
                        onClick = {
                            onApplyRange(HomeOverviewRange(effectiveStart, effectiveEnd))
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = endpointColor,
                            contentColor = onEndpointColor
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        modifier = Modifier.heightIn(min = 42.dp)
                    ) {
                        Text(
                            text = "Áp dụng",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFE5E9EE)
@Composable
private fun HomeDateRangePickerLightPreview() {
    MoneyLensTheme(darkTheme = false) {
        Box(modifier = Modifier.padding(16.dp)) {
            HomeDateRangePickerContent(
                initialRange = HomeOverviewRange(
                    LocalDate.of(2026, 12, 3),
                    LocalDate.of(2026, 12, 8)
                ),
                referenceDate = LocalDate.of(2026, 12, 4),
                onDismiss = {},
                onApplyRange = {}
            )
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF12151A)
@Composable
private fun HomeDateRangePickerDarkPreview() {
    MoneyLensTheme(darkTheme = true) {
        Box(modifier = Modifier.padding(16.dp)) {
            HomeDateRangePickerContent(
                initialRange = HomeOverviewRange(
                    LocalDate.of(2026, 12, 3),
                    LocalDate.of(2026, 12, 8)
                ),
                referenceDate = LocalDate.of(2026, 12, 4),
                onDismiss = {},
                onApplyRange = {}
            )
        }
    }
}
