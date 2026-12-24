package com.moneylens.app.data.remote.finance

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Authenticated Retrofit API for remote Finance Wallets CRUD and Balances (/api/v1/finance/wallets).
 */
interface FinanceWalletApi {
    @GET("api/v1/finance/wallets")
    suspend fun getWallets(
        @Header("Authorization") authorization: String,
        @Query("includeArchived") includeArchived: Boolean? = true
    ): Response<List<FinanceWalletDto>>

    @GET("api/v1/finance/wallets/{walletId}")
    suspend fun getWallet(
        @Header("Authorization") authorization: String,
        @Path("walletId") walletId: Long
    ): Response<FinanceWalletDto>

    @GET("api/v1/finance/wallets/balances")
    suspend fun getWalletBalances(
        @Header("Authorization") authorization: String,
        @Query("includeArchived") includeArchived: Boolean? = true
    ): Response<FinanceWalletBalancesSummaryDto>

    @GET("api/v1/finance/wallets/{walletId}/balance")
    suspend fun getWalletBalance(
        @Header("Authorization") authorization: String,
        @Path("walletId") walletId: Long
    ): Response<FinanceWalletBalanceDto>

    @POST("api/v1/finance/wallets")
    suspend fun createWallet(
        @Header("Authorization") authorization: String,
        @Body request: CreateWalletDto
    ): Response<FinanceWalletDto>

    @PUT("api/v1/finance/wallets/{walletId}")
    suspend fun updateWallet(
        @Header("Authorization") authorization: String,
        @Path("walletId") walletId: Long,
        @Body request: UpdateWalletDto
    ): Response<FinanceWalletDto>

    @PATCH("api/v1/finance/wallets/{walletId}/archive")
    suspend fun archiveWallet(
        @Header("Authorization") authorization: String,
        @Path("walletId") walletId: Long,
        @Body request: ArchiveWalletDto
    ): Response<FinanceWalletDto>

    @PATCH("api/v1/finance/wallets/{walletId}/default")
    suspend fun setDefaultWallet(
        @Header("Authorization") authorization: String,
        @Path("walletId") walletId: Long
    ): Response<FinanceWalletDto>
}
