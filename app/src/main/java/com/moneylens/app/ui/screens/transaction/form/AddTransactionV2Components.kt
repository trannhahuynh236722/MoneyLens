package com.moneylens.app.ui.screens.transaction.form

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.R
import com.moneylens.app.ui.screens.home.components.rememberAreAnimatorsEnabled
import com.moneylens.app.ui.screens.home.components.rememberIsScreenResumed
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.theme.MoneyLensDesign
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class AddTransactionMethod {
    PRODUCT_SCAN,
    RECEIPT_SCAN,
    MANUAL
}

class VndAmountVisualTransformation(
    private val allowDecimal: Boolean
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val mappingResult = buildVndVisualMapping(raw, allowDecimal)
        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                val safe = offset.coerceIn(0, mappingResult.originalToTransformed.lastIndex)
                return mappingResult.originalToTransformed[safe]
            }

            override fun transformedToOriginal(offset: Int): Int {
                val safe = offset.coerceIn(0, mappingResult.transformedToOriginal.lastIndex)
                return mappingResult.transformedToOriginal[safe]
            }
        }
        return TransformedText(AnnotatedString(mappingResult.transformedText), offsetMapping)
    }
}

@Composable
fun AddTransactionV2Header(
    isEdit: Boolean,
    isRemoteMode: Boolean,
    isOnline: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .size(44.dp)
                    .testTag("add-tx-back")
                    .semantics { contentDescription = "Quay lại" }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isEdit) "Sửa giao dịch" else "Thêm giao dịch",
                    fontSize = 23.sp,
                    lineHeight = 29.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isRemoteMode) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Icon(
                            imageVector = if (isOnline) Icons.Outlined.Cloud else Icons.Outlined.CloudOff,
                            contentDescription = null,
                            tint = if (isOnline) colors.primaryAccessible else colors.apricot,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (isOnline) "Đồng bộ máy chủ" else "Ngoại tuyến · Hàng đợi đồng bộ",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Helper hint banner matching ADD TRANSACTION V2
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.cardSurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                    text = if (isEdit) {
                        "Kiểm tra lại thông tin trước khi lưu thay đổi nhé!"
                    } else {
                        "Chọn cách thêm phù hợp nhé!"
                    },
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
        }
    }
}

