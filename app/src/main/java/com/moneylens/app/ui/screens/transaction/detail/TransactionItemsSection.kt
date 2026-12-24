package com.moneylens.app.ui.screens.transaction.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import com.moneylens.app.ui.screens.transaction.ReceiptBreakdownUi
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

@Composable
internal fun TransactionItemsSection(
    items: List<TransactionItemUi>, warning: String? = null, breakdown: ReceiptBreakdownUi? = null
) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Danh sách sản phẩm", style = MaterialTheme.typography.titleMedium)
        items.forEach { item ->
            Column {
                Text(item.itemName, style = MaterialTheme.typography.titleSmall)
                val quantity = item.quantity?.stripTrailingZeros()?.toPlainString() ?: "Chưa xác định"
                val unit = item.unit?.let { " $it" }.orEmpty()
                Text("Số lượng: $quantity$unit")
                Text("Đơn giá: ${formatItemPrice(item.unitPrice)}")
                Text("Thành tiền: ${formatItemPrice(item.lineTotal)}")
            }
        }
        breakdown?.let {
            it.subtotalAmount?.let { amount -> Text("Tạm tính: ${formatItemPrice(amount)}") }
            it.discountAmount?.let { amount -> Text("Giảm giá: ${formatItemPrice(amount)}") }
            it.taxAmount?.let { amount ->
                val label = if (it.vatMode == "INCLUSIVE") "VAT đã bao gồm" else "VAT"
                Text("$label: ${formatItemPrice(amount)}")
            }
        }
        if (warning == "CONFIRMED_TOTAL_DIFFERS") {
            Text("Tổng các dòng hàng chênh lệch với số tiền đã xác nhận.",
                color = MaterialTheme.colorScheme.error)
        }
    }
}

private fun formatItemPrice(amount: BigDecimal?): String {
    if (amount == null) return "Chưa xác định"
    val format = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN"))
    format.maximumFractionDigits = 2
    return "${format.format(amount)} ₫"
}
