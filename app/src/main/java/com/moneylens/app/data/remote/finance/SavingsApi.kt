package com.moneylens.app.data.remote.finance

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

data class SavingsGoalDto(
    val goalId: Long,
    val clientUuid: String?,
    val name: String,
    val targetAmount: Long,
    val initialAmount: Long,
    val targetDate: String,
    val iconKey: String?,
    val color: Int,
    val note: String?,
    val archived: Boolean
)
data class SavingsContributionDto(
    val contributionId: Long,
    val goalId: Long,
    val amount: Long,
    val date: String,
    val note: String?,
    val clientUuid: String?
)
data class CreateSavingsGoalDto(val name: String, val targetAmount: Long, val initialAmount: Long,
    val targetDate: String, val iconKey: String, val color: Int, val note: String, val clientUuid: String)
data class UpdateSavingsGoalDto(val name: String, val targetAmount: Long, val initialAmount: Long,
    val targetDate: String, val iconKey: String, val color: Int, val note: String)
data class ArchiveSavingsGoalDto(val archived: Boolean)
data class CreateSavingsContributionDto(val amount: Long, val date: String, val note: String,
    val clientUuid: String, val walletId: Long? = null)

interface SavingsApi {
    @GET("api/v1/finance/savings-goals")
    suspend fun goals(@Header("Authorization") authorization: String,
        @Query("includeArchived") includeArchived: Boolean = true): Response<List<SavingsGoalDto>>

    @POST("api/v1/finance/savings-goals")
    suspend fun createGoal(@Header("Authorization") authorization: String,
        @Body request: CreateSavingsGoalDto): Response<SavingsGoalDto>

    @PUT("api/v1/finance/savings-goals/{goalId}")
    suspend fun updateGoal(@Header("Authorization") authorization: String, @Path("goalId") goalId: Long,
        @Body request: UpdateSavingsGoalDto): Response<SavingsGoalDto>

    @PATCH("api/v1/finance/savings-goals/{goalId}/archive")
    suspend fun archiveGoal(@Header("Authorization") authorization: String, @Path("goalId") goalId: Long,
        @Body request: ArchiveSavingsGoalDto): Response<SavingsGoalDto>

    @GET("api/v1/finance/savings-goals/{goalId}/contributions")
    suspend fun contributions(@Header("Authorization") authorization: String,
        @Path("goalId") goalId: Long): Response<List<SavingsContributionDto>>

    @POST("api/v1/finance/savings-goals/{goalId}/contributions")
    suspend fun createContribution(@Header("Authorization") authorization: String, @Path("goalId") goalId: Long,
        @Body request: CreateSavingsContributionDto): Response<SavingsContributionDto>

    @DELETE("api/v1/finance/savings-goals/{goalId}/contributions/{contributionId}")
    suspend fun deleteContribution(@Header("Authorization") authorization: String,
        @Path("goalId") goalId: Long, @Path("contributionId") contributionId: Long): Response<Unit>
}
