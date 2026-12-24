package com.moneylens.app.data.remote.finance

import java.math.BigDecimal

/**
 * Wire DTO matching Backend WalletResponse.
 * All fields are nullable so the repository can validate and reject malformed payloads explicitly.
 * openingBalance uses BigDecimal on the wire to avoid Float/Double loss and detect fractional/overflowing values.
 */
data class FinanceWalletDto(
    val walletId: Long? = null,
    val clientUuid: String? = null,
    val name: String? = null,
    val kind: String? = null,
    val openingBalance: BigDecimal? = null,
    val iconKey: String? = null,
    val defaultWallet: Boolean? = null,
    val active: Boolean? = null,
    val archived: Boolean? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null
)

/**
 * Wire DTO matching Backend CreateWalletRequest.
 * Contains strictly the 6 contract fields because Backend uses @JsonAnySetter to reject unknown fields.
 */
data class CreateWalletDto(
    val name: String,
    val kind: String,
    val openingBalance: BigDecimal,
    val iconKey: String? = null,
    val defaultWallet: Boolean? = null,
    val clientUuid: String? = null
)

/**
 * Wire DTO matching Backend UpdateWalletRequest.
 * Contains strictly the 5 contract fields because Backend uses @JsonAnySetter to reject unknown fields.
 */
data class UpdateWalletDto(
    val name: String,
    val kind: String,
    val openingBalance: BigDecimal,
    val iconKey: String? = null,
    val defaultWallet: Boolean? = null
)

/**
 * Wire DTO matching Backend ArchiveWalletRequest.
 * Contains strictly `archived` because Backend uses @JsonAnySetter to reject unknown fields.
 */
data class ArchiveWalletDto(
    val archived: Boolean
)
