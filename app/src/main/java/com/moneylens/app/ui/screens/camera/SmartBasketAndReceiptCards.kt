package com.moneylens.app.ui.screens.camera

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ShoppingBasket
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.smartsnap.BasketDraft
import com.moneylens.app.data.smartsnap.BasketItemDraft
import com.moneylens.app.data.smartsnap.ProductRecognitionEvidence
import com.moneylens.app.data.smartsnap.ReceiptDocument
import com.moneylens.app.data.smartsnap.ReceiptFieldProvenance
import com.moneylens.app.data.smartsnap.ReceiptLineItem
import com.moneylens.app.data.smartsnap.SmartReceiptResult
import com.moneylens.app.data.smartsnap.VatMode
import com.moneylens.app.ui.theme.MoneyLensDesign
import java.util.UUID

private val CreamCardBg = Color(0xFFFFF9F5)
private val PinkAccent = Color(0xFFE86F8A)
private val PinkSoftBg = Color(0xFFFDECEF)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartBasketReviewCard(
    basketDraft: BasketDraft?,
    previewBitmap: Bitmap?,
    selectedObjectId: String?,
    isScanningBasket: Boolean,
    onRunBasketScan: () -> Unit,
    onSelectDetection: (String) -> Unit,
    onUpdateBasket: (BasketDraft) -> Unit,
    onApplyBasketToTransaction: (BasketDraft) -> Unit
) {
    val colors = MoneyLensDesign.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = CreamCardBg,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = PinkSoftBg,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.ShoppingBasket,
                                contentDescription = null,
                                tint = PinkAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "Smart Basket · Giỏ hàng AI",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = if (basketDraft == null) "Quét nhiều sản phẩm cùng lúc trên máy"
                            else "${basketDraft.items.size} dòng · ${basketDraft.totalQuantity} sản phẩm",
                            fontSize = 11.5.sp,
                            color = colors.textSecondary
                        )
                    }
                }

                OutlinedButton(
                    onClick = onRunBasketScan,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isScanningBasket,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (isScanningBasket) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Đang quét", fontSize = 11.5.sp)
                    } else {
                        Text(
                            text = if (basketDraft == null) "Quét giỏ hàng" else "Quét lại",
                            maxLines = 1,
                            fontSize = 11.5.sp,
                            color = PinkAccent,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (previewBitmap != null && basketDraft != null && basketDraft.detections.isNotEmpty()) {
                val ratio = (previewBitmap.width.toFloat() / previewBitmap.height.coerceAtLeast(1)).coerceIn(0.75f, 1.75f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(ratio)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, PinkAccent.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                ) {
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = "Ảnh giỏ hàng với khung nhận diện",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        basketDraft.detections.forEach { det ->
                            val isSel = det.objectId == selectedObjectId || (selectedObjectId == null && det.isSelected)
                            val boxColor = if (isSel) PinkAccent else Color(0xFF2E8B57)
                            val l = det.boundingBox.left * size.width
                            val t = det.boundingBox.top * size.height
                            val w = (det.boundingBox.right - det.boundingBox.left) * size.width
                            val h = (det.boundingBox.bottom - det.boundingBox.top) * size.height
                            drawRect(
                                color = boxColor,
                                topLeft = Offset(l, t),
                                size = Size(w, h),
                                style = Stroke(width = if (isSel) 5f else 3f)
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    basketDraft.detections.forEachIndexed { idx, det ->
                        val active = det.objectId == selectedObjectId || (selectedObjectId == null && det.isSelected)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) PinkSoftBg else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.clickable { onSelectDetection(det.objectId) }
                        ) {
                            Text(
                                text = "Vùng #${idx + 1} (${(det.detectionScore * 100).toInt()}%)",
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) PinkAccent else colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            if (basketDraft != null) {
                if (basketDraft.items.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFFCEDCD).copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Không nhận diện được sản phẩm rõ ràng. Bạn có thể bấm '+ Thêm món' để nhập thủ công.",
                            fontSize = 12.sp,
                            color = Color(0xFF8A5400),
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        basketDraft.items.forEachIndexed { idx, item ->
                            val isHighlighted = item.itemId.endsWith("_${selectedObjectId}")
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.White,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isHighlighted) PinkAccent else Color(0xFFEDE2DF)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Món #${idx + 1} · ${item.evidence.sourceLabel}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = PinkAccent
                                        )
                                        IconButton(
                                            onClick = {
                                                val next = basketDraft.copy(
                                                    items = basketDraft.items.filterNot { it.itemId == item.itemId }
                                                ).recomputeState()
                                                onUpdateBasket(next)
                                            },
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = "Xóa món",
                                                tint = colors.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    OutlinedTextField(
                                        value = item.displayName,
                                        onValueChange = { newName ->
                                            val next = basketDraft.copy(
                                                items = basketDraft.items.map {
                                                    if (it.itemId == item.itemId) it.copy(displayName = newName, isUserEdited = true,
                                                        identityConfirmedByEdit = true)
                                                    else it
                                                }
                                            ).recomputeState()
                                            onUpdateBasket(next)
                                        },
                                        label = { Text("Tên sản phẩm", fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        // Quantity stepper
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .background(PinkSoftBg, RoundedCornerShape(12.dp))
                                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                        ) {
                                            IconButton(
                                                onClick = {
                                                    if (item.quantity > 1) {
                                                        val next = basketDraft.copy(
                                                            items = basketDraft.items.map {
                                                                if (it.itemId == item.itemId) it.copy(quantity = it.quantity - 1, isUserEdited = true)
                                                                else it
                                                            }
                                                        ).recomputeState()
                                                        onUpdateBasket(next)
                                                    }
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(Icons.Default.Remove, contentDescription = "Giảm SL", modifier = Modifier.size(15.dp))
                                            }
                                            Text(
                                                text = "x${item.quantity}",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp)
                                            )
                                            IconButton(
                                                onClick = {
                                                    val next = basketDraft.copy(
                                                        items = basketDraft.items.map {
                                                            if (it.itemId == item.itemId) it.copy(quantity = it.quantity + 1, isUserEdited = true)
                                                            else it
                                                        }
                                                    ).recomputeState()
                                                    onUpdateBasket(next)
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(Icons.Default.Add, contentDescription = "Tăng SL", modifier = Modifier.size(15.dp))
                                            }
                                        }

                                        OutlinedTextField(
                                            value = item.unitPriceVnd?.toString() ?: "",
                                            onValueChange = { raw ->
                                                val digits = raw.filter { it.isDigit() }
                                                val parsed = digits.toLongOrNull()?.takeIf { it > 0L }
                                                val next = basketDraft.copy(
                                                    items = basketDraft.items.map {
                                                        if (it.itemId == item.itemId) it.copy(
                                                            unitPriceVnd = parsed,
                                                            isUserEdited = true,
                                                            needsReview = parsed == null,
                                                            priceSource = parsed?.let {
                                                                com.moneylens.app.data.smartsnap.PriceObservationSource.USER_CONFIRMED
                                                            }
                                                        ) else it
                                                    }
                                                ).recomputeState()
                                                onUpdateBasket(next)
                                            },
                                            label = {
                                                Text(
                                                    text = if (item.unitPriceVnd == null) "Đơn giá (Chưa xác định)" else "Đơn giá (VND)",
                                                    fontSize = 11.sp
                                                )
                                            },
                                            placeholder = { Text("Chưa xác định", fontSize = 12.sp) },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Add manual item + totals
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            val manual = BasketItemDraft(
                                itemId = "manual_${UUID.randomUUID()}",
                                displayName = "Sản phẩm mới",
                                quantity = 1,
                                unitPriceVnd = null,
                                evidence = ProductRecognitionEvidence(sourceLabel = "Thủ công", confidence = 1f),
                                isUserEdited = true,
                                identityConfirmedByEdit = true,
                                needsReview = true
                            )
                            onUpdateBasket(basketDraft.copy(items = basketDraft.items + manual).recomputeState())
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Thêm món", fontSize = 12.sp)
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Tổng đã biết: ${BasketDraft.formatVndPlain(basketDraft.knownTotalVnd)} đ",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        if (basketDraft.unknownPriceCount > 0) {
                            Text(
                                text = "Còn ${basketDraft.unknownPriceCount} món: Chưa xác định",
                                fontSize = 11.sp,
                                color = Color(0xFF8A5400),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                if (basketDraft.items.isNotEmpty()) {
                    Button(
                        onClick = { onApplyBasketToTransaction(basketDraft) },
                        colors = ButtonDefaults.buttonColors(containerColor = PinkAccent),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (basketDraft.hasCompletePrices) {
                                "Áp dụng giỏ hàng (${BasketDraft.formatVndPlain(basketDraft.knownTotalVnd)} đ)"
                            } else {
                                "Áp dụng tóm tắt giỏ hàng (nhập thêm giá)"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SmartReceiptBreakdownCard(
    result: SmartReceiptResult,
    onReview: ((SmartReceiptResult) -> Unit)? = null
) {
    val colors = MoneyLensDesign.colors
    val recon = result.reconciliation
    val pending = result.uncertainLines.orEmpty()
    var editing by remember { mutableStateOf<ReceiptLineItem?>(null) }
    var editingPending by remember { mutableStateOf(false) }
    editing?.let { original ->
        var name by remember(original) { mutableStateOf(original.name) }
        var quantity by remember(original) {
            mutableStateOf((original.observedQuantity ?: original.quantity.toBigDecimal()).stripTrailingZeros().toPlainString())
        }
        var unitPrice by remember(original) { mutableStateOf(original.unitPriceVnd?.toString().orEmpty()) }
        var lineTotal by remember(original) { mutableStateOf(original.lineTotalVnd?.toString().orEmpty()) }
        var discount by remember(original) { mutableStateOf(original.discountVnd?.toString().orEmpty()) }
        val parsedQuantity = quantity.replace(',', '.').toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
        val parsedUnitPrice = unitPrice.toLongOrNull()?.takeIf { it >= 0L }
        val enteredLineTotal = lineTotal.toLongOrNull()?.takeIf { it >= 0L }
        val parsedDiscount = discount.toLongOrNull()?.takeIf { it >= 0L }
        val grossLineTotal = enteredLineTotal ?: if (parsedUnitPrice != null && parsedQuantity != null) {
            runCatching {
                parsedQuantity.multiply(parsedUnitPrice.toBigDecimal())
                    .setScale(0, java.math.RoundingMode.HALF_UP).longValueExact()
            }.getOrNull()
        } else null
        val validLine = grossLineTotal != null && (parsedDiscount ?: 0L) <= grossLineTotal
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Kiểm tra dòng hóa đơn") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(original.rawLine)
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên mặt hàng") })
                    OutlinedTextField(
                        value = quantity, onValueChange = { quantity = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }.take(12) },
                        label = { Text("Số lượng") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                    OutlinedTextField(
                        value = unitPrice, onValueChange = { unitPrice = it.filter(Char::isDigit).take(15) },
                        label = { Text("Đơn giá (₫)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = lineTotal, onValueChange = { lineTotal = it.filter(Char::isDigit).take(15) },
                        label = { Text("Thành tiền trước giảm giá (₫)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = discount, onValueChange = { discount = it.filter(Char::isDigit).take(15) },
                        label = { Text("Giảm giá dòng (₫)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    if (grossLineTotal != null && !validLine) Text("Giảm giá không được lớn hơn thành tiền.", color = colors.textSecondary)
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && parsedQuantity != null && validLine, onClick = {
                    val edited = original.copy(
                        name = name.trim(),
                        quantity = parsedQuantity!!.toInt().coerceAtLeast(1),
                        observedQuantity = parsedQuantity,
                        unitPriceVnd = parsedUnitPrice,
                        lineTotalVnd = grossLineTotal,
                        discountVnd = parsedDiscount,
                        provenance = ReceiptFieldProvenance.USER_CONFIRMED
                    )
                    val rows = if (editingPending) (result.lineItems + edited).sortedBy { it.lineIndex }
                        else result.lineItems.map { if (it.lineIndex == original.lineIndex) edited else it }
                    onReview?.invoke(result.withReviewedItems(rows, pending.filterNot { it.lineIndex == original.lineIndex }))
                    editing = null
                }) { Text("Lưu dòng") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Hủy") } }
        )
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = CreamCardBg,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Chi tiết & Đối soát hóa đơn",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                val provLabel = when (result.totalProvenance) {
                    ReceiptFieldProvenance.OBSERVED -> "Quan sát"
                    ReceiptFieldProvenance.DERIVED -> "Tính từ món"
                    ReceiptFieldProvenance.USER_CONFIRMED -> "Đã xác nhận"
                    ReceiptFieldProvenance.UNKNOWN -> "Chưa rõ"
                }
                Surface(shape = RoundedCornerShape(10.dp), color = PinkSoftBg) {
                    Text(
                        text = provLabel,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PinkAccent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (result.lineItems.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    result.lineItems.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = item.observedQuantity?.let {
                                    val unit = item.unit?.let { value -> " $value" }.orEmpty()
                                    "${item.name} (x${it.stripTrailingZeros().toPlainString()}$unit)"
                                } ?: item.name,
                                fontSize = 12.sp,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = item.netLineTotalVnd?.let { "${BasketDraft.formatVndPlain(it)} đ" } ?: "Chưa xác định",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                        }
                        if (recon.discrepancyVnd?.let { it > 0 } == true) {
                            Text("Kiểm tra với ảnh gốc", fontSize = 11.sp, color = colors.textSecondary)
                        }
                        if (onReview != null) {
                            Row {
                                TextButton(onClick = { editingPending = false; editing = item }) { Text("Sửa dòng") }
                                TextButton(onClick = {
                                    onReview(result.withReviewedItems(result.lineItems.filterNot { it.lineIndex == item.lineIndex }, pending))
                                }) { Text("Loại dòng") }
                            }
                        }
                    }
                }
            }
            for (candidate in pending) {
                Text("Cần xác minh · ${candidate.rawLine}", fontSize = 12.sp)
                Text(candidate.reason, fontSize = 11.sp, color = colors.textSecondary)
                if (onReview != null) {
                    Row {
                        TextButton(onClick = {
                            editingPending = true
                            editing = ReceiptLineItem(candidate.lineIndex, "", lineTotalVnd = candidate.amountVnd,
                                rawLine = candidate.rawLine, observedQuantity = null)
                        }) { Text("Sửa dòng") }
                        TextButton(onClick = {
                            onReview(result.withReviewedItems(result.lineItems, pending.filterNot { it.lineIndex == candidate.lineIndex }))
                        }) { Text("Loại dòng") }
                    }
                }
            }
            if (result.documentClass == ReceiptDocument.INCOMPLETE) {
                Text("Hóa đơn chưa đầy đủ. Kiểm tra các trường còn thiếu trên ảnh gốc.")
            }
            Text("Tổng in: " + (recon.printedTotalVnd?.let { "${BasketDraft.formatVndPlain(it)} đ" } ?: "Chưa rõ"))
            Text("Tổng chi tiết: ${BasketDraft.formatVndPlain(recon.itemsSumVnd)} đ")
            if (pending.isNotEmpty()) Text("Dòng chưa xác minh: ${BasketDraft.formatVndPlain(result.uncertainSumVnd)} đ")
            result.taxVnd?.let { Text("VAT: ${BasketDraft.formatVndPlain(it)} đ") }
            result.confirmedAmountVnd?.let { Text("Số tiền đã xác nhận: ${BasketDraft.formatVndPlain(it)} đ") }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val vatTag = when (result.vatMode) {
                    VatMode.INCLUSIVE -> "VAT: Đã gồm"
                    VatMode.EXCLUSIVE -> "VAT: Cộng thêm"
                    else -> "VAT: Không rõ"
                }
                Text(vatTag, fontSize = 11.sp, color = colors.textSecondary)
                result.discountVnd?.let {
                    Text("Giảm giá: -${BasketDraft.formatVndPlain(it)} đ", fontSize = 11.sp, color = Color(0xFF1B6B40))
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (recon.isReconciled) Color(0xFFE5F5ED) else Color(0xFFFCEDCD),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (recon.isReconciled) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = if (recon.isReconciled) Color(0xFF1B6B40) else Color(0xFF8A5400),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = recon.statusMessageVi,
                        fontSize = 11.5.sp,
                        color = if (recon.isReconciled) Color(0xFF1B6B40) else Color(0xFF8A5400)
                    )
                }
            }
        }
    }
}
