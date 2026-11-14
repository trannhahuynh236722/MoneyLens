package com.moneylens.app.data

import com.moneylens.app.ui.screens.transaction.TransactionUi

/** Quote every field; spreadsheet formula prefixes remain literal text when opened in a spreadsheet. */
fun transactionsCsv(rows: List<TransactionUi>): String {
    fun cell(value: String): String {
        val safe = if (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'$value" else value
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }
    val header = listOf("ID", "Tên giao dịch", "Loại", "Danh mục", "Số tiền VND", "Ngày", "Giờ", "Ghi chú")
    return "\uFEFF" + (listOf(header) + rows.map { listOf(it.id.toString(), it.title, it.type.name, it.category, it.amount.toString(), it.dateLabel, it.time, it.merchant.orEmpty()) })
        .joinToString("\r\n") { row -> row.joinToString(",") { cell(it) } }
}
