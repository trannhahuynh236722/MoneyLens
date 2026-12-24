package com.moneylens.app.ui.screens.camera

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

@Composable
internal fun ProductPriceHistory(
    entry: ProductMemoryEntry,
    entries: List<ProductMemoryEntry>,
    onEdit: (PriceObservation) -> Unit,
    onDelete: (PriceObservation) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
        initialValue = null, entry.accountKey, entry.imageTransactionId
    ) {
        val id = entry.imageTransactionId ?: return@produceState
        value = withContext(Dispatchers.IO) {
            val media = TransactionMediaRepository(context).getMediaForTransaction(entry.accountKey, id)
            media?.preferredThumbnailPath?.let {
                BitmapFactory.decodeFile(it, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
            }
        }
    }
    val summary = remember(entry, entries) { PriceIntelligenceEngine.summarizePurchases(entry, entries) }
    val history = entry.activeObservations
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Lịch sử giá") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                image?.let { Image(it, "Ảnh giao dịch đã lưu", Modifier.height(80.dp)) }
                Text(entry.productName, style = MaterialTheme.typography.titleMedium)
                listOfNotNull(entry.brand, entry.variant).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · ")) }
                Text(entry.packageSize ?: "Chưa xác định quy cách")
                Text("Gần nhất: ${formatPurchasePrice(summary.latest?.unitPrice)}")
                Text("Trung bình: ${formatPurchasePrice(summary.averagePurchasePrice)}")
                summary.averageNormalizedPrice?.let { Text("Trung bình quy đổi: ${formatPurchasePrice(it.amount)}/${it.unit}") }
                summary.previous?.let { Text("Lần trước: ${formatPurchasePrice(it.unitPrice)}") }
                Text(when (summary.trend) {
                    PriceIntelligenceEngine.Trend.INCREASED -> "Đơn giá quy đổi tăng"
                    PriceIntelligenceEngine.Trend.DECREASED -> "Đơn giá quy đổi giảm"
                    PriceIntelligenceEngine.Trend.STABLE -> "Đơn giá quy đổi ổn định"
                    null -> "Chưa đủ dữ liệu về xu hướng"
                })
                if (summary.comparablePackages.size < 2) {
                    Text("Chưa đủ quy cách tương thích để so sánh")
                } else {
                    summary.comparablePackages.forEach { choice ->
                        Text("${choice.size} · ${formatPurchasePrice(choice.price.amount)}/${choice.price.unit}")
                    }
                    Text(summary.bestValue?.let { "Giá tốt nhất theo đơn vị: ${it.size}" } ?: "Các quy cách có cùng đơn giá quy đổi")
                }
                if (history.isEmpty()) Text("Chưa có lịch sử giá")
                history.forEach { observation ->
                    HorizontalDivider()
                    Text(formatPurchasePrice(observation.unitPrice), style = MaterialTheme.typography.titleSmall)
                    Text(observation.purchasedDateIso?.take(10) ?: "Chưa rõ ngày mua")
                    Text(observation.source.label + if (observation.userEdited) " · Đã xác nhận hoặc sửa thủ công" else "")
                    observation.normalizedUnitPrice?.let { Text("${formatPurchasePrice(it.amount)}/${it.unit}") }
                    Row {
                        TextButton(onClick = { onEdit(observation) }) { Text("Sửa giá") }
                        TextButton(onClick = { onDelete(observation) }) { Text("Xóa lần ghi giá") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng") } }
    )
}

private fun formatPurchasePrice(price: BigDecimal?): String {
    if (price == null) return "Chưa xác định"
    val format = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN"))
    format.maximumFractionDigits = 2
    return "${format.format(price)} ₫"
}
