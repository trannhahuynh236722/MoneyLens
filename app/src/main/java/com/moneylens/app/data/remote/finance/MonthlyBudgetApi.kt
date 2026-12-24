package com.moneylens.app.data.remote.finance

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Retrofit API for authenticated remote Monthly Budgets (MVP-05E2B).
 * Strictly matches Backend MonthlyBudgetController endpoints and DTO contracts.
 */
interface MonthlyBudgetApi {

    @GET("api/v1/finance/budgets")
    suspend fun getBudgets(
        @Header("Authorization") authorization: String,
        @Query("month") month: String? = null
    ): Response<List<MonthlyBudgetDto>>

    @GET("api/v1/finance/budgets/summary")
    suspend fun getBudgetSummary(
        @Header("Authorization") authorization: String,
        @Query("month") month: String
    ): Response<MonthlyBudgetSummaryDto>

    @GET("api/v1/finance/budgets/{budgetId}")
    suspend fun getBudget(
        @Header("Authorization") authorization: String,
        @Path("budgetId") budgetId: Long
    ): Response<MonthlyBudgetDto>

    @POST("api/v1/finance/budgets")
    suspend fun createBudget(
        @Header("Authorization") authorization: String,
        @Body request: CreateMonthlyBudgetDto
    ): Response<MonthlyBudgetDto>

    @PUT("api/v1/finance/budgets/{budgetId}")
    suspend fun updateBudget(
        @Header("Authorization") authorization: String,
        @Path("budgetId") budgetId: Long,
        @Body request: UpdateMonthlyBudgetDto
    ): Response<MonthlyBudgetDto>

    @DELETE("api/v1/finance/budgets/{budgetId}")
    suspend fun deleteBudget(
        @Header("Authorization") authorization: String,
        @Path("budgetId") budgetId: Long
    ): Response<Unit>
}
