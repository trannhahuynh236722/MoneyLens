package com.moneylens.app.data

import com.moneylens.app.TestContext
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.remote.finance.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class RemoteSavingsStoreTest {
    private class FakeApi : SavingsApi {
        val goals = mutableMapOf<String, MutableList<SavingsGoalDto>>()
        val deposits = mutableMapOf<String, MutableList<SavingsContributionDto>>()
        val seenContributionUuids = mutableListOf<String>()
        var onGoals: (() -> Unit)? = null
        var offline = false
        private fun account(auth: String) = auth.removePrefix("Bearer ")
        override suspend fun goals(authorization: String, includeArchived: Boolean): Response<List<SavingsGoalDto>> {
            onGoals?.invoke()
            if (offline) throw java.io.IOException("offline")
            return Response.success(goals[account(authorization)].orEmpty())
        }
        override suspend fun createGoal(authorization: String, request: CreateSavingsGoalDto): Response<SavingsGoalDto> {
            val account = account(authorization)
            val list = goals.getOrPut(account) { mutableListOf() }
            val existing = list.find { it.clientUuid == request.clientUuid }
            if (existing != null) return Response.success(existing)
            val row = SavingsGoalDto(list.size.toLong() + 1, request.clientUuid, request.name,
                request.targetAmount, request.initialAmount, request.targetDate, request.iconKey,
                request.color, request.note, false)
            list += row
            return Response.success(row)
        }
        override suspend fun updateGoal(authorization: String, goalId: Long, request: UpdateSavingsGoalDto): Response<SavingsGoalDto> {
            val list = goals.getValue(account(authorization))
            val index = list.indexOfFirst { it.goalId == goalId }
            val row = list[index].copy(name = request.name, targetAmount = request.targetAmount,
                targetDate = request.targetDate, note = request.note)
            list[index] = row
            return Response.success(row)
        }
        override suspend fun archiveGoal(authorization: String, goalId: Long, request: ArchiveSavingsGoalDto): Response<SavingsGoalDto> {
            val list = goals.getValue(account(authorization))
            val index = list.indexOfFirst { it.goalId == goalId }
            val row = list[index].copy(archived = request.archived)
            list[index] = row
            return Response.success(row)
        }
        override suspend fun contributions(authorization: String, goalId: Long): Response<List<SavingsContributionDto>> =
            Response.success(deposits[account(authorization)].orEmpty().filter { it.goalId == goalId })
        override suspend fun createContribution(authorization: String, goalId: Long, request: CreateSavingsContributionDto): Response<SavingsContributionDto> {
            seenContributionUuids += request.clientUuid
            val list = deposits.getOrPut(account(authorization)) { mutableListOf() }
            val existing = list.find { it.clientUuid == request.clientUuid }
            if (existing != null) return Response.success(existing)
            val row = SavingsContributionDto(list.size.toLong() + 1, goalId,
                request.amount, request.date, request.note, request.clientUuid)
            list += row
            return Response.success(row)
        }
        override suspend fun deleteContribution(authorization: String, goalId: Long, contributionId: Long): Response<Unit> {
            deposits[account(authorization)]?.removeAll { it.goalId == goalId && it.contributionId == contributionId }
            return Response.success(Unit)
        }
    }

    private fun session(token: String, userId: String) = AuthSessionSnapshot(token, userId, Long.MAX_VALUE)

    @Test fun twoAccountsStayIsolatedAndReloadFromServer() = runBlocking {
        val api = FakeApi()
        val a = session("a", "user-a")
        val b = session("b", "user-b")
        var current = a
        val storeA = RemoteSavingsStore(TestContext(), api, a) { current }
        val storeB = RemoteSavingsStore(TestContext(), api, b) { current }
        storeA.loadRemote()
        assertNull(storeA.saveSavingsGoal(SavingsGoal("00000000-0000-0000-0000-000000000003", "Tai nghe", 500000, 100000, "2027-01-10")))
        assertEquals(1, storeA.state.savingsGoals.size)
        current = b
        storeB.loadRemote()
        assertTrue(storeB.state.savingsGoals.isEmpty())
        assertEquals("Phiên đăng nhập đã thay đổi.",
            storeA.saveSavingsGoal(SavingsGoal("other", "Không được lưu", 100, 0, "2027-01-10")))
        current = a
        val reloaded = RemoteSavingsStore(TestContext(), api, a) { current }
        reloaded.loadRemote()
        assertEquals("Tai nghe", reloaded.state.savingsGoals.single().name)
    }

    @Test fun contributionRetryUsesStableUuidAndDoesNotDuplicate() = runBlocking {
        val api = FakeApi()
        val a = session("a", "user-a")
        val store = RemoteSavingsStore(TestContext(), api, a) { a }
        store.loadRemote()
        store.saveSavingsGoal(SavingsGoal("00000000-0000-0000-0000-000000000001", "Tai nghe", 500000, 100000, "2027-01-10"))
        val goalId = store.state.savingsGoals.single().id
        val contribution = GoalContribution("00000000-0000-0000-0000-000000000002", goalId, 20000, "2026-12-20")
        assertNull(store.addGoalContribution(contribution))
        assertNull(store.addGoalContribution(contribution))
        assertEquals(listOf("00000000-0000-0000-0000-000000000002", "00000000-0000-0000-0000-000000000002"), api.seenContributionUuids)
        assertEquals(1, store.state.savingsContributions.size)
        assertEquals(20000L, store.state.savingsContributions.single().amount)
    }

    @Test fun offlineDoesNotExposeOldLocalOrOtherAccountData() = runBlocking {
        val api = FakeApi().apply { offline = true }
        val a = session("a", "user-a")
        val store = RemoteSavingsStore(TestContext(), api, a) { a }
        store.loadRemote()
        assertTrue(store.state.savingsGoals.isEmpty())
        assertNotNull(store.error)
    }

    @Test fun logoutClearsAccountState() = runBlocking {
        val api = FakeApi()
        val a = session("a", "user-a")
        val store = RemoteSavingsStore(TestContext(), api, a) { a }
        store.loadRemote()
        store.saveSavingsGoal(SavingsGoal("00000000-0000-0000-0000-000000000004", "Private", 100, 0, "2027-01-10"))
        assertEquals(1, store.state.savingsGoals.size)
        store.clearAccountState()
        assertTrue(store.state.savingsGoals.isEmpty())
        assertTrue(store.state.savingsContributions.isEmpty())
    }

    @Test fun staleResponseCannotPopulateSwitchedSession() = runBlocking {
        val api = FakeApi()
        val a = session("a", "user-a")
        val b = session("b", "user-b")
        var current = a
        val store = RemoteSavingsStore(TestContext(), api, a) { current }
        api.goals["a"] = mutableListOf(SavingsGoalDto(1, "a-goal", "Private A", 100, 0, "2027-01-10", "target", 0, "", false))
        api.onGoals = { current = b }
        store.loadRemote()
        assertTrue(store.state.savingsGoals.isEmpty())
    }
}
