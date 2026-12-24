package com.moneylens.app.data.remote.transaction

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

interface TransactionApi {
    @GET("api/transactions")
    suspend fun getTransactions(
        @Header("Authorization") authorization: String
    ): Response<List<TransactionDto>>

    @GET("api/transactions/{id}")
    suspend fun getTransaction(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long
    ): Response<TransactionDto>

    @POST("api/transactions")
    suspend fun createTransaction(
        @Header("Authorization") authorization: String,
        @Body request: CreateTransactionDto
    ): Response<TransactionDto>

    @PUT("api/transactions/{id}")
    suspend fun updateTransaction(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Body request: UpdateTransactionDto
    ): Response<TransactionDto>

    @DELETE("api/transactions/{id}")
    suspend fun deleteTransaction(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long
    ): Response<Unit>
}
