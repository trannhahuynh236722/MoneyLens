package com.moneylens.app.data.remote.finance

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Retrofit API strictly for immutable remote Wallet Transfers (MVP-05E2A).
 * Permits only GET and POST on /api/v1/finance/wallet-transfers; no PUT, PATCH, or DELETE methods exist.
 */
interface WalletTransferApi {

    @GET("api/v1/finance/wallet-transfers")
    suspend fun getWalletTransfers(
        @Header("Authorization") authorization: String,
        @Query("walletId") walletId: Long? = null
    ): Response<List<WalletTransferDto>>

    @GET("api/v1/finance/wallet-transfers/{transferId}")
    suspend fun getWalletTransfer(
        @Header("Authorization") authorization: String,
        @Path("transferId") transferId: Long
    ): Response<WalletTransferDto>

    @POST("api/v1/finance/wallet-transfers")
    suspend fun createWalletTransfer(
        @Header("Authorization") authorization: String,
        @Body request: CreateWalletTransferDto
    ): Response<WalletTransferDto>
}
