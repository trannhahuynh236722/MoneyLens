package com.moneylens.app.data.remote.transaction

import java.math.BigDecimal
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import com.moneylens.app.ui.screens.transaction.ReceiptBreakdownUi

// Nullable wire fields let the repository reject malformed responses explicitly.
// DATETIME stays a string here; Gson must not apply a timezone or reflective Java time adapter.
data class TransactionDto(
    val transactionId: Long? = null,
    val categoryId: Long? = null,
    val transactionType: String? = null,
    val title: String? = null,
    val amount: BigDecimal? = null,
    val merchantName: String? = null,
    val transactionDate: String? = null,
    val note: String? = null,
    val sourceType: String? = null,
    val items: List<TransactionItemUi>? = null,
    val receiptBreakdown: ReceiptBreakdownUi? = null,
    val calculatedItemsTotal: BigDecimal? = null,
    val itemTotalWarning: String? = null
)

// Request payload for creating a MANUAL transaction. Strict field set matching backend CreateTransactionRequest.
data class CreateTransactionDto(
    val transactionType: String,
    val title: String,
    val amount: BigDecimal,
    val transactionDate: String,
    val categoryId: Long? = null,
    val note: String? = null,
    val items: List<TransactionItemUi>? = null
)

// Request payload for updating a MANUAL transaction. Strict field set matching backend UpdateTransactionRequest.
data class UpdateTransactionDto(
    val transactionType: String,
    val title: String,
    val amount: BigDecimal,
    val transactionDate: String,
    val categoryId: Long? = null,
    val note: String? = null
)
