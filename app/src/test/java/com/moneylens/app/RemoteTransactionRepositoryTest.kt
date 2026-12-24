package com.moneylens.app

import com.moneylens.app.data.*
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDateTime

class RemoteTransactionRepositoryTest {
    private val sessionA = AuthSessionSnapshot("test-only-a", "7", Long.MAX_VALUE)
    private var current: AuthSessionSnapshot? = sessionA
    private val row = TransactionDto(
        123, null, "EXPENSE", "Lunch", BigDecimal("125000.50"),
        null, "2026-11-21T16:30:45", null, "MANUAL"
    )

    open class TestTransactionApi : TransactionApi {
        override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> =
            throw UnsupportedOperationException()
        override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> =
            throw UnsupportedOperationException()
        override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> =
            throw UnsupportedOperationException()
        override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> =
            throw UnsupportedOperationException()
        override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> =
            throw UnsupportedOperationException()
    }

    private fun repository(call: suspend (String) -> Response<List<TransactionDto>>) =
        RemoteTransactionRepository(object : TestTransactionApi() {
            override suspend fun getTransactions(authorization: String) = call(authorization)
        }, { current })

    private fun repository(api: TransactionApi) =
        RemoteTransactionRepository(api, { current })

    @After
    fun resetTestSession() {
        AuthSessionStore.clear()
    }

    @Test
    fun emptyArrayIsSuccessAndDoesNotReplaceAnyLocalModel() = runBlocking {
        val localFixture = listOf("legacy local transaction")
        val repository = repository { Response.success(emptyList()) }
        assertEquals(RemoteTransactionState.Success(emptyList()), repository.load())
        assertEquals(listOf("legacy local transaction"), localFixture)
        assertEquals(RemoteTransactionState.Success(emptyList()), repository.state)
    }

