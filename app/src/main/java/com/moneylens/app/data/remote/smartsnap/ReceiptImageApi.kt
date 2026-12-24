package com.moneylens.app.data.remote.smartsnap

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.*

interface ReceiptImageApi {
    @PUT("api/transactions/{id}/receipt-image")
    suspend fun put(@Header("Authorization") authorization: String, @Path("id") id: Long,
        @Body image: RequestBody): Response<Unit>

    @Streaming
    @GET("api/transactions/{id}/receipt-image")
    suspend fun get(@Header("Authorization") authorization: String, @Path("id") id: Long): Response<ResponseBody>
}
