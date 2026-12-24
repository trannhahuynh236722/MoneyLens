package com.moneylens.app.data.remote.finance

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PUT
import retrofit2.http.Path

/**
 * Retrofit API strictly for remote Transaction–Wallet Assignment (MVP-05E1C).
 * Permits only GET, PUT, and DELETE on /api/v1/finance/transactions/{transactionId}/wallet.
 */
interface TransactionWalletApi {

    @GET("api/v1/finance/transactions/{transactionId}/wallet")
    suspend fun getTransactionWallet(
        @Header("Authorization") authorization: String,
        @Path("transactionId") transactionId: Long
    ): Response<TransactionWalletDto>

    @PUT("api/v1/finance/transactions/{transactionId}/wallet")
    suspend fun assignTransactionWallet(
        @Header("Authorization") authorization: String,
        @Path("transactionId") transactionId: Long,
        @Body request: AssignTransactionWalletRequestDto
    ): Response<TransactionWalletDto>

    @DELETE("api/v1/finance/transactions/{transactionId}/wallet")
    suspend fun unassignTransactionWallet(
        @Header("Authorization") authorization: String,
        @Path("transactionId") transactionId: Long
    ): Response<Unit>
}
