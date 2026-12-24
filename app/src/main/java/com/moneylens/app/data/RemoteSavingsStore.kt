package com.moneylens.app.data

import android.content.Context
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.finance.*
import kotlinx.coroutines.CancellationException
import retrofit2.Response
import java.io.IOException

/** Account-scoped view of the existing savings API. Never imports local goals. */
class RemoteSavingsStore(
    context: Context,
    private val api: SavingsApi,
    private val session: AuthSessionSnapshot,
    private val currentSession: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() }
) : FinanceStore(context) {
    private fun active() = session.sameLogin(currentSession())
    private suspend fun auth(): String {
        val current = currentSession()?.takeIf { session.sameLogin(it) } ?: throw IOException("session changed")
        val ready = if (current.isAccessExpired()) {
            when (val result = com.moneylens.app.data.auth.DefaultSessionRefreshCoordinator.refresh(current)) {
                is com.moneylens.app.data.auth.SessionRefreshResult.Refreshed -> result.snapshot
                else -> throw IOException("session unavailable")
            }
        } else current
        if (!active()) throw IOException("session changed")
        return "Bearer " + ready.accessToken
    }
    private fun remoteId(id: String): Long? = id.removePrefix("r").toLongOrNull()
    private fun SavingsGoalDto.local() = SavingsGoal("r" + goalId, name, targetAmount, initialAmount,
        targetDate, iconKey ?: "target", color, note.orEmpty(), archived)
    private fun SavingsContributionDto.local() = GoalContribution("r" + contributionId,
        "r" + goalId, amount, date, note.orEmpty())

    fun clearAccountState() {
        state = FinanceState()
        error = null
        loading = false
    }

    suspend fun loadRemote() {
        state = FinanceState()
        loading = true
        error = null
        if (!active()) { loading = false; return }
        try {
            val goals = api.goals(auth())
            if (!active()) return
            if (!goals.isSuccessful || goals.body() == null) {
                error = "Không tải được mục tiêu (" + goals.code() + ")."; return
            }
            val rows = goals.body().orEmpty()
            val deposits = mutableListOf<GoalContribution>()
            for (goal in rows) {
                val response = api.contributions(auth(), goal.goalId)
                if (!active()) return
                if (!response.isSuccessful || response.body() == null) {
                    error = "Không tải được lịch sử đóng góp (" + response.code() + ")."; return
                }
                deposits += response.body().orEmpty().map { it.local() }
            }
            if (active()) state = FinanceState(savingsGoals = rows.map { it.local() }, savingsContributions = deposits)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: IOException) { if (active()) error = "Mất mạng. Dữ liệu tài khoản chưa được tải."
        } catch (_: Exception) { if (active()) error = "Không đọc được dữ liệu tiết kiệm của tài khoản."
        } finally { loading = false }
    }

    private suspend fun mutateRemote(call: suspend () -> Response<*>): String? {
        if (!active()) return "Phiên đăng nhập đã thay đổi."
        return try {
            val result = call()
            if (!active()) return "Phiên đăng nhập đã thay đổi."
            if (!result.isSuccessful) return "Không lưu được dữ liệu (" + result.code() + ")."
            loadRemote()
            error
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: IOException) { "Mất mạng. Thao tác có thể đã tới máy chủ; thử lại bằng cùng mã yêu cầu."
        } catch (_: Exception) { "Không lưu được dữ liệu tiết kiệm." }
    }

    override suspend fun saveSavingsGoal(goal: SavingsGoal): String? {
        if (goal.id.isBlank()) return "Mã mục tiêu chưa hợp lệ."
        val id = remoteId(goal.id)
        return if (goal.id.startsWith("r") && id != null) {
            mutateRemote { api.updateGoal(auth(), id, UpdateSavingsGoalDto(
                goal.name, goal.targetAmount, goal.initialAmount, goal.targetDate, goal.icon, goal.color, goal.note)) }
        } else {
            mutateRemote { api.createGoal(auth(), CreateSavingsGoalDto(
                goal.name, goal.targetAmount, goal.initialAmount, goal.targetDate, goal.icon, goal.color, goal.note, goal.id)) }
        }
    }
    override suspend fun archiveSavingsGoal(goalId: String, archived: Boolean): String? {
        val id = remoteId(goalId) ?: return "Mã mục tiêu chưa hợp lệ."
        return mutateRemote { api.archiveGoal(auth(), id, ArchiveSavingsGoalDto(archived)) }
    }
    override suspend fun deleteSavingsGoal(goalId: String): String? =
        "Máy chủ chưa hỗ trợ xóa mục tiêu an toàn. Hãy dùng Lưu trữ."

    override suspend fun addGoalContribution(contribution: GoalContribution): String? {
        val goalId = remoteId(contribution.goalId) ?: return "Mã mục tiêu chưa hợp lệ."
        if (contribution.id.isBlank()) return "Mã đóng góp chưa hợp lệ."
        return mutateRemote { api.createContribution(auth(), goalId, CreateSavingsContributionDto(
            contribution.amount, contribution.date, contribution.note, contribution.id)) }
    }
    override suspend fun deleteGoalContribution(contributionId: String): String? {
        val id = remoteId(contributionId) ?: return "Mã đóng góp chưa hợp lệ."
        val goal = state.savingsContributions.find { it.id == contributionId } ?: return "Không tìm thấy đóng góp."
        val goalId = remoteId(goal.goalId) ?: return "Mã mục tiêu chưa hợp lệ."
        return mutateRemote { api.deleteContribution(auth(), goalId, id) }
    }
}
