package com.moneylens.app.data

import com.moneylens.app.ui.screens.transaction.TransactionUi
import java.io.OutputStream

/**
 * Canonical CSV schema (UTF-8 with BOM, RFC 4180 quoting, CRLF line endings):
 * 1. ID (numeric)
 * 2. Tên giao dịch (text, formula-injection protected)
 * 3. Loại (text, INCOME / EXPENSE)
 * 4. Danh mục (text, formula-injection protected)
 * 5. Số tiền VND (numeric)
 * 6. Ngày (text, formula-injection protected)
 * 7. Giờ (text, formula-injection protected)
 * 8. Cửa hàng (text, merchant, formula-injection protected)
 * 9. Ghi chú (text, detailed note, formula-injection protected)
 */
object TransactionCsvSchema {
    val HEADER: List<String> = listOf(
        "ID",
        "Tên giao dịch",
        "Loại",
        "Danh mục",
        "Số tiền VND",
        "Ngày",
        "Giờ",
        "Cửa hàng",
        "Ghi chú"
    )
}

private val DIRECT_FORMULA_PREFIXES = charArrayOf('=', '+', '-', '@', '\t', '\r')
private val CONCEALED_FORMULA_PREFIXES = charArrayOf('=', '+', '-', '@')

internal fun isFormulaInjectionPrefix(value: String): Boolean {
    if (value.isEmpty()) return false
    if (value[0] in DIRECT_FORMULA_PREFIXES) return true
    val firstVisible = value.firstOrNull { ch ->
        !ch.isWhitespace() && !Character.isISOControl(ch) && ch != '\u00A0' && ch != '\u200B' && ch != '\uFEFF'
    }
    return firstVisible != null && firstVisible in CONCEALED_FORMULA_PREFIXES
}

internal fun csvTextCell(value: String): String {
    val neutralized = if (isFormulaInjectionPrefix(value)) "'$value" else value
    return "\"" + neutralized.replace("\"", "\"\"") + "\""
}

internal fun csvNumericCell(value: Long): String = "\"$value\""

/** Export local transactions only; deterministic, deduplicated by ID, and protected against CSV injection. */
fun transactionsCsv(rows: List<TransactionUi>): String {
    val distinctRows = rows.distinctBy { it.id }
    val headerLine = TransactionCsvSchema.HEADER.joinToString(",") { csvTextCell(it) }
    val dataLines = distinctRows.map { item ->
        listOf(
            csvNumericCell(item.id),
            csvTextCell(item.title),
            csvTextCell(item.type.name),
            csvTextCell(item.category),
            csvNumericCell(item.amount),
            csvTextCell(item.dateLabel),
            csvTextCell(item.time),
            csvTextCell(item.merchant.orEmpty()),
            csvTextCell(item.note.orEmpty())
        ).joinToString(",")
    }
    return "\uFEFF" + (listOf(headerLine) + dataLines).joinToString("\r\n")
}

fun writeTransactionsCsv(rows: List<TransactionUi>, outputStream: OutputStream) {
    outputStream.write(transactionsCsv(rows).toByteArray(Charsets.UTF_8))
    outputStream.flush()
}
