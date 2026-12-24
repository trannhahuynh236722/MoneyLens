package com.moneylens.app.data.remote.finance

/**
 * Wire DTO matching Backend TransactionWalletResponse.
 * All fields are nullable so the repository validates exact invariants before mapping to domain models.
 */
data class TransactionWalletDto(
    val transactionId: Long? = null,
    val assigned: Boolean? = null,
    val walletId: Long? = null,
    val walletName: String? = null,
    val walletKind: String? = null,
    val walletActive: Boolean? = null,
    val walletArchived: Boolean? = null,
    val assignedAt: String? = null,
    val updatedAt: String? = null
)

/**
 * Wire DTO matching Backend AssignTransactionWalletRequest.
 * Contains strictly walletId because Backend uses @JsonAnySetter to reject unknown fields.
 */
data class AssignTransactionWalletRequestDto(
    val walletId: Long
)
