package com.moneylens.app.data.remote.smartsnap

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Header
import retrofit2.http.POST

interface SmartSnapScanApi {
    @POST("api/v1/smart-snap/confirm-scan-transaction")
    suspend fun confirmScanTransaction(
        @Header("Authorization") authorization: String,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body request: ConfirmScanTransactionRequestDto
    ): Response<ConfirmScanTransactionResponseDto>
}

internal interface SmartSnapCommitLookupApi {
    @GET("api/v1/smart-snap/scan-transaction-commits/{clientUuid}")
    suspend fun lookup(
        @Header("Authorization") authorization: String,
        @Path("clientUuid") clientUuid: String,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Header("Smart-Snap-Request-Fingerprint") fingerprint: String
    ): Response<SmartSnapCommitProof>
}
