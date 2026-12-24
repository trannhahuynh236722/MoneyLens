package com.moneylens.app.data.remote.finance

import java.math.BigDecimal

/**
 * Wire DTO matching Backend WalletBalanceResponse.
 * Monetary fields use BigDecimal so Gson never coerces fractional or overflowing JSON numbers into Float/Double/truncated Long.
 */
data class FinanceWalletBalanceDto(
    val walletId: Long? = null,
    val name: String? = null,
    val kind: String? = null,
    val openingBalance: BigDecimal? = null,
    val totalAssignedIncome: BigDecimal? = null,
    val totalAssignedExpense: BigDecimal? = null,
    val totalIncomingTransfers: BigDecimal? = null,
    val totalOutgoingTransfers: BigDecimal? = null,
    val currentBalance: BigDecimal? = null,
    val assignedTransactionCount: Long? = null,
    val defaultWallet: Boolean? = null,
    val active: Boolean? = null,
    val archived: Boolean? = null,
    val calculationStatus: String? = null,
    val calculationMessage: String? = null
)

/**
 * Wire DTO matching Backend WalletBalancesSummaryResponse.
 */
data class FinanceWalletBalancesSummaryDto(
    val includeArchived: Boolean? = null,
    val walletCount: Int? = null,
    val unavailableWalletCount: Int? = null,
    val totalOpeningBalance: BigDecimal? = null,
    val totalAssignedIncome: BigDecimal? = null,
    val totalAssignedExpense: BigDecimal? = null,
    val totalCurrentBalance: BigDecimal? = null,
    val calculationStatus: String? = null,
    val calculationMessage: String? = null,
    val wallets: List<FinanceWalletBalanceDto>? = null
)
