package com.moneylens.app.data.remote.smartsnap

import java.math.BigDecimal
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import com.moneylens.app.ui.screens.transaction.ReceiptBreakdownUi

/**
 * Exact wire request matching backend ConfirmScanTransactionRequest (strict @JsonAnySetter).
 * Ownership and transaction type are resolved by the server.
 */
data class ConfirmScanTransactionRequestDto(
    val clientUuid: String,
    val snapId: Long? = null,
    val sourceType: String,
    val title: String,
    val amount: BigDecimal,
    val transactionDate: String,
    val categoryId: Long,
    val walletId: Long? = null,
    val merchantName: String? = null,
    val note: String? = null,
    val items: List<TransactionItemUi>? = null,
    val receiptBreakdown: ReceiptBreakdownUi? = null
)

data class ConfirmScanTransactionResponseDto(
    val transactionId: Long? = null,
    val snapId: Long? = null,
    val clientUuid: String? = null,
    val sourceType: String? = null,
    val transactionType: String? = null,
    val title: String? = null,
    val amount: BigDecimal? = null,
    val merchantName: String? = null,
    val transactionDate: String? = null,
    val categoryId: Long? = null,
    val walletId: Long? = null,
    val walletAssigned: Boolean? = null,
    val note: String? = null,
    val items: List<TransactionItemUi>? = null,
    val receiptBreakdown: ReceiptBreakdownUi? = null,
    val calculatedItemsTotal: BigDecimal? = null,
    val itemTotalWarning: String? = null
)

data class SmartSnapScanErrorDto(
    @com.google.gson.annotations.SerializedName(value = "errorCode", alternate = ["code"])
    val code: String? = null,
    val message: String? = null
)

internal data class SmartSnapCommitProof(
    val transactionId: Long?,
    val snapId: Long?,
    val clientUuid: String?,
    val requestFingerprint: String?,
    val sourceType: String?,
    val title: String?,
    val amount: BigDecimal?,
    val items: List<TransactionItemUi>?
)