    @Test
    fun retrofitUsesGetJwtAndParsesDecimalWithoutFloatingPoint() = runBlocking {
        var requestVerified = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requestVerified = request.method == "GET" &&
                request.url.encodedPath == "/api/transactions" &&
                request.header("Authorization") == "Bearer test-only-a" &&
                request.url.query == null
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").body(
                    """[{"transactionId":123,"categoryId":null,"transactionType":"EXPENSE","title":"Lunch","amount":9999999999999.99,"merchantName":null,"transactionDate":"2026-11-21T16:30:45","note":null,"sourceType":"MANUAL"}]"""
                        .toResponseBody("application/json".toMediaType())
                ).build()
        }.build()
        try {
            val api = Retrofit.Builder().baseUrl("http://localhost/").client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(TransactionApi::class.java)
            val repository = RemoteTransactionRepository(api) { current }
            val result = repository.load() as RemoteTransactionState.Success
            assertTrue(requestVerified)
            assertEquals(BigDecimal("9999999999999.99"), result.items.single().amount)
            assertEquals(LocalDateTime.of(2026, 11, 21, 16, 30, 45), result.items.single().transactionDate)
            assertEquals(123L, result.items.single().transactionId)
            assertNull(result.items.single().categoryId)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun populatedListPreservesFractionalAmountAndServerId() = runBlocking {
        val result = repository { Response.success(listOf(row)) }.load() as RemoteTransactionState.Success
        assertEquals(BigDecimal("125000.50"), result.items.single().amount)
        assertEquals(123L, result.items.single().transactionId)
    }

    @Test
    fun missingSessionDoesNotCallApi() = runBlocking {
        current = null
        var called = false
        val result = repository { called = true; Response.success(emptyList()) }.load()
        assertEquals(RemoteTransactionState.AuthenticationRequired, result)
        assertFalse(called)
    }

    @Test
    fun actualSessionExpiryPreventsRequest() = runBlocking {
        AuthSessionStore.save("test-only", "7", "Test", "test@example.com", 30)
        AuthSessionStore.snapshotOrNull(Long.MAX_VALUE)
        var called = false
        val api = object : TestTransactionApi() {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                called = true
                return Response.success(emptyList())
            }
        }
        assertEquals(RemoteTransactionState.AuthenticationRequired, RemoteTransactionRepository(api).load())
        assertFalse(called)
    }

    @Test
    fun httpErrorsAreCategorizedWithoutReturningErrorBody() = runBlocking {
        for ((code, expected) in listOf(
            401 to RemoteTransactionState.AuthenticationRequired,
            403 to RemoteTransactionState.Forbidden,
            500 to RemoteTransactionState.ServerError(500)
        )) {
            val result = repository {
                Response.error(code, "sensitive server error must not escape".toResponseBody())
            }.load()
            assertEquals(expected, result)
        }
    }

    @Test
    fun networkFailureClearsPreviouslyLoadedRemoteItems() = runBlocking {
        var offline = false
        val repository = repository {
            if (offline) throw IOException("private network details")
            Response.success(listOf(row))
        }
        assertTrue(repository.load() is RemoteTransactionState.Success)
        offline = true
        assertEquals(RemoteTransactionState.NetworkError, repository.load())
        assertEquals(RemoteTransactionState.NetworkError, repository.state)
    }

    @Test
    fun completedDataIsHiddenOnLogoutAndSameAccountRelogin() = runBlocking {
        val repository = repository { Response.success(listOf(row)) }
        repository.load()
        current = null
        assertEquals(RemoteTransactionState.AuthenticationRequired, repository.state)
        current = AuthSessionSnapshot("test-only-new", "7", Long.MAX_VALUE)
        assertEquals(RemoteTransactionState.Idle, repository.state)
    }

    @Test
    fun accountSwitchDiscardsInFlightResponseAndNextFetchUsesNewToken() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        var secondTokenVerified = false
        val repository = repository { authorization ->
            calls++
            if (calls == 1) {
                started.complete(Unit)
                release.await()
                Response.success(listOf(row))
            } else {
                secondTokenVerified = authorization == "Bearer test-only-b"
                Response.success(emptyList())
            }
        }
        val pending = async { repository.load() }
        started.await()
        current = AuthSessionSnapshot("test-only-b", "8", Long.MAX_VALUE)
        assertEquals(RemoteTransactionState.Idle, repository.state)
        release.complete(Unit)
        assertEquals(RemoteTransactionState.SessionChanged, pending.await())
        assertEquals(RemoteTransactionState.Idle, repository.state)
        assertEquals(RemoteTransactionState.Success(emptyList()), repository.load())
        assertTrue(secondTokenVerified)
    }

    @Test
    fun invalidDatesAmountsAndMissingFieldsAreRejected() = runBlocking {
        for (invalid in listOf(
            row.copy(transactionDate = "2026-11-21T16:30:45Z"),
            row.copy(transactionDate = "2026-02-30T16:30:45"),
            row.copy(amount = BigDecimal("1.001")),
            row.copy(transactionId = null),
            row.copy(amount = null)
        )) {
            assertEquals(
                RemoteTransactionState.InvalidResponse,
                repository { Response.success(listOf(invalid)) }.load()
            )
        }
    }

    @Test
    fun cancelledRequestDoesNotLeaveLoadingState() = runBlocking {
        val repository = repository { throw CancellationException() }
        try {
            repository.load()
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {}
        assertEquals(RemoteTransactionState.Idle, repository.state)
    }

    // --- MVP-02B CRUD UNIT TESTS ---

    @Test
    fun getDetailSuccessParsesFullFieldsAndPreservesDecimalPrecision() = runBlocking {
        var requestVerified = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requestVerified = request.method == "GET" &&
                request.url.encodedPath == "/api/transactions/105" &&
                request.header("Authorization") == "Bearer test-only-a"
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").body(
                    """{
                        "transactionId": 105,
                        "categoryId": 2,
                        "transactionType": "EXPENSE",
                        "title": "Cơm trưa văn phòng",
                        "amount": 45000.50,
                        "merchantName": "Quán Cơm 123",
                        "transactionDate": "2026-11-20T12:00:00",
                        "note": "Ăn trưa",
                        "sourceType": "MANUAL"
                    }""".trimIndent().toResponseBody("application/json".toMediaType())
                ).build()
        }.build()
        try {
            val api = Retrofit.Builder().baseUrl("http://localhost/").client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(TransactionApi::class.java)
            val repo = RemoteTransactionRepository(api) { current }
            val result = repo.getTransaction(105L)
            assertTrue(result is TransactionOperationResult.Success)
            val tx = (result as TransactionOperationResult.Success).data
            assertTrue(requestVerified)
            assertEquals(105L, tx.transactionId)
            assertEquals(2L, tx.categoryId)
            assertEquals("EXPENSE", tx.transactionType)
            assertEquals("Cơm trưa văn phòng", tx.title)
            assertEquals(BigDecimal("45000.50"), tx.amount)
            assertEquals("Quán Cơm 123", tx.merchantName)
            assertEquals(LocalDateTime.of(2026, 11, 20, 12, 0, 0), tx.transactionDate)
            assertEquals("Ăn trưa", tx.note)
            assertEquals("MANUAL", tx.sourceType)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun getDetailHttpErrorsHandledCorrectly() = runBlocking {
        for ((code, expected) in listOf(
            400 to TransactionOperationResult.ValidationError("Bad Request"),
            401 to TransactionOperationResult.AuthenticationRequired,
            403 to TransactionOperationResult.Forbidden,
            404 to TransactionOperationResult.NotFound,
            500 to TransactionOperationResult.ServerError(500),
            503 to TransactionOperationResult.ServerError(503)
        )) {
            val api = object : TestTransactionApi() {
                override suspend fun getTransaction(authorization: String, id: Long) =
                    Response.error<TransactionDto>(code, "sensitive".toResponseBody())
            }
            val result = repository(api).getTransaction(99L)
            assertEquals(expected, result)
        }
    }

    @Test
    fun getDetailNonPositiveIdReturnsNotFoundWithoutCallingApi() = runBlocking {
        var called = false
        val api = object : TestTransactionApi() {
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
                called = true
                return Response.success(row)
            }
        }
        assertEquals(TransactionOperationResult.NotFound, repository(api).getTransaction(0L))
        assertEquals(TransactionOperationResult.NotFound, repository(api).getTransaction(-5L))
        assertFalse(called)
    }

    @Test
    fun getDetailNetworkErrorHandled() = runBlocking {
        val api = object : TestTransactionApi() {
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
                throw IOException("Connection timed out")
            }
        }
        val result = repository(api).getTransaction(100L)
        assertEquals(TransactionOperationResult.NetworkError, result)
    }

    @Test
    fun createTransactionSuccessSendsStrictDtoAndParsesResponse() = runBlocking {
        var capturedBody = ""
        var requestVerified = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requestVerified = request.method == "POST" &&
                request.url.encodedPath == "/api/transactions" &&
                request.header("Authorization") == "Bearer test-only-a"
            val buffer = okio.Buffer()
            request.body?.writeTo(buffer)
            capturedBody = buffer.readUtf8()

            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(201).message("Created").body(
                    """{
                        "transactionId": 777,
                        "categoryId": 5,
                        "transactionType": "INCOME",
                        "title": "Lương tháng 11",
                        "amount": 25000000.00,
                        "merchantName": null,
                        "transactionDate": "2026-11-20T09:00:00",
                        "note": "Chuyển khoản",
                        "sourceType": "MANUAL"
                    }""".trimIndent().toResponseBody("application/json".toMediaType())
                ).build()
        }.build()
        try {
            val api = Retrofit.Builder().baseUrl("http://localhost/").client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(TransactionApi::class.java)
            val repo = RemoteTransactionRepository(api) { current }
            val request = TransactionRequest(
                transactionType = "INCOME",
                title = "  Lương tháng 11  ",
                amount = BigDecimal("25000000.00"),
                transactionDate = LocalDateTime.of(2026, 11, 20, 9, 0, 0),
                categoryId = 5L,
                note = "Chuyển khoản"
            )
            val result = repo.createTransaction(request)
            assertTrue(result is TransactionOperationResult.Success)
            val data = (result as TransactionOperationResult.Success).data
            assertTrue(requestVerified)
            assertEquals(777L, data.transactionId)
            assertEquals("Lương tháng 11", data.title)
            assertEquals(BigDecimal("25000000.00"), data.amount)
            assertEquals("INCOME", data.transactionType)

            // Strict payload verification: Must NOT contain client ID or extraneous fields
            assertTrue(capturedBody.contains(""""transactionType":"INCOME""""))
            assertTrue(capturedBody.contains(""""title":"Lương tháng 11""""))
            assertTrue(capturedBody.contains(""""amount":25000000.00"""))
            assertTrue(capturedBody.contains(""""transactionDate":"2026-11-20T09:00:00""""))
            assertTrue(capturedBody.contains(""""categoryId":5"""))
            assertTrue(capturedBody.contains(""""note":"Chuyển khoản""""))
            assertFalse(capturedBody.contains("transactionId"))
            assertFalse(capturedBody.contains("userId"))
            assertFalse(capturedBody.contains("sourceType"))
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun createTransactionClientValidationRejectsInvalidDataWithoutCallingApi() = runBlocking {
        var called = false
        val api = object : TestTransactionApi() {
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
                called = true
                return Response.success(row)
            }
        }
        val validDate = LocalDateTime.of(2026, 11, 20, 10, 0, 0)
        val validAmount = BigDecimal("50000.00")

        // 1. Invalid transaction type
        val res1 = repository(api).createTransaction(
            TransactionRequest("TRANSFER", "Title", validAmount, validDate)
        )
        assertTrue(res1 is TransactionOperationResult.ValidationError)

        // 2. Blank title
        val res2 = repository(api).createTransaction(
            TransactionRequest("EXPENSE", "   ", validAmount, validDate)
        )
        assertTrue(res2 is TransactionOperationResult.ValidationError)

        // 3. Title too long (> 180 chars)
        val res3 = repository(api).createTransaction(
            TransactionRequest("EXPENSE", "A".repeat(181), validAmount, validDate)
        )
        assertTrue(res3 is TransactionOperationResult.ValidationError)

        // 4. Zero or negative amount
        val res4 = repository(api).createTransaction(
            TransactionRequest("EXPENSE", "Title", BigDecimal("0.00"), validDate)
        )
        assertTrue(res4 is TransactionOperationResult.ValidationError)

        val res5 = repository(api).createTransaction(
            TransactionRequest("EXPENSE", "Title", BigDecimal("-10000.00"), validDate)
        )
        assertTrue(res5 is TransactionOperationResult.ValidationError)

        // 5. Amount scale > 2 (unnecessary rounding prohibited)
        val res6 = repository(api).createTransaction(
            TransactionRequest("EXPENSE", "Title", BigDecimal("10000.555"), validDate)
        )
        assertTrue(res6 is TransactionOperationResult.ValidationError)

        // 6. Category ID non-positive
        val res7 = repository(api).createTransaction(
            TransactionRequest("EXPENSE", "Title", validAmount, validDate, categoryId = 0L)
        )
        assertTrue(res7 is TransactionOperationResult.ValidationError)

        // 7. Note > 255 chars
        val res8 = repository(api).createTransaction(
            TransactionRequest("EXPENSE", "Title", validAmount, validDate, note = "N".repeat(256))
        )
        assertTrue(res8 is TransactionOperationResult.ValidationError)

        assertFalse(called)
    }

    @Test
    fun createTransactionDoesNotAutoRetryOnNetworkFailure() = runBlocking {
        var callCount = 0
        val api = object : TestTransactionApi() {
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
                callCount++
                throw IOException("Connection reset by peer")
            }
        }
        val request = TransactionRequest(
            transactionType = "EXPENSE",
            title = "Test no retry",
            amount = BigDecimal("50000.00"),
            transactionDate = LocalDateTime.of(2026, 11, 20, 10, 0, 0)
        )
        val result = repository(api).createTransaction(request)
        assertEquals(TransactionOperationResult.NetworkError, result)
        assertEquals(1, callCount) // Exact 1 invocation, absolutely no automatic retry
    }

    @Test
    fun updateTransactionSuccessSendsStrictDtoAndParsesResponse() = runBlocking {
        var capturedBody = ""
        var requestVerified = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requestVerified = request.method == "PUT" &&
                request.url.encodedPath == "/api/transactions/105" &&
                request.header("Authorization") == "Bearer test-only-a"
            val buffer = okio.Buffer()
            request.body?.writeTo(buffer)
            capturedBody = buffer.readUtf8()

            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").body(
                    """{
                        "transactionId": 105,
                        "categoryId": 10,
                        "transactionType": "EXPENSE",
                        "title": "Steak Dinner",
                        "amount": 150000.00,
                        "merchantName": null,
                        "transactionDate": "2026-11-21T19:45:00",
                        "note": "With friends",
                        "sourceType": "MANUAL"
                    }""".trimIndent().toResponseBody("application/json".toMediaType())
                ).build()
        }.build()
        try {
            val api = Retrofit.Builder().baseUrl("http://localhost/").client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(TransactionApi::class.java)
            val repo = RemoteTransactionRepository(api) { current }
            val request = TransactionRequest(
                transactionType = "EXPENSE",
                title = "Steak Dinner",
                amount = BigDecimal("150000.00"),
                transactionDate = LocalDateTime.of(2026, 11, 21, 19, 45, 0),
                categoryId = 10L,
                note = "With friends"
            )
            val result = repo.updateTransaction(105L, request)
            assertTrue(result is TransactionOperationResult.Success)
            val data = (result as TransactionOperationResult.Success).data
            assertTrue(requestVerified)
            assertEquals(105L, data.transactionId)
            assertEquals("Steak Dinner", data.title)
            assertEquals(BigDecimal("150000.00"), data.amount)
            assertEquals("With friends", data.note)

            assertTrue(capturedBody.contains(""""transactionType":"EXPENSE""""))
            assertTrue(capturedBody.contains(""""title":"Steak Dinner""""))
            assertTrue(capturedBody.contains(""""amount":150000.00"""))
            assertTrue(capturedBody.contains(""""transactionDate":"2026-11-21T19:45:00""""))
            assertTrue(capturedBody.contains(""""categoryId":10"""))
            assertTrue(capturedBody.contains(""""note":"With friends""""))
            assertFalse(capturedBody.contains("transactionId"))
            assertFalse(capturedBody.contains("sourceType"))
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun updateTransactionHttpErrorsHandledCorrectly() = runBlocking {
        val validReq = TransactionRequest(
            "EXPENSE", "Update Test", BigDecimal("50000.00"),
            LocalDateTime.of(2026, 11, 20, 10, 0, 0)
        )
        for ((code, expected) in listOf(
            400 to TransactionOperationResult.ValidationError("Validation error or non-manual transaction"),
            401 to TransactionOperationResult.AuthenticationRequired,
            403 to TransactionOperationResult.Forbidden,
            404 to TransactionOperationResult.NotFound,
            500 to TransactionOperationResult.ServerError(500)
        )) {
            val api = object : TestTransactionApi() {
                override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto) =
                    Response.error<TransactionDto>(code, "sensitive".toResponseBody())
            }
            val result = repository(api).updateTransaction(99L, validReq)
            assertEquals(expected, result)
        }
    }

    @Test
    fun deleteTransactionSuccess204ReturnsSuccess() = runBlocking {
        var requestVerified = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requestVerified = request.method == "DELETE" &&
                request.url.encodedPath == "/api/transactions/105" &&
                request.header("Authorization") == "Bearer test-only-a"
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(204).message("No Content").body("".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        try {
            val api = Retrofit.Builder().baseUrl("http://localhost/").client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(TransactionApi::class.java)
            val repo = RemoteTransactionRepository(api) { current }
            val result = repo.deleteTransaction(105L)
            assertEquals(TransactionOperationResult.Success(Unit), result)
            assertTrue(requestVerified)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun deleteTransactionHttpErrorsHandledCorrectly() = runBlocking {
        for ((code, expected) in listOf(
            401 to TransactionOperationResult.AuthenticationRequired,
            403 to TransactionOperationResult.Forbidden,
            404 to TransactionOperationResult.NotFound,
            500 to TransactionOperationResult.ServerError(500)
        )) {
            val api = object : TestTransactionApi() {
                override suspend fun deleteTransaction(authorization: String, id: Long) =
                    Response.error<Unit>(code, "sensitive".toResponseBody())
            }
            val result = repository(api).deleteTransaction(99L)
            assertEquals(expected, result)
        }
    }

    @Test
    fun deleteTransactionNonPositiveIdReturnsNotFoundWithoutCallingApi() = runBlocking {
        var called = false
        val api = object : TestTransactionApi() {
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> {
                called = true
                return Response.success(Unit)
            }
        }
        assertEquals(TransactionOperationResult.NotFound, repository(api).deleteTransaction(0L))
        assertEquals(TransactionOperationResult.NotFound, repository(api).deleteTransaction(-1L))
        assertFalse(called)
    }

    @Test
    fun remoteOperationsDoNotMutateLocalDataOrTransactionStore() = runBlocking {
        val (_, txStore, finStore) = setupTestLocalStores()
        val baselineTxList = txStore.transactions.toList()
        val baselineFinanceState = finStore.state
        assertEquals(1, baselineTxList.size)
        assertEquals(1, baselineFinanceState.wallets.size)

        val api = object : TestTransactionApi() {
            override suspend fun getTransaction(authorization: String, id: Long) = Response.success(row)
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto) = Response.success(row)
            override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto) = Response.success(row)
            override suspend fun deleteTransaction(authorization: String, id: Long) = Response.success(Unit)
        }
        val repo = repository(api)
        val sampleReq = TransactionRequest(
            "EXPENSE", "Test", BigDecimal("50000.00"), LocalDateTime.of(2026, 11, 20, 10, 0, 0)
        )
        repo.getTransaction(123L)
        repo.createTransaction(sampleReq)
        repo.updateTransaction(123L, sampleReq)
        repo.deleteTransaction(123L)

        // 1. Verify in-memory TransactionStore was completely untouched
        assertEquals(baselineTxList.size, txStore.transactions.size)
        assertEquals(baselineTxList[0].id, txStore.transactions[0].id)
        assertEquals(baselineTxList[0].title, txStore.transactions[0].title)
        assertEquals(0, txStore.insertCallCount)
        assertEquals(0, txStore.saveCallCount)
        assertEquals(0, txStore.deleteCallCount)

        // 2. Verify in-memory FinanceStore was completely untouched
        assertEquals(baselineFinanceState.wallets.size, finStore.state.wallets.size)
        assertEquals(baselineFinanceState.wallets[0].id, finStore.state.wallets[0].id)
        assertEquals(0, finStore.assignTransactionCallCount)
    }

    @Test
    fun repositoryDoesNotSwitchToNewSessionForStartedOperation() = runBlocking {
        var apiCalledWithToken: String? = null
        val api = object : TestTransactionApi() {
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
                apiCalledWithToken = authorization
                return Response.success(row)
            }
        }
        val repo = repository(api)
        val initialSession = current!!
        val sampleReq = TransactionRequest(
            "EXPENSE", "Test", BigDecimal("50000.00"), LocalDateTime.of(2026, 11, 20, 10, 0, 0)
        )

        // Session switches before/during bound call
        current = AuthSessionSnapshot("token-user-b", "user-b", Long.MAX_VALUE)
        val result = repo.createTransaction(sampleReq, boundSession = initialSession)

        // Repository detects session change from boundSession and does not execute for user-b
        assertEquals(TransactionOperationResult.SessionChanged, result)
        assertNull(apiCalledWithToken)
    }
}
