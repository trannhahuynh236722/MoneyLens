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
 * Authenticated Retrofit API for remote Finance Categories CRUD (/api/v1/finance/categories).
 */
interface FinanceCategoryApi {
    @GET("api/v1/finance/categories")
    suspend fun getCategories(
        @Header("Authorization") authorization: String,
        @Query("type") type: String? = null,
        @Query("includeArchived") includeArchived: Boolean? = null
    ): Response<List<FinanceCategoryDto>>

    @POST("api/v1/finance/categories")
    suspend fun createCategory(
        @Header("Authorization") authorization: String,
        @Body request: CreateCategoryDto
    ): Response<FinanceCategoryDto>

    @PUT("api/v1/finance/categories/{categoryId}")
    suspend fun updateCategory(
        @Header("Authorization") authorization: String,
        @Path("categoryId") categoryId: Long,
        @Body request: UpdateCategoryDto
    ): Response<FinanceCategoryDto>

    @PATCH("api/v1/finance/categories/{categoryId}/archive")
    suspend fun archiveCategory(
        @Header("Authorization") authorization: String,
        @Path("categoryId") categoryId: Long,
        @Body request: ArchiveCategoryDto
    ): Response<FinanceCategoryDto>
}
