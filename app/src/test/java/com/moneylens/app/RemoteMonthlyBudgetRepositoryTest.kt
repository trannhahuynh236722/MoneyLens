package com.moneylens.app

import com.moneylens.app.data.BudgetMutationAction
import com.moneylens.app.data.BudgetUncertaintyReason
import com.moneylens.app.data.CreateMonthlyBudgetInput
import com.moneylens.app.data.MAX_MONTHLY_BUDGET_VND
import com.moneylens.app.data.MonthlyBudgetCreateReconciliationResult
import com.moneylens.app.data.MonthlyBudgetResult
import com.moneylens.app.data.RemoteBudgetCalculationStatus
import com.moneylens.app.data.RemoteBudgetScope
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteMonthlyBudgetMonthState
import com.moneylens.app.data.RemoteMonthlyBudgetRepository
import com.moneylens.app.data.UpdateMonthlyBudgetInput
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.SessionRefreshResult
import com.moneylens.app.data.remote.finance.CreateMonthlyBudgetDto
import com.moneylens.app.data.remote.finance.MonthlyBudgetApi
import com.moneylens.app.data.remote.finance.MonthlyBudgetDto
import com.moneylens.app.data.remote.finance.MonthlyBudgetSummaryDto
import com.moneylens.app.data.remote.finance.UpdateMonthlyBudgetDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.BufferedSource
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RemoteMonthlyBudgetRepositoryTest {

    private var currentSession: AuthSessionSnapshot? =
        AuthSessionSnapshot("jwt-user-101", "101", Long.MAX_VALUE, refreshToken = "refresh-101", loginId = 1L)

    private val session202 =
        AuthSessionSnapshot("jwt-user-202", "202", Long.MAX_VALUE, refreshToken = "refresh-202", loginId = 2L)

    private data class RecordedHttpRequest(
        val method: String,
        val path: String,
        val query: String?,
        val authHeader: String?,
        val body: String
    )

    private data class MockHttpResponse(
        val status: Int,
        val body: String = "",
        val headers: Map<String, String> = emptyMap(),
        val delayMs: Long = 0L
    )

    private class LocalMockHttpServer(
        private val serverSocket: ServerSocket,
        private val worker: Thread
    ) : AutoCloseable {
        val port: Int get() = serverSocket.localPort
        override fun close() {
            runCatching { serverSocket.close() }
            runCatching { worker.join(500L) }
        }
    }

    private fun readHttpLine(input: BufferedInputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buffer.size() == 0) null else buffer.toString(StandardCharsets.US_ASCII)
            }
            if (b == '\n'.code) {
                val raw = buffer.toByteArray()
                val len = if (raw.isNotEmpty() && raw[raw.size - 1] == '\r'.code.toByte()) raw.size - 1 else raw.size
                return String(raw, 0, len, StandardCharsets.US_ASCII)
            }
            buffer.write(b)
        }
    }

    private fun startHttpServer(
        handler: (RecordedHttpRequest) -> MockHttpResponse
    ): LocalMockHttpServer {
        val server = ServerSocket(0)
        val worker = kotlin.concurrent.thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                kotlin.concurrent.thread(isDaemon = true) {
                    socket.use { conn ->
                        val input = BufferedInputStream(conn.getInputStream())
                        val requestLine = readHttpLine(input) ?: return@use
                        val parts = requestLine.split(" ")
                        val method = parts.getOrNull(0).orEmpty()
                        val fullTarget = parts.getOrNull(1).orEmpty()
                        val path = fullTarget.substringBefore('?')
                        val query = fullTarget.substringAfter('?', "").takeIf { fullTarget.contains('?') }

                        var authHeader: String? = null
                        var contentLength = 0
                        while (true) {
                            val line = readHttpLine(input) ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Authorization:", ignoreCase = true)) {
                                authHeader = line.substringAfter(':').trim()
                            } else if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }

                        val bodyBytes = ByteArray(contentLength)
                        var readTotal = 0
                        while (readTotal < contentLength) {
                            val count = input.read(bodyBytes, readTotal, contentLength - readTotal)
                            if (count <= 0) break
                            readTotal += count
                        }
                        val bodyStr = String(bodyBytes, 0, readTotal, StandardCharsets.UTF_8)

                        val resp = handler(RecordedHttpRequest(method, path, query, authHeader, bodyStr))
                        if (resp.delayMs > 0L) {
                            try {
                                Thread.sleep(resp.delayMs)
                            } catch (_: InterruptedException) {
                            }
                        }

                        val outBytes = resp.body.toByteArray(StandardCharsets.UTF_8)
                        val head = buildString {
                            append("HTTP/1.1 ").append(resp.status).append(" Status\r\n")
                            append("Content-Type: application/json; charset=utf-8\r\n")
                            for ((k, v) in resp.headers) {
                                append(k).append(": ").append(v).append("\r\n")
                            }
                            append("Content-Length: ").append(outBytes.size).append("\r\n")
                            append("Connection: close\r\n\r\n")
                        }.toByteArray(StandardCharsets.US_ASCII)

                        runCatching {
                            val out = conn.getOutputStream()
                            out.write(head)
                            if (outBytes.isNotEmpty()) {
                                out.write(outBytes)
                            }
                            out.flush()
                        }
                    }
                }
            }
        }
        return LocalMockHttpServer(server, worker)
    }

    private fun buildRetrofit(baseUrl: String, readTimeoutMs: Long = 5_000L): Pair<OkHttpClient, MonthlyBudgetApi> {
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(1_500L, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .build()
        val api = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(MonthlyBudgetApi::class.java)
        return client to api
    }

    private open class StubBudgetApi : MonthlyBudgetApi {
        override suspend fun getBudgets(authorization: String, month: String?): Response<List<MonthlyBudgetDto>> =
            throw UnsupportedOperationException()

        override suspend fun getBudget(authorization: String, budgetId: Long): Response<MonthlyBudgetDto> =
            throw UnsupportedOperationException()

        override suspend fun getBudgetSummary(authorization: String, month: String): Response<MonthlyBudgetSummaryDto> =
            throw UnsupportedOperationException()

        override suspend fun createBudget(authorization: String, request: CreateMonthlyBudgetDto): Response<MonthlyBudgetDto> =
            throw UnsupportedOperationException()

        override suspend fun updateBudget(
            authorization: String,
            budgetId: Long,
            request: UpdateMonthlyBudgetDto
        ): Response<MonthlyBudgetDto> = throw UnsupportedOperationException()

        override suspend fun deleteBudget(authorization: String, budgetId: Long): Response<Unit> =
            throw UnsupportedOperationException()
    }

    private fun overallBudgetJson(
        id: Long = 10L,
        month: String = "2026-11",
        limit: String = "10000000",
        note: String? = "Ngân sách tổng tháng 11"
    ): String {
        val noteField = if (note == null) "null" else "\"$note\""
        return """
            {
              "budgetId": $id,
              "month": "$month",
              "scope": "OVERALL",
              "categoryId": null,
              "categoryName": null,
              "categoryType": null,
              "categorySystem": null,
              "categoryActive": null,
              "categoryArchived": null,
              "limitAmount": $limit,
              "note": $noteField,
              "createdAt": "2026-11-01T01:00:00Z",
              "updatedAt": "2026-11-01T01:00:00Z"
            }
        """.trimIndent()
    }

    private fun categoryBudgetJson(
        id: Long = 20L,
        month: String = "2026-11",
        categoryId: Long = 12L,
        categoryName: String = "Ăn uống",
        archived: Boolean = false,
        limit: String = "3000000",
        note: String? = "Ăn ngoài"
    ): String {
        val noteField = if (note == null) "null" else "\"$note\""
        return """
            {
              "budgetId": $id,
              "month": "$month",
              "scope": "CATEGORY",
              "categoryId": $categoryId,
              "categoryName": "$categoryName",
              "categoryType": "EXPENSE",
              "categorySystem": true,
              "categoryActive": ${!archived},
              "categoryArchived": $archived,
              "limitAmount": $limit,
              "note": $noteField,
              "createdAt": "2026-11-01T02:00:00Z",
              "updatedAt": "2026-11-01T02:00:00Z"
            }
        """.trimIndent()
    }

    @Test
    fun getBudgetList_parsesOverallAndCategoryBudgetsOverHttp() = runBlocking {
        val recorded = mutableListOf<RecordedHttpRequest>()
        startHttpServer { req ->
            recorded.add(req)
            MockHttpResponse(
                200,
                "[${overallBudgetJson()}, ${categoryBudgetJson()}]"
            )
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteMonthlyBudgetRepository(api) { currentSession }
                val res = repo.listBudgets("2026-11")
                assertTrue(res is MonthlyBudgetResult.Success)
                val list = (res as MonthlyBudgetResult.Success).data
                assertEquals(2, list.size)
                assertEquals(RemoteBudgetScope.OVERALL, list[0].scope)
                assertNull(list[0].categoryId)
                assertEquals(10_000_000L, list[0].limitAmount)
                assertEquals(RemoteBudgetScope.CATEGORY, list[1].scope)
                assertEquals(12L, list[1].categoryId)
                assertEquals(RemoteCategoryType.EXPENSE, list[1].categoryType)
                assertEquals("GET", recorded[0].method)
                assertEquals("/api/v1/finance/budgets", recorded[0].path)
                assertEquals("month=2026-11", recorded[0].query)
                assertEquals("Bearer jwt-user-101", recorded[0].authHeader)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    @Test
    fun getBudgetDetail_handles200_403_404_andMismatchedId() = runBlocking {
        startHttpServer { req ->
            when (req.path) {
                "/api/v1/finance/budgets/99" -> MockHttpResponse(200, categoryBudgetJson(id = 99L))
                "/api/v1/finance/budgets/88" -> MockHttpResponse(403, """{"message":"Forbidden"}""")
                "/api/v1/finance/budgets/77" -> MockHttpResponse(404, """{"message":"Not found"}""")
                else -> MockHttpResponse(200, categoryBudgetJson(id = 999L))
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteMonthlyBudgetRepository(api) { currentSession }

                val ok = repo.getBudget(99L)
                assertTrue(ok is MonthlyBudgetResult.Success)
                assertEquals(99L, (ok as MonthlyBudgetResult.Success).data.budgetId)

                assertEquals(MonthlyBudgetResult.Forbidden, repo.getBudget(88L))
                assertEquals(MonthlyBudgetResult.NotFound, repo.getBudget(77L))
                assertEquals(MonthlyBudgetResult.InvalidResponse, repo.getBudget(55L))
                assertEquals(MonthlyBudgetResult.NotFound, repo.getBudget(0L))
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    @Test
    fun getMonthlySummary_available_parsesExactTotalsPercentagesAndWarnings() = runBlocking {
        val summaryJson = """
            {
              "month": "2026-11",
              "periodStart": "2026-11-01",
              "periodEndExclusive": "2026-12-01",
              "overallSpendingStatus": "AVAILABLE",
              "overallSpendingMessage": null,
              "totalExpense": 8500000,
              "uncategorizedExpense": 500000,
              "expenseTransactionCount": 14,
              "overallBudget": {
                "budgetId": 10,
                "month": "2026-11",
                "limitAmount": 10000000,
                "note": "Tổng tháng 11",
                "spentAmount": 8500000,
                "remainingAmount": 1500000,
                "overspentAmount": 0,
                "usagePercent": 85,
                "exactUsagePercent": 85.00,
                "nearLimit": true,
                "overspent": false,
                "calculationStatus": "AVAILABLE",
                "calculationMessage": null
              },
              "categoryBudgets": [
                {
                  "budgetId": 20,
                  "month": "2026-11",
                  "categoryId": 12,
                  "categoryName": "Ăn uống",
                  "categoryType": "EXPENSE",
                  "categorySystem": true,
                  "categoryActive": true,
                  "categoryArchived": false,
                  "limitAmount": 2000000,
                  "note": null,
                  "spentAmount": 2250000,
                  "remainingAmount": -250000,
                  "overspentAmount": 250000,
                  "usagePercent": 112,
                  "exactUsagePercent": 112.50,
                  "nearLimit": true,
                  "overspent": true,
                  "expenseTransactionCount": 8,
                  "calculationStatus": "AVAILABLE",
                  "calculationMessage": null
                }
              ]
            }
        """.trimIndent()

        startHttpServer {
            MockHttpResponse(200, summaryJson)
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteMonthlyBudgetRepository(api) { currentSession }
                val res = repo.getSummary("2026-11")
                assertTrue(res is MonthlyBudgetResult.Success)
                val summary = (res as MonthlyBudgetResult.Success).data
                assertEquals("2026-11", summary.month)
                assertEquals(8_500_000L, summary.totalExpense)
                assertEquals(500_000L, summary.uncategorizedExpense)
                assertEquals(14L, summary.expenseTransactionCount)

                val overall = summary.overallBudget!!
                assertEquals(8_500_000L, overall.spentAmount)
                assertEquals(1_500_000L, overall.remainingAmount)
                assertEquals(0L, overall.overspentAmount)
                assertEquals(85L, overall.usagePercent)
                assertEquals(0, BigDecimal("85.00").compareTo(overall.exactUsagePercent))
                assertTrue(overall.nearLimit)
                assertFalse(overall.overspent)

                val cat = summary.categoryBudgets.single()
                assertEquals(2_250_000L, cat.spentAmount)
                assertEquals(-250_000L, cat.remainingAmount)
                assertEquals(250_000L, cat.overspentAmount)
                assertEquals(112L, cat.usagePercent)
                assertEquals(0, BigDecimal("112.50").compareTo(cat.exactUsagePercent))
                assertTrue(cat.nearLimit)
                assertTrue(cat.overspent)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    @Test
    fun loadMonth_emptyMonthAndNoOverallBudget_handledCorrectly() = runBlocking {
        startHttpServer { req ->
            when (req.path) {
                "/api/v1/finance/budgets" -> {
                    if (req.query == "month=2026-01") {
                        MockHttpResponse(200, "[]")
                    } else {
                        MockHttpResponse(200, "[${categoryBudgetJson(id = 31L, month = "2026-02")}]")
                    }
                }
                "/api/v1/finance/budgets/summary" -> {
                    if (req.query == "month=2026-01") {
                        MockHttpResponse(
                            200,
                            """
                            {
                              "month": "2026-01",
                              "periodStart": "2026-01-01",
                              "periodEndExclusive": "2026-02-01",
                              "overallSpendingStatus": "AVAILABLE",
                              "overallSpendingMessage": null,
                              "totalExpense": 0,
                              "uncategorizedExpense": 0,
                              "expenseTransactionCount": 0,
                              "overallBudget": null,
                              "categoryBudgets": []
                            }
                            """.trimIndent()
                        )
                    } else {
                        MockHttpResponse(
                            200,
                            """
                            {
                              "month": "2026-02",
                              "periodStart": "2026-02-01",
                              "periodEndExclusive": "2026-03-01",
                              "overallSpendingStatus": "AVAILABLE",
                              "overallSpendingMessage": null,
                              "totalExpense": 150000,
                              "uncategorizedExpense": 50000,
                              "expenseTransactionCount": 2,
                              "overallBudget": null,
                              "categoryBudgets": [
                                {
                                  "budgetId": 31,
                                  "month": "2026-02",
                                  "categoryId": 12,
                                  "categoryName": "Ăn uống",
                                  "categoryType": "EXPENSE",
                                  "categorySystem": true,
                                  "categoryActive": true,
                                  "categoryArchived": false,
                                  "limitAmount": 3000000,
                                  "note": "Ăn ngoài",
                                  "spentAmount": 100000,
                                  "remainingAmount": 2900000,
                                  "overspentAmount": 0,
                                  "usagePercent": 3,
                                  "exactUsagePercent": 3.33,
                                  "nearLimit": false,
                                  "overspent": false,
                                  "expenseTransactionCount": 1,
                                  "calculationStatus": "AVAILABLE",
                                  "calculationMessage": null
                                }
                              ]
                            }
                            """.trimIndent()
                        )
                    }
                }
                else -> MockHttpResponse(404)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteMonthlyBudgetRepository(api) { currentSession }
                val empty = repo.loadMonth("2026-01") as RemoteMonthlyBudgetMonthState.Success
                assertTrue(empty.budgets.isEmpty())
                assertNull(empty.summary.overallBudget)
                assertTrue(empty.summary.categoryBudgets.isEmpty())

                val catOnly = repo.loadMonth("2026-02") as RemoteMonthlyBudgetMonthState.Success
                assertNull(catOnly.summary.overallBudget)
                assertEquals(1, catOnly.summary.categoryBudgets.size)
                assertEquals(3_000_000L, catOnly.summary.categoryBudgets.single().limitAmount)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    @Test
    fun createOverallCategoryAndMaxVnd_201Created_andUpdate200_andDelete204() = runBlocking {
        val recorded = mutableListOf<RecordedHttpRequest>()
        startHttpServer { req ->
            recorded.add(req)
            when {
                req.method == "POST" && req.path == "/api/v1/finance/budgets" -> {
                    when {
                        req.body.contains("\"limitAmount\":999999999999999") -> {
                            MockHttpResponse(
                                201,
                                overallBudgetJson(id = 102L, limit = "999999999999999", note = null)
                            )
                        }
                        req.body.contains("\"categoryId\":15") -> {
                            MockHttpResponse(
                                201,
                                categoryBudgetJson(id = 103L, categoryId = 15L, categoryName = "Đi lại", limit = "1500000", note = "Xăng xe")
                            )
                        }
                        else -> {
                            MockHttpResponse(
                                201,
                                overallBudgetJson(id = 101L, limit = "10000000", note = "Ngân sách tổng")
                            )
                        }
                    }
                }
                req.method == "PUT" && req.path == "/api/v1/finance/budgets/103" -> {
                    MockHttpResponse(
                        200,
                        categoryBudgetJson(id = 103L, categoryId = 15L, categoryName = "Đi lại", limit = "2200000", note = "Đã tăng hạn mức")
                    )
                }
                req.method == "DELETE" && req.path == "/api/v1/finance/budgets/103" -> {
                    MockHttpResponse(204, "")
                }
                else -> MockHttpResponse(404)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteMonthlyBudgetRepository(api) { currentSession }

                // Overall create
                val createdOverall = repo.createBudget(
                    CreateMonthlyBudgetInput("2026-11", null, 10_000_000L, "  Ngân sách tổng  ")
                )
                assertTrue(createdOverall is MonthlyBudgetResult.Success)
                assertEquals(RemoteBudgetScope.OVERALL, (createdOverall as MonthlyBudgetResult.Success).data.scope)
                assertFalse(recorded[0].body.contains("\"categoryId\":0"))

                // Max valid VND
                val createdMax = repo.createBudget(
                    CreateMonthlyBudgetInput("2026-11", null, MAX_MONTHLY_BUDGET_VND, null)
                )
                assertTrue(createdMax is MonthlyBudgetResult.Success)
                assertEquals(MAX_MONTHLY_BUDGET_VND, (createdMax as MonthlyBudgetResult.Success).data.limitAmount)

                // Category create
                val createdCat = repo.createBudget(
                    CreateMonthlyBudgetInput("2026-11", 15L, 1_500_000L, "Xăng xe")
                )
                assertTrue(createdCat is MonthlyBudgetResult.Success)
                assertEquals(15L, (createdCat as MonthlyBudgetResult.Success).data.categoryId)
                assertTrue(recorded[2].body.contains("\"categoryId\":15"))

                // Update
                val updated = repo.updateBudget(103L, UpdateMonthlyBudgetInput(2_200_000L, "Đã tăng hạn mức"))
                assertTrue(updated is MonthlyBudgetResult.Success)
                assertEquals(2_200_000L, (updated as MonthlyBudgetResult.Success).data.limitAmount)
                assertFalse(recorded[3].body.contains("\"month\""))
                assertFalse(recorded[3].body.contains("\"categoryId\""))

                // Delete
                val deleted = repo.deleteBudget(103L)
                assertTrue(deleted is MonthlyBudgetResult.Success)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    @Test
    fun createBudget_409DuplicateAndArchived_400Income_404Foreign_neverRetried() = runBlocking {
        val postCalls = AtomicInteger(0)
        startHttpServer { req ->
            if (req.method == "POST") {
                val n = postCalls.incrementAndGet()
                when (n) {
                    1 -> MockHttpResponse(409, """{"message":"Ngân sách tháng và phạm vi này đã tồn tại"}""")
                    2 -> MockHttpResponse(409, """{"message":"Danh mục đã lưu trữ"}""")
                    3 -> MockHttpResponse(400, """{"message":"Chỉ hỗ trợ danh mục chi tiêu (EXPENSE)"}""")
                    else -> MockHttpResponse(404, """{"message":"Không tìm thấy danh mục"}""")
                }
            } else {
                MockHttpResponse(404)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteMonthlyBudgetRepository(api) { currentSession }

                val dup = repo.createBudget(CreateMonthlyBudgetInput("2026-11", null, 5_000_000L))
                assertTrue(dup is MonthlyBudgetResult.Conflict)
                assertEquals(1, postCalls.get())

                val archived = repo.createBudget(CreateMonthlyBudgetInput("2026-11", 55L, 500_000L))
                assertTrue(archived is MonthlyBudgetResult.Conflict)
                assertEquals(2, postCalls.get())

                val income = repo.createBudget(CreateMonthlyBudgetInput("2026-11", 99L, 500_000L))
                assertTrue(income is MonthlyBudgetResult.ValidationError)
                assertEquals(3, postCalls.get())

                val foreign = repo.createBudget(CreateMonthlyBudgetInput("2026-11", 888L, 500_000L))
                assertEquals(MonthlyBudgetResult.NotFound, foreign)
                assertEquals(4, postCalls.get())
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    @Test
    fun validation_invalidMonthAmountAndFractionalResponse_rejectedWithoutSendingInvalidMutations() = runBlocking {
        var calls = 0
        val api = object : StubBudgetApi() {
            override suspend fun getBudgets(authorization: String, month: String?): Response<List<MonthlyBudgetDto>> {
                calls++
                return Response.success(
                    listOf(
                        MonthlyBudgetDto(
                            budgetId = 1L,
                            month = "2026-11",
                            scope = "OVERALL",
                            limitAmount = BigDecimal("1000.50")
                        )
                    )
                )
            }

            override suspend fun createBudget(
                authorization: String,
                request: CreateMonthlyBudgetDto
            ): Response<MonthlyBudgetDto> {
                calls++
                return super.createBudget(authorization, request)
            }
        }
        val repo = RemoteMonthlyBudgetRepository(api) { currentSession }

        // Client-side invalid months and amounts never reach API
        assertTrue(repo.listBudgets("2026-13") is MonthlyBudgetResult.ValidationError)
        assertTrue(repo.listBudgets("2026-1") is MonthlyBudgetResult.ValidationError)
        assertTrue(repo.getSummary("invalid") is MonthlyBudgetResult.ValidationError)
        assertTrue(repo.createBudget(CreateMonthlyBudgetInput("2026-00", null, 100_000L)) is MonthlyBudgetResult.ValidationError)
        assertTrue(repo.createBudget(CreateMonthlyBudgetInput("2026-11", null, 0L)) is MonthlyBudgetResult.ValidationError)
        assertTrue(repo.createBudget(CreateMonthlyBudgetInput("2026-11", null, -500L)) is MonthlyBudgetResult.ValidationError)
        assertTrue(repo.createBudget(CreateMonthlyBudgetInput("2026-11", null, MAX_MONTHLY_BUDGET_VND + 1L)) is MonthlyBudgetResult.ValidationError)
        assertTrue(repo.updateBudget(1L, UpdateMonthlyBudgetInput(0L)) is MonthlyBudgetResult.ValidationError)
        assertEquals(0, calls)

        // Fractional VND amount in server payload rejected as InvalidResponse
        assertEquals(MonthlyBudgetResult.InvalidResponse, repo.listBudgets("2026-11"))
        assertEquals(1, calls)
    }

    @Test
    fun summaryUnavailable_fractionalOverflowNullTotalsAndContradictoryFields_handledSafely() = runBlocking {
        val fractionalJson = """
            {
              "month": "2026-11",
              "periodStart": "2026-11-01",
              "periodEndExclusive": "2026-12-01",
              "overallSpendingStatus": "UNAVAILABLE_FRACTIONAL_AMOUNT",
              "overallSpendingMessage": "Có giao dịch chứa số tiền lẻ thập phân VND",
              "totalExpense": null,
              "uncategorizedExpense": null,
              "expenseTransactionCount": 3,
              "overallBudget": {
                "budgetId": 10,
                "month": "2026-11",
                "limitAmount": 5000000,
                "note": null,
                "spentAmount": null,
                "remainingAmount": null,
                "overspentAmount": null,
                "usagePercent": null,
                "exactUsagePercent": null,
                "nearLimit": false,
                "overspent": false,
                "calculationStatus": "UNAVAILABLE_FRACTIONAL_AMOUNT",
                "calculationMessage": "Không thể tính vì có số lẻ"
              },
              "categoryBudgets": []
            }
        """.trimIndent()

        val overflowJson = """
            {
              "month": "2026-10",
              "periodStart": "2026-10-01",
              "periodEndExclusive": "2026-11-01",
              "overallSpendingStatus": "UNAVAILABLE_OVERFLOW",
              "overallSpendingMessage": "Vượt giới hạn số nguyên VND",
              "totalExpense": null,
              "uncategorizedExpense": null,
              "expenseTransactionCount": 2,
              "overallBudget": null,
              "categoryBudgets": [
                {
                  "budgetId": 21,
                  "month": "2026-10",
                  "categoryId": 12,
                  "categoryName": "Ăn uống",
                  "categoryType": "EXPENSE",
                  "categorySystem": true,
                  "categoryActive": true,
                  "categoryArchived": false,
                  "limitAmount": 3000000,
                  "note": null,
                  "spentAmount": null,
                  "remainingAmount": null,
                  "overspentAmount": null,
                  "usagePercent": null,
                  "exactUsagePercent": null,
                  "nearLimit": false,
                  "overspent": false,
                  "expenseTransactionCount": 2,
                  "calculationStatus": "UNAVAILABLE_OVERFLOW",
                  "calculationMessage": "Vượt giới hạn"
                }
              ]
            }
        """.trimIndent()

        val nullTotalWhenAvailableJson = """
            {
              "month": "2026-09",
              "periodStart": "2026-09-01",
              "periodEndExclusive": "2026-10-01",
              "overallSpendingStatus": "AVAILABLE",
              "totalExpense": null,
              "uncategorizedExpense": 0,
              "expenseTransactionCount": 0,
              "overallBudget": null,
              "categoryBudgets": []
            }
        """.trimIndent()

        val contradictoryUnavailableWithZeroJson = """
            {
              "month": "2026-08",
              "periodStart": "2026-08-01",
              "periodEndExclusive": "2026-09-01",
              "overallSpendingStatus": "UNAVAILABLE_FRACTIONAL_AMOUNT",
              "totalExpense": 0,
              "expenseTransactionCount": 1,
              "overallBudget": null,
              "categoryBudgets": []
            }
        """.trimIndent()

        startHttpServer { req ->
            when (req.query) {
                "month=2026-11" -> MockHttpResponse(200, fractionalJson)
                "month=2026-10" -> MockHttpResponse(200, overflowJson)
                "month=2026-09" -> MockHttpResponse(200, nullTotalWhenAvailableJson)
                "month=2026-08" -> MockHttpResponse(200, contradictoryUnavailableWithZeroJson)
                else -> MockHttpResponse(200, "{bad json")
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteMonthlyBudgetRepository(api) { currentSession }

                val frac = (repo.getSummary("2026-11") as MonthlyBudgetResult.Success).data
                assertEquals(RemoteBudgetCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, frac.overallSpendingStatus)
                assertNull(frac.totalExpense)
                assertNull(frac.overallBudget?.spentAmount)
                assertNull(frac.overallBudget?.remainingAmount)
                assertNull(frac.overallBudget?.usagePercent)

                val over = (repo.getSummary("2026-10") as MonthlyBudgetResult.Success).data
                assertEquals(RemoteBudgetCalculationStatus.UNAVAILABLE_OVERFLOW, over.overallSpendingStatus)
                assertNull(over.totalExpense)
                assertEquals(RemoteBudgetCalculationStatus.UNAVAILABLE_OVERFLOW, over.categoryBudgets.single().calculationStatus)
                assertNull(over.categoryBudgets.single().spentAmount)

                // Null totalExpense when status == AVAILABLE must be rejected, never fabricated as 0
                assertEquals(MonthlyBudgetResult.InvalidResponse, repo.getSummary("2026-09"))

                // Unavailable status carrying numeric 0 must be rejected as contradictory
                assertEquals(MonthlyBudgetResult.InvalidResponse, repo.getSummary("2026-08"))

                // Malformed JSON
                assertEquals(MonthlyBudgetResult.InvalidResponse, repo.getSummary("2026-07"))
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    @Test
    fun getRequests_401RefreshesOnceAndHandles429_500_connectionRefused() = runBlocking {
        val expiredSession = AuthSessionSnapshot("expired-jwt", "101", 1000L, refreshToken = "refresh-101", loginId = 1L)
        var active: AuthSessionSnapshot? = expiredSession
        val refreshCount = AtomicInteger(0)
        val getAuthHeaders = mutableListOf<String?>()

        startHttpServer { req ->
            getAuthHeaders.add(req.authHeader)
            when (getAuthHeaders.size) {
                1 -> MockHttpResponse(200, "[]")
                2 -> MockHttpResponse(429, """{"message":"Rate limit"}""")
                else -> MockHttpResponse(500, """{"message":"SELECT * FROM monthly_budgets failed"}""")
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteMonthlyBudgetRepository(
                    api = api,
                    sessionProvider = { active },
                    sessionRefresher = { snap ->
                        refreshCount.incrementAndGet()
                        val updated = AuthSessionSnapshot(
                            accessToken = "fresh-jwt",
                            userId = snap.userId,
                            expiresAtMillis = Long.MAX_VALUE,
                            refreshToken = "refresh-101",
                            loginId = 1L
                        )
                        active = updated
                        SessionRefreshResult.Refreshed(updated)
                    },
                    nowMillisProvider = { 5000L }
                )

                val ok = repo.listBudgets("2026-11")
                assertTrue(ok is MonthlyBudgetResult.Success)
                assertEquals(1, refreshCount.get())
                assertEquals("Bearer fresh-jwt", getAuthHeaders[0])

                val rateLimited = repo.listBudgets("2026-11")
                assertTrue(rateLimited is MonthlyBudgetResult.RateLimited)

                val serverErr = repo.listBudgets("2026-11") as MonthlyBudgetResult.ServerError
                assertEquals(500, serverErr.statusCode)
                // SQL leaked in server message is sanitized out
                assertNull(serverErr.message)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }

        // Connection refused test on closed port
        val closedPort = ServerSocket(0).use { it.localPort }
        val (refusedClient, refusedApi) = buildRetrofit("http://127.0.0.1:$closedPort/")
        try {
            val repo = RemoteMonthlyBudgetRepository(refusedApi) { currentSession }
            assertEquals(MonthlyBudgetResult.NetworkError, repo.listBudgets("2026-11"))
        } finally {
            refusedClient.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun timeoutAfterPostPutDelete_neverAutoRetries_returnsUncertainOutcome_andReconcilesReadOnly() = runBlocking {
        val postCalls = AtomicInteger(0)
        val putCalls = AtomicInteger(0)
        val deleteCalls = AtomicInteger(0)
        val getCalls = AtomicInteger(0)

        startHttpServer { req ->
            when (req.method) {
                "POST" -> {
                    postCalls.incrementAndGet()
                    MockHttpResponse(201, overallBudgetJson(id = 404L), delayMs = 450L)
                }
                "PUT" -> {
                    putCalls.incrementAndGet()
                    MockHttpResponse(200, overallBudgetJson(id = 404L, limit = "9000000"), delayMs = 450L)
                }
                "DELETE" -> {
                    deleteCalls.incrementAndGet()
                    MockHttpResponse(204, "", delayMs = 450L)
                }
                "GET" -> {
                    val n = getCalls.incrementAndGet()
                    if (n == 1) {
                        MockHttpResponse(200, "[${overallBudgetJson(id = 404L, limit = "8000000", note = "Tạo khi timeout")}]")
                    } else {
                        MockHttpResponse(200, "[]")
                    }
                }
                else -> MockHttpResponse(404)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/", readTimeoutMs = 150L)
            try {
                val repo = RemoteMonthlyBudgetRepository(api) { currentSession }

                val postRes = repo.createBudget(CreateMonthlyBudgetInput("2026-11", null, 8_000_000L, "Tạo khi timeout"))
                assertTrue(postRes is MonthlyBudgetResult.UncertainOutcome)
                assertEquals(BudgetMutationAction.CREATE, (postRes as MonthlyBudgetResult.UncertainOutcome).action)
                assertEquals(BudgetUncertaintyReason.NETWORK_IO_OR_TIMEOUT, postRes.reason)
                assertEquals(1, postCalls.get())

                // Read-only reconciliation finds the server budget created during timeout
                val found = repo.reconcileCreatedBudget("2026-11", null)
                assertTrue(found is MonthlyBudgetCreateReconciliationResult.Found)
                assertEquals(404L, (found as MonthlyBudgetCreateReconciliationResult.Found).budget.budgetId)
                assertEquals(1, postCalls.get())
                assertEquals(1, getCalls.get())

                // Read-only reconciliation when not in month
                val notFound = repo.reconcileCreatedBudget("2026-11", null)
                assertTrue(notFound is MonthlyBudgetCreateReconciliationResult.NotFoundInMonth)
                assertEquals(1, postCalls.get())

                // PUT timeout -> zero retry
                val putRes = repo.updateBudget(404L, UpdateMonthlyBudgetInput(9_000_000L, null))
                assertTrue(putRes is MonthlyBudgetResult.UncertainOutcome)
                assertEquals(BudgetMutationAction.UPDATE, (putRes as MonthlyBudgetResult.UncertainOutcome).action)
                assertEquals(1, putCalls.get())

                // DELETE timeout -> zero retry
                val delRes = repo.deleteBudget(404L)
                assertTrue(delRes is MonthlyBudgetResult.UncertainOutcome)
                assertEquals(BudgetMutationAction.DELETE, (delRes as MonthlyBudgetResult.UncertainOutcome).action)
                assertEquals(1, deleteCalls.get())
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    @Test
    fun sessionIsolation_logoutAndAccountSwitchAndSameUserRelogin_discardInFlightResponses() = runBlocking {
        // 1. Logout during GET
        val getGate = CompletableDeferred<Unit>()
        val getEntered = CompletableDeferred<Unit>()
        val apiGetLogout = object : StubBudgetApi() {
            override suspend fun getBudgets(authorization: String, month: String?): Response<List<MonthlyBudgetDto>> {
                getEntered.complete(Unit)
                getGate.await()
                return Response.success(emptyList())
            }
        }
        val repo1 = RemoteMonthlyBudgetRepository(apiGetLogout) { currentSession }
        val owner1 = currentSession!!
        val getJob = async { repo1.loadMonth("2026-11", boundSession = owner1) }
        getEntered.await()
        currentSession = null
        getGate.complete(Unit)
        assertEquals(RemoteMonthlyBudgetMonthState.SessionChanged, getJob.await())
        assertEquals(RemoteMonthlyBudgetMonthState.AuthenticationRequired, repo1.state)

        // 2. Same-user re-login (same userId "101", different loginId) during POST
        currentSession = AuthSessionSnapshot("jwt-user-101-a", "101", Long.MAX_VALUE, loginId = 10L)
        val postGate = CompletableDeferred<Unit>()
        val postEntered = CompletableDeferred<Unit>()
        val apiPostRelogin = object : StubBudgetApi() {
            override suspend fun createBudget(
                authorization: String,
                request: CreateMonthlyBudgetDto
            ): Response<MonthlyBudgetDto> {
                postEntered.complete(Unit)
                postGate.await()
                return Response.success(201, MonthlyBudgetDto(budgetId = 1L, month = "2026-11", scope = "OVERALL", limitAmount = BigDecimal("100000")))
            }
        }
        val repo2 = RemoteMonthlyBudgetRepository(apiPostRelogin) { currentSession }
        val ownerA = currentSession!!
        val postJob = async { repo2.createBudget(CreateMonthlyBudgetInput("2026-11", null, 100_000L), boundSession = ownerA) }
        postEntered.await()
        currentSession = AuthSessionSnapshot("jwt-user-101-b", "101", Long.MAX_VALUE, loginId = 11L)
        postGate.complete(Unit)
        assertEquals(MonthlyBudgetResult.SessionChanged, postJob.await())

        // 3. Account switch during PUT
        val putGate = CompletableDeferred<Unit>()
        val putEntered = CompletableDeferred<Unit>()
        val apiPutSwitch = object : StubBudgetApi() {
            override suspend fun updateBudget(
                authorization: String,
                budgetId: Long,
                request: UpdateMonthlyBudgetDto
            ): Response<MonthlyBudgetDto> {
                putEntered.complete(Unit)
                putGate.await()
                return Response.success(MonthlyBudgetDto(budgetId = budgetId, month = "2026-11", scope = "OVERALL", limitAmount = BigDecimal("200000")))
            }
        }
        val repo3 = RemoteMonthlyBudgetRepository(apiPutSwitch) { currentSession }
        val ownerBeforeSwitch = currentSession!!
        val putJob = async { repo3.updateBudget(5L, UpdateMonthlyBudgetInput(200_000L), boundSession = ownerBeforeSwitch) }
        putEntered.await()
        currentSession = session202
        putGate.complete(Unit)
        assertEquals(MonthlyBudgetResult.SessionChanged, putJob.await())
    }

    @Test
    fun errorBodyClosedAndSanitized_andCancellationExceptionPropagated() = runBlocking {
        var closed = false
        val trackingBody = object : ResponseBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = -1L
            override fun source(): BufferedSource =
                "{\"message\":\"Bearer secret-jwt SQL JDBC error\"}".toResponseBody(contentType()).source()

            override fun close() {
                closed = true
                super.close()
            }
        }
        val api = object : StubBudgetApi() {
            override suspend fun createBudget(
                authorization: String,
                request: CreateMonthlyBudgetDto
            ): Response<MonthlyBudgetDto> = Response.error(500, trackingBody)

            override suspend fun getBudgets(authorization: String, month: String?): Response<List<MonthlyBudgetDto>> {
                throw CancellationException("job cancelled")
            }
        }
        val repo = RemoteMonthlyBudgetRepository(api) { currentSession }
        val err = repo.createBudget(CreateMonthlyBudgetInput("2026-11", null, 500_000L)) as MonthlyBudgetResult.ServerError
        assertTrue(closed)
        assertNull(err.message)

        try {
            repo.listBudgets("2026-11")
            fail("Expected CancellationException to propagate")
        } catch (_: CancellationException) {
            // expected
        }
    }
}
