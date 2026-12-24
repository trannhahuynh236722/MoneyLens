package com.moneylens.app.data.remote.smartsnap

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

interface SmartSnapHybridApi {
    @GET("api/v1/smart-snap/hybrid-status")
    suspend fun getHybridStatus(
        @Header("Authorization") authorization: String
    ): Response<HybridStatusResponseDto>

    @POST("api/v1/smart-snap/hybrid-analyze")
    suspend fun analyzeHybrid(
        @Header("Authorization") authorization: String,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body request: HybridAnalyzeRequestDto
    ): Response<HybridAnalyzeResponseDto>
}
