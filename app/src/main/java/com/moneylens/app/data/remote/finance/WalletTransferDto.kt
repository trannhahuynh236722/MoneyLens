package com.moneylens.app.data.remote.finance

import java.math.BigDecimal

/**
 * Wire DTO matching Backend WalletTransferResponse.
 * Uses BigDecimal for amount so Gson never silently truncates or coerces fractional/overflowing JSON numbers.
 */
data class WalletTransferDto(
    val transferId: Long? = null,
    val fromWalletId: Long? = null,
    val toWalletId: Long? = null,
    val amount: BigDecimal? = null,
    val clientUuid: String? = null,
    val note: String? = null,
    val createdAt: String? = null
)

/**
 * Wire DTO matching Backend CreateWalletTransferRequest.
 * Contains strictly the 5 contract fields because Backend uses @JsonAnySetter to reject unknown fields.
 */
data class CreateWalletTransferDto(
    val fromWalletId: Long,
    val toWalletId: Long,
    val amount: Long,
    val clientUuid: String,
    val note: String? = null
)