@Composable
fun AddTransactionMethodSelector(
    activeMethod: AddTransactionMethod,
    onSelectProductScan: () -> Unit,
    onSelectReceiptScan: () -> Unit,
    onSelectManual: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Phương thức thêm",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MethodCardItem(
                title = "Chụp sản phẩm",
                icon = Icons.Outlined.PhotoCamera,
                badgeColor = colors.quickColors[0],
                iconTint = if (colors.isDark) colors.apricot else Color(0xFFB56E3B),
                selected = activeMethod == AddTransactionMethod.PRODUCT_SCAN,
                testTag = "add-method-product",
                onClick = onSelectProductScan,
                modifier = Modifier.weight(1f)
            )
            MethodCardItem(
                title = "Quét hóa đơn",
                icon = Icons.AutoMirrored.Outlined.ReceiptLong,
                badgeColor = colors.quickColors[3],
                iconTint = if (colors.isDark) colors.lavender else Color(0xFF6B6194),
                selected = activeMethod == AddTransactionMethod.RECEIPT_SCAN,
                testTag = "add-method-receipt",
                onClick = onSelectReceiptScan,
                modifier = Modifier.weight(1f)
            )
            MethodCardItem(
                title = "Nhập thủ công",
                icon = Icons.Outlined.EditNote,
                badgeColor = colors.lightBlueSurface,
                iconTint = colors.primaryAccessible,
                selected = activeMethod == AddTransactionMethod.MANUAL,
                testTag = "add-method-manual",
                onClick = onSelectManual,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun MethodCardItem(
    title: String,
    icon: ImageVector,
    badgeColor: Color,
    iconTint: Color,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "method_card_scale"
    )
    val containerColor by animateColorAsState(
        targetValue = if (selected) colors.lightBlueSurface else colors.cardSurface,
        animationSpec = tween(200),
        label = "method_card_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.interactiveBorder else colors.border,
        animationSpec = tween(200),
        label = "method_card_border"
    )

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .heightIn(min = 86.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .testTag(testTag)
            .semantics { this.selected = selected }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (selected) colors.primaryDustyBlue.copy(alpha = 0.25f) else badgeColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) colors.primaryAccessible else iconTint,
                    modifier = Modifier.size(19.dp)
                )
            }
            Text(
                text = title,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (selected) colors.textPrimary else colors.textSecondary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun AddTransactionTypeSegmentedControl(
    selectedType: TransactionTypeUi,
    enabled: Boolean,
    onSelectType: (TransactionTypeUi) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val selectedIndex = if (selectedType == TransactionTypeUi.EXPENSE) 0 else 1

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.secondarySurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            val segmentWidth = (maxWidth - 4.dp) / 2f
            val indicatorOffset by animateDpAsState(
                targetValue = if (selectedIndex == 0) 0.dp else segmentWidth + 4.dp,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                label = "type_segment_offset"
            )

            // Sliding pill indicator
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(segmentWidth)
                    .height(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.cardSurface)
                    .border(1.dp, colors.border, RoundedCornerShape(14.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SegmentTabItem(
                    label = "Chi tiêu",
                    isSelected = selectedType == TransactionTypeUi.EXPENSE,
                    dotColor = colors.expenseText,
                    activeTextColor = colors.expenseText,
                    enabled = enabled,
                    testTag = "type-segment-expense",
                    onClick = { onSelectType(TransactionTypeUi.EXPENSE) },
                    modifier = Modifier.weight(1f)
                )
                SegmentTabItem(
                    label = "Thu nhập",
                    isSelected = selectedType == TransactionTypeUi.INCOME,
                    dotColor = colors.incomeText,
                    activeTextColor = colors.incomeText,
                    enabled = enabled,
                    testTag = "type-segment-income",
                    onClick = { onSelectType(TransactionTypeUi.INCOME) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SegmentTabItem(
    label: String,
    isSelected: Boolean,
    dotColor: Color,
    activeTextColor: Color,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val textColor by animateColorAsState(
        targetValue = if (isSelected) activeTextColor else colors.textSecondary,
        animationSpec = tween(200),
        label = "segment_text_color"
    )
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                enabled = enabled,
                role = Role.Tab,
                onClick = onClick
            )
            .testTag(testTag)
            .semantics { selected = isSelected },
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) dotColor else colors.textMuted.copy(alpha = 0.45f))
            )
            Text(
                text = label,
                fontSize = 13.5.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddTransactionAmountCard(
    amountValue: TextFieldValue,
    onAmountValueChange: (TextFieldValue) -> Unit,
    allowDecimal: Boolean,
    enabled: Boolean,
    isAmountFocused: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    onRequestFocusAndKeyboard: () -> Unit,
    onDoneIme: () -> Unit,
    suggestions: List<Long>,
    onSelectSuggestion: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val borderColor by animateColorAsState(
        targetValue = if (isAmountFocused) colors.interactiveBorder else colors.border,
        animationSpec = tween(180),
        label = "amount_border_color"
    )

    val displayPreview = remember(amountValue.text, allowDecimal) {
        if (amountValue.text.isEmpty()) "0"
        else buildVndVisualMapping(amountValue.text, allowDecimal).transformedText
    }
    val amountFontSize = when {
        displayPreview.length > 16 -> 22.sp
        displayPreview.length > 12 -> 26.sp
        else -> 32.sp
    }
    val visualTransformation = remember(allowDecimal) {
        VndAmountVisualTransformation(allowDecimal)
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Số tiền",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textSecondary
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.secondarySurface
                ) {
                    Text(
                        text = "VND",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primaryAccessible,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }

            // Prominent interactive numeric amount box — keyboard remains hidden until user taps here
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.inputSurface,
                border = BorderStroke(if (isAmountFocused) 1.75.dp else 1.25.dp, borderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 68.dp)
                    .testTag("amount-display")
                    .clickable(
                        enabled = enabled,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onRequestFocusAndKeyboard
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    BasicTextField(
                        value = amountValue,
                        onValueChange = onAmountValueChange,
                        enabled = enabled,
                        singleLine = true,
                        visualTransformation = visualTransformation,
                        textStyle = TextStyle(
                            fontSize = amountFontSize,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.textPrimary,
                            textAlign = TextAlign.Center
                        ),
                        cursorBrush = SolidColor(colors.primaryAccessible),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (allowDecimal) KeyboardType.Decimal else KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { onDoneIme() }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onFocusChanged { focusState ->
                                onFocusChanged(focusState.isFocused)
                            }
                            .testTag("amount-input")
                            .semantics {
                                contentDescription = "Số tiền $displayPreview đồng"
                            },
                        decorationBox = { innerTextField ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .widthIn(min = 24.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (amountValue.text.isEmpty()) {
                                        Text(
                                            text = "0",
                                            fontSize = amountFontSize,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = colors.textMuted.copy(alpha = 0.6f),
                                            maxLines = 1
                                        )
                                    }
                                    innerTextField()
                                }
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "đ",
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (amountValue.text.isEmpty()) {
                                        colors.textMuted.copy(alpha = 0.7f)
                                    } else {
                                        colors.primaryAccessible
                                    }
                                )
                            }
                        }
                    )
                }
            }

            // 4 Quick Amount Suggestion Chips (25.000đ, 50.000đ, 100.000đ, 200.000đ)
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("amount-suggestions"),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                suggestions.forEach { suggested ->
                    val rawSuggested = suggested.toString()
                    val isMatched = amountValue.text == rawSuggested
                    SuggestionAmountChip(
                        label = "${formatVnd(rawSuggested)}đ",
                        selected = isMatched,
                        enabled = enabled,
                        testTag = "amount-chip-$suggested",
                        onClick = { onSelectSuggestion(suggested) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionAmountChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val colors = MoneyLensDesign.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow),
        label = "chip_scale"
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) colors.lightBlueSurface else colors.secondarySurface,
        animationSpec = tween(180),
        label = "chip_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.interactiveBorder else colors.border,
        animationSpec = tween(180),
        label = "chip_border"
    )

    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .heightIn(min = 38.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .testTag(testTag)
            .semantics { this.selected = selected }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (selected) colors.primaryAccessible else colors.textPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
fun AddTransactionInfoCard(
    title: String,
    onTitleChange: (String) -> Unit,
    titleLabel: String,
    titlePlaceholder: String,
    categoryText: String,
    categoryLeading: (@Composable () -> Unit)?,
    onCategoryClick: () -> Unit,
    walletText: String,
    walletSubtext: String?,
    onWalletClick: () -> Unit,
    onTransferClick: (() -> Unit)?,
    dateText: String,
    onDateClick: () -> Unit,
    timeText: String?,
    onTimeClick: (() -> Unit)?,
    methodText: String,
    note: String,
    onNoteChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = colors.inputSurface,
        unfocusedContainerColor = colors.inputSurface,
        disabledContainerColor = colors.inputSurface.copy(alpha = 0.6f),
        focusedBorderColor = colors.interactiveBorder,
        unfocusedBorderColor = colors.border,
        focusedTextColor = colors.textPrimary,
        unfocusedTextColor = colors.textPrimary,
        focusedLabelColor = colors.primaryAccessible,
        unfocusedLabelColor = colors.textSecondary,
        cursorColor = colors.primaryAccessible
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Thông tin giao dịch",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textSecondary
            )

            OutlinedTextField(
                value = title,
                onValueChange = onTitleChange,
                label = { Text(titleLabel) },
                placeholder = { Text(titlePlaceholder) },
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                colors = fieldColors,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tx-title-input")
            )

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.inputSurface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    InfoSelectionRow(
                        label = "Danh mục",
                        value = categoryText,
                        subtext = null,
                        leadingBadge = categoryLeading ?: {
                            DefaultRowIconBadge(
                                icon = Icons.Outlined.Category,
                                bg = colors.lightBlueSurface,
                                tint = colors.primaryAccessible
                            )
                        },
                        enabled = enabled,
                        clickable = true,
                        testTag = "tx-category-row",
                        onClick = onCategoryClick
                    )
                    HorizontalDivider(
                        color = colors.border.copy(alpha = 0.65f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    InfoSelectionRow(
                        label = "Ví thanh toán",
                        value = walletText,
                        subtext = walletSubtext,
                        leadingBadge = {
                            DefaultRowIconBadge(
                                icon = Icons.Outlined.AccountBalanceWallet,
                                bg = colors.quickColors[1],
                                tint = colors.primaryAccessible
                            )
                        },
                        enabled = enabled,
                        clickable = true,
                        testTag = "tx-wallet-row",
                        onClick = onWalletClick
                    )
                    if (onTransferClick != null) {
                        HorizontalDivider(
                            color = colors.border.copy(alpha = 0.65f),
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = enabled, onClick = onTransferClick)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SwapHoriz,
                                    contentDescription = null,
                                    tint = colors.primaryAccessible,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Chuyển tiền giữa hai ví",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.primaryAccessible
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = colors.primaryAccessible,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    HorizontalDivider(
                        color = colors.border.copy(alpha = 0.65f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    InfoSelectionRow(
                        label = "Ngày",
                        value = dateText,
                        subtext = null,
                        leadingBadge = {
                            DefaultRowIconBadge(
                                icon = Icons.Outlined.CalendarToday,
                                bg = colors.quickColors[4],
                                tint = colors.incomeText
                            )
                        },
                        enabled = enabled,
                        clickable = true,
                        testTag = "tx-date-row",
                        onClick = onDateClick
                    )
                    if (timeText != null && onTimeClick != null) {
                        HorizontalDivider(
                            color = colors.border.copy(alpha = 0.65f),
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        InfoSelectionRow(
                            label = "Giờ",
                            value = timeText,
                            subtext = null,
                            leadingBadge = {
                                DefaultRowIconBadge(
                                    icon = Icons.Outlined.Schedule,
                                    bg = colors.quickColors[0],
                                    tint = colors.apricot
                                )
                            },
                            enabled = enabled,
                            clickable = true,
                            testTag = "tx-time-row",
                            onClick = onTimeClick
                        )
                    }
                    HorizontalDivider(
                        color = colors.border.copy(alpha = 0.65f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    InfoSelectionRow(
                        label = "Phương thức",
                        value = methodText,
                        subtext = null,
                        leadingBadge = {
                            DefaultRowIconBadge(
                                icon = Icons.Outlined.VerifiedUser,
                                bg = colors.secondarySurface,
                                tint = colors.textSecondary
                            )
                        },
                        enabled = false,
                        clickable = false,
                        testTag = "tx-method-row",
                        onClick = {}
                    )
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = onNoteChange,
                label = { Text("Ghi chú") },
                placeholder = { Text("Thêm ghi chú nếu cần...") },
                enabled = enabled,
                maxLines = 3,
                colors = fieldColors,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tx-note-input")
            )
        }
    }
}

@Composable
private fun DefaultRowIconBadge(
    icon: ImageVector,
    bg: Color,
    tint: Color
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun InfoSelectionRow(
    label: String,
    value: String,
    subtext: String?,
    leadingBadge: @Composable () -> Unit,
    enabled: Boolean,
    clickable: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val colors = MoneyLensDesign.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .then(
                if (clickable) {
                    Modifier.clickable(enabled = enabled, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        leadingBadge()
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 11.sp,
                color = colors.textSecondary
            )
            Text(
                text = value,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtext.isNullOrBlank()) {
                Text(
                    text = subtext,
                    fontSize = 10.5.sp,
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (clickable) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun AddTransactionAttachmentCard(
    isEdit: Boolean,
    originalHasImage: Boolean,
    isRemoteMode: Boolean,
    attachmentPath: String?,
    enabled: Boolean,
    onPickFromGallery: () -> Unit,
    onCaptureWithCamera: () -> Unit,
    onRemoveAttachment: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors

    val previewBitmap by produceState<ImageBitmap?>(initialValue = null, attachmentPath) {
        value = if (attachmentPath.isNullOrBlank()) {
            null
        } else {
            decodeAttachmentThumbnail(attachmentPath)
        }
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("tx-attachment-card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (originalHasImage) "Ảnh hóa đơn đã đính kèm" else "Ảnh đính kèm",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                if (originalHasImage || !attachmentPath.isNullOrBlank()) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = colors.incomeText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            when {
                isRemoteMode -> {
                    Text(
                        text = "Chế độ máy chủ hiện chưa hỗ trợ tải ảnh trực tiếp khi nhập thủ công. Bạn vẫn có thể dùng Quét hóa đơn để lưu ảnh hóa đơn cục bộ.",
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = colors.textSecondary
                    )
                }

                isEdit && originalHasImage -> {
                    if (previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap!!,
                            contentDescription = "Ảnh hóa đơn gốc",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(136.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                        )
                    }
                    Text(
                        text = "Ảnh hóa đơn gốc được giữ nguyên khi chỉnh sửa giao dịch.",
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = colors.textSecondary
                    )
                }

                else -> {
                    AnimatedVisibility(
                        visible = !attachmentPath.isNullOrBlank(),
                        enter = fadeIn(tween(180)) + expandVertically(),
                        exit = fadeOut(tween(150)) + shrinkVertically()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(148.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.inputSurface)
                                    .border(1.dp, colors.border, RoundedCornerShape(16.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (previewBitmap != null) {
                                    Image(
                                        bitmap = previewBitmap!!,
                                        contentDescription = "Ảnh đính kèm",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.BrokenImage,
                                            contentDescription = null,
                                            tint = colors.textMuted,
                                            modifier = Modifier.size(28.dp)
                                        )
                                        Text(
                                            text = "Không hiển thị được ảnh xem trước",
                                            fontSize = 11.sp,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = onRemoveAttachment,
                                    enabled = enabled,
                                    modifier = Modifier.testTag("tx-attachment-remove")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = null,
                                        tint = colors.expenseText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Gỡ ảnh",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.expenseText
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AttachmentActionButton(
                            label = "Thư viện",
                            icon = Icons.Outlined.PhotoLibrary,
                            enabled = enabled,
                            testTag = "tx-attach-gallery",
                            onClick = onPickFromGallery,
                            modifier = Modifier.weight(1f)
                        )
                        AttachmentActionButton(
                            label = "Camera",
                            icon = Icons.Outlined.PhotoCamera,
                            enabled = enabled,
                            testTag = "tx-attach-camera",
                            onClick = onCaptureWithCamera,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentActionButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, colors.border),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.secondarySurface,
            contentColor = colors.textPrimary
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.primaryAccessible,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun AddTransactionSaveButton(
    text: String,
    isSaving: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MoneyLensDesign.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "save_btn_scale"
    )

    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(27.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.primaryDustyBlue,
            contentColor = colors.onPrimary,
            disabledContainerColor = colors.primaryDustyBlue.copy(alpha = 0.42f),
            disabledContentColor = colors.onPrimary.copy(alpha = 0.65f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .testTag("tx-save-button")
    ) {
        if (isSaving) {
            CircularProgressIndicator(
                color = colors.onPrimary,
                strokeWidth = 2.2.dp,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Đang lưu…",
                fontWeight = FontWeight.Bold,
                fontSize = 15.5.sp
            )
        } else {
            Text(
                text = text,
                fontWeight = FontWeight.Bold,
                fontSize = 15.5.sp
            )
        }
    }
}

@Composable
fun AddTransactionSheetCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MoneyLensDesign.colors
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

suspend fun copyUriToDraftAttachment(
    context: Context,
    uri: Uri,
    draftId: Long
): String? = withContext(Dispatchers.IO) {
    runCatching {
        val dir = File(context.cacheDir, "draft_attachments").apply { if (!exists()) mkdirs() }
        val target = File(dir, "draft_${draftId}_${System.currentTimeMillis()}.jpg")
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(stream, null, bounds)
            bounds
        }
        val sampleSize = if (decoded != null && decoded.outWidth > 0 && decoded.outHeight > 0) {
            calculateSampleSize(decoded.outWidth, decoded.outHeight, 1440, 1440)
        } else 1
        val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeStream(stream, null, opts)
        }
        if (bitmap != null) {
            FileOutputStream(target).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            bitmap.recycle()
        } else {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            } ?: return@runCatching null
        }
        if (target.isFile && target.length() > 0L) target.absolutePath else null
    }.getOrNull()
}

suspend fun decodeAttachmentThumbnail(
    path: String,
    reqWidth: Int = 512,
    reqHeight: Int = 512
): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return@runCatching null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
        }
        BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
    }.getOrNull()
}

private fun calculateSampleSize(
    rawWidth: Int,
    rawHeight: Int,
    reqWidth: Int,
    reqHeight: Int
): Int {
    var sampleSize = 1
    if (rawHeight > reqHeight || rawWidth > reqWidth) {
        val halfH = rawHeight / 2
        val halfW = rawWidth / 2
        while (halfH / sampleSize >= reqHeight && halfW / sampleSize >= reqWidth) {
            sampleSize *= 2
        }
    }
    return sampleSize
}
