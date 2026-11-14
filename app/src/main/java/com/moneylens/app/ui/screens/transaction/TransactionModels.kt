package com.moneylens.app.ui.screens.transaction

enum class TransactionTypeUi {
    INCOME,
    EXPENSE
}

enum class TransactionViewMode {
    LIST,
    VISUAL
}

data class TransactionUi(
    val id: Long,
    val title: String,
    val category: String,
    val amount: Long,
    val type: TransactionTypeUi,
    val dateLabel: String,
    val time: String,
    val merchant: String? = null,
    val iconKey: String,
    val hasImage: Boolean = false,
    val note: String? = null,
    val idempotencyKey: String? = null
)
