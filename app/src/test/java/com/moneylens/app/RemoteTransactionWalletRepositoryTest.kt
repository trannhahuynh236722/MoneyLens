package com.moneylens.app

import com.google.gson.Gson
import com.moneylens.app.data.AssignmentMutationAction
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteTransactionWalletRepository
import com.moneylens.app.data.RemoteTransactionWalletState
import com.moneylens.app.data.RemoteWalletKind
import com.moneylens.app.data.TransactionWalletResult
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.SessionRefreshCoordinator
import com.moneylens.app.data.remote.auth.*
import com.moneylens.app.data.remote.finance.AssignTransactionWalletRequestDto
import com.moneylens.app.data.remote.finance.TransactionWalletApi
import com.moneylens.app.data.remote.finance.TransactionWalletDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RemoteTransactionWalletRepositoryTest {

    private var currentSession: AuthSessionSnapshot? =
        AuthSessionSnapshot("jwt-user-101", "101", Long.MAX_VALUE, refreshToken = "refresh-101")

    private val session202 =
        AuthSessionSnapshot("jwt-user-202", "202", Long.MAX_VALUE, refreshToken = "refresh-202")

    private data class RecordedHttpRequest(
        val method: String,
        val path: String,
        val authHeader: String?,
        val body: String
    )

    private data class MockHttpResponse(
        val status: Int,
        val body: String = "",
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
                socket.use { conn ->
                    val input = BufferedInputStream(conn.getInputStream())
                    val requestLine = readHttpLine(input) ?: return@use
                    val parts = requestLine.split(" ")
                    val method = parts.getOrNull(0).orEmpty()
                    val fullTarget = parts.getOrNull(1).orEmpty()
                    val path = fullTarget.substringBefore('?')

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

                    val resp = handler(RecordedHttpRequest(method, path, authHeader, bodyStr))
                    if (resp.delayMs > 0L) {
                        try {
                            Thread.sleep(resp.delayMs)
                        } catch (_: InterruptedException) {
                        }
                    }

                    val outBytes = resp.body.toByteArray(StandardCharsets.UTF_8)
                    val head = buildString {
                        append("HTTP/1.1 ").append(resp.status).append(" Status\r\n")
                        if (resp.status != 204) {
                            append("Content-Type: application/json; charset=utf-8\r\n")
                        }
                        append("Content-Length: ").append(outBytes.size).append("\r\n")
                        append("Connection: close\r\n\r\n")
                    }.toByteArray(StandardCharsets.US_ASCII)

                    runCatching {
                        val out = conn.getOutputStream()
                        out.write(head)
                        if (outBytes.isNotEmpty() && resp.status != 204) {
                            out.write(outBytes)
                        }
                        out.flush()
                    }
                }
            }
        }
        return LocalMockHttpServer(server, worker)
    }

    private fun buildRetrofit(baseUrl: String, readTimeoutMs: Long = 5_000L): Pair<OkHttpClient, TransactionWalletApi> {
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
            .create(TransactionWalletApi::class.java)
        return client to api
    }

    private open class StubAssignmentApi : TransactionWalletApi {
        override suspend fun getTransactionWallet(authorization: String, transactionId: Long): Response<TransactionWalletDto> =
            throw UnsupportedOperationException()

        override suspend fun assignTransactionWallet(
            authorization: String,
            transactionId: Long,
            request: AssignTransactionWalletRequestDto
        ): Response<TransactionWalletDto> = throw UnsupportedOperationException()

        override suspend fun unassignTransactionWallet(authorization: String, transactionId: Long): Response<Unit> =
            throw UnsupportedOperationException()
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    // 1
    @Test
    fun apiInterfaceExposesStrictlyGetPutAndDeleteForAssignmentEndpointOnly() {
        val declared = TransactionWalletApi::class.java.declaredMethods
            .filter { !it.isSynthetic && !it.name.contains("$") }
        assertEquals(
            setOf("getTransactionWallet", "assignTransactionWallet", "unassignTransactionWallet"),
            declared.map { it.name }.toSet()
        )
        val getMethod = declared.first { it.name == "getTransactionWallet" }
        val putMethod = declared.first { it.name == "assignTransactionWallet" }
        val deleteMethod = declared.first { it.name == "unassignTransactionWallet" }

        assertEquals(
            "api/v1/finance/transactions/{transactionId}/wallet",
            getMethod.getAnnotation(GET::class.java)?.value
        )
        assertEquals(
            "api/v1/finance/transactions/{transactionId}/wallet",
            putMethod.getAnnotation(PUT::class.java)?.value
        )
        assertEquals(
            "api/v1/finance/transactions/{transactionId}/wallet",
            deleteMethod.getAnnotation(DELETE::class.java)?.value
        )
        for (method in declared) {
            assertFalse(method.isAnnotationPresent(POST::class.java))
            assertFalse(method.isAnnotationPresent(PATCH::class.java))
        }

        val json = Gson().toJson(AssignTransactionWalletRequestDto(walletId = 42L))
        assertEquals("""{"walletId":42}""", json)
    }

    // 2
    @Test
    fun getAssignmentUnassignedSuccessOverRealHttpSocket() = runBlocking {
        startHttpServer { req ->
            assertEquals("GET", req.method)
            assertEquals("/api/v1/finance/transactions/105/wallet", req.path)
            assertEquals("Bearer jwt-user-101", req.authHeader)
            MockHttpResponse(
                200,
                """{"transactionId":105,"assigned":false,"walletId":null,"walletName":null,"walletKind":null,"walletActive":null,"walletArchived":null,"assignedAt":null,"updatedAt":null}"""
            )
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteTransactionWalletRepository(api) { currentSession }
                val res = repo.getAssignment(105L)
                assertTrue(res is TransactionWalletResult.Success)
                val data = (res as TransactionWalletResult.Success).data
                assertEquals(105L, data.transactionId)
                assertFalse(data.assigned)
                assertNull(data.walletId)
                assertNull(data.walletName)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 3
    @Test
    fun getAssignmentAssignedActiveWalletSuccessOverRealHttpSocket() = runBlocking {
        startHttpServer {
            MockHttpResponse(
                200,
                """{"transactionId":105,"assigned":true,"walletId":10,"walletName":"Ví tiền mặt","walletKind":"CASH","walletActive":true,"walletArchived":false,"assignedAt":"2026-11-29T10:00:00Z","updatedAt":"2026-11-29T10:05:00Z"}"""
            )
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteTransactionWalletRepository(api) { currentSession }
                val res = repo.getAssignment(105L) as TransactionWalletResult.Success
                assertTrue(res.data.assigned)
                assertEquals(10L, res.data.walletId)
                assertEquals("Ví tiền mặt", res.data.walletName)
                assertEquals(RemoteWalletKind.CASH, res.data.walletKind)
                assertEquals(true, res.data.walletActive)
                assertEquals(false, res.data.walletArchived)
                assertNotNull(res.data.assignedAt)
                assertNotNull(res.data.updatedAt)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 4
    @Test
    fun getAssignmentAssignedArchivedWalletPreservesArchivedFlag() = runBlocking {
        val api = object : StubAssignmentApi() {
            override suspend fun getTransactionWallet(authorization: String, transactionId: Long) =
                Response.success(
                    TransactionWalletDto(
                        transactionId = 105L,
                        assigned = true,
                        walletId = 19L,
                        walletName = "Ví cũ",
                        walletKind = "BANK",
                        walletActive = false,
                        walletArchived = true,
                        assignedAt = "2026-11-01T10:00:00Z",
                        updatedAt = "2026-11-20T10:00:00Z"
                    )
                )
        }
        val repo = RemoteTransactionWalletRepository(api) { currentSession }
        val res = repo.getAssignment(105L) as TransactionWalletResult.Success
        assertTrue(res.data.assigned)
        assertEquals(19L, res.data.walletId)
        assertEquals(false, res.data.walletActive)
        assertEquals(true, res.data.walletArchived)
    }

    // 5
    @Test
    fun putAssignWalletSuccessSendsExactJsonReloadsCanonicalGetAndInvalidatesBalances() = runBlocking {
        val recorded = mutableListOf<RecordedHttpRequest>()
        var invalidatedLoginId: Long? = null
        val versionBefore = RemoteFinanceWalletRepository.currentInvalidationVersion()

        startHttpServer { req ->
            recorded.add(req)
            when (req.method) {
                "PUT" -> MockHttpResponse(
                    200,
                    """{"transactionId":105,"assigned":true,"walletId":10,"walletName":"Ví tiền mặt","walletKind":"CASH","walletActive":true,"walletArchived":false,"assignedAt":"2026-11-29T11:00:00Z","updatedAt":"2026-11-29T11:00:00Z"}"""
                )
                "GET" -> MockHttpResponse(
                    200,
                    """{"transactionId":105,"assigned":true,"walletId":10,"walletName":"Ví tiền mặt","walletKind":"CASH","walletActive":true,"walletArchived":false,"assignedAt":"2026-11-29T11:00:00Z","updatedAt":"2026-11-29T11:00:01Z"}"""
                )
                else -> MockHttpResponse(405)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteTransactionWalletRepository(
                    api = api,
                    sessionProvider = { currentSession },
                    sessionRefresher = null,
                    onBalancesInvalidated = { invalidatedLoginId = it }
                )
                val res = repo.assignWallet(105L, 10L)
                assertTrue(res is TransactionWalletResult.Success)
                val assignment = (res as TransactionWalletResult.Success).data
                assertTrue(assignment.assigned)
                assertEquals(10L, assignment.walletId)
                assertEquals("2026-11-29T11:00:01Z", assignment.updatedAt.toString())

                assertEquals(listOf("PUT", "GET"), recorded.map { it.method })
                assertEquals("""{"walletId":10}""", recorded[0].body)
                assertEquals(currentSession!!.loginId, invalidatedLoginId)
                assertTrue(RemoteFinanceWalletRepository.currentInvalidationVersion() > versionBefore)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 6
    @Test
    fun putReassignWalletToDifferentActiveWalletReloadsCanonicalGetAndInvalidatesBalances() = runBlocking {
        val methods = mutableListOf<String>()
        var invalidatedCount = 0
        val api = object : StubAssignmentApi() {
            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ): Response<TransactionWalletDto> {
                methods.add("PUT:${request.walletId}")
                return Response.success(
                    TransactionWalletDto(105L, true, 20L, "Techcombank", "BANK", true, false, "2026-11-29T11:00:00Z", "2026-11-29T11:05:00Z")
                )
            }

            override suspend fun getTransactionWallet(authorization: String, transactionId: Long): Response<TransactionWalletDto> {
                methods.add("GET")
                return Response.success(
                    TransactionWalletDto(105L, true, 20L, "Techcombank", "BANK", true, false, "2026-11-29T11:00:00Z", "2026-11-29T11:05:00Z")
                )
            }
        }
        val repo = RemoteTransactionWalletRepository(
            api = api,
            sessionProvider = { currentSession },
            sessionRefresher = null,
            onBalancesInvalidated = { invalidatedCount++ }
        )
        val res = repo.assignWallet(105L, 20L) as TransactionWalletResult.Success
        assertEquals(20L, res.data.walletId)
        assertEquals("Techcombank", res.data.walletName)
        assertEquals(RemoteWalletKind.BANK, res.data.walletKind)
        assertEquals(listOf("PUT:20", "GET"), methods)
        assertEquals(1, invalidatedCount)
    }

    // 7
    @Test
    fun putSameWalletIdempotentSuccessReloadsCanonicalGetAndInvalidatesBalances() = runBlocking {
        var invalidated = 0
        val api = object : StubAssignmentApi() {
            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ): Response<TransactionWalletDto> = Response.success(
                TransactionWalletDto(105L, true, 19L, "Ví cũ", "EWALLET", false, true)
            )

            override suspend fun getTransactionWallet(authorization: String, transactionId: Long): Response<TransactionWalletDto> =
                Response.success(TransactionWalletDto(105L, true, 19L, "Ví cũ", "EWALLET", false, true))
        }
        val repo = RemoteTransactionWalletRepository(api, { currentSession }, null, onBalancesInvalidated = { invalidated++ })
        val res = repo.assignWallet(105L, 19L) as TransactionWalletResult.Success
        assertEquals(19L, res.data.walletId)
        assertEquals(true, res.data.walletArchived)
        assertEquals(1, invalidated)
    }

    // 8
    @Test
    fun deleteUnassignWallet204NoContentReloadsCanonicalGetAndInvalidatesBalances() = runBlocking {
        val methods = mutableListOf<String>()
        var invalidatedCount = 0

        startHttpServer { req ->
            methods.add(req.method)
            when (req.method) {
                "DELETE" -> MockHttpResponse(204, "")
                "GET" -> MockHttpResponse(
                    200,
                    """{"transactionId":105,"assigned":false,"walletId":null,"walletName":null,"walletKind":null,"walletActive":null,"walletArchived":null,"assignedAt":null,"updatedAt":null}"""
                )
                else -> MockHttpResponse(405)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteTransactionWalletRepository(
                    api = api,
                    sessionProvider = { currentSession },
                    sessionRefresher = null,
                    onBalancesInvalidated = { invalidatedCount++ }
                )
                val res = repo.unassignWallet(105L)
                assertTrue(res is TransactionWalletResult.Success)
                assertFalse((res as TransactionWalletResult.Success).data.assigned)
                assertNull(res.data.walletId)
                assertEquals(listOf("DELETE", "GET"), methods)
                assertEquals(1, invalidatedCount)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 9
    @Test
    fun deleteWhenAlreadyUnassignedIsIdempotent204() = runBlocking {
        var deleteCalls = 0
        var getCalls = 0
        val api = object : StubAssignmentApi() {
            override suspend fun unassignTransactionWallet(authorization: String, transactionId: Long): Response<Unit> {
                deleteCalls++
                return Response.success(204, Unit)
            }

            override suspend fun getTransactionWallet(authorization: String, transactionId: Long): Response<TransactionWalletDto> {
                getCalls++
                return Response.success(TransactionWalletDto(105L, false))
            }
        }
        val repo = RemoteTransactionWalletRepository(api) { currentSession }
        val res = repo.unassignWallet(105L) as TransactionWalletResult.Success
        assertFalse(res.data.assigned)
        assertEquals(1, deleteCalls)
        assertEquals(1, getCalls)
    }

    // 10
    @Test
    fun putNetworkTimeoutDoesNotAutoRetryAndReturnsUncertainMutationTimeout() = runBlocking {
        val putCalls = AtomicInteger(0)
        var invalidated = 0
        startHttpServer { req ->
            if (req.method == "PUT") {
                putCalls.incrementAndGet()
                MockHttpResponse(200, "{}", delayMs = 600L)
            } else {
                MockHttpResponse(500)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/", readTimeoutMs = 200L)
            try {
                val repo = RemoteTransactionWalletRepository(
                    api = api,
                    sessionProvider = { currentSession },
                    sessionRefresher = null,
                    onBalancesInvalidated = { invalidated++ }
                )
                val res = repo.assignWallet(105L, 10L)
                assertTrue(res is TransactionWalletResult.UncertainMutationTimeout)
                assertEquals(AssignmentMutationAction.ASSIGN, (res as TransactionWalletResult.UncertainMutationTimeout).action)
                assertEquals(1, putCalls.get())
                assertEquals(0, invalidated)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 11
    @Test
    fun deleteNetworkTimeoutDoesNotAutoRetryAndReturnsUncertainMutationTimeout() = runBlocking {
        var deleteCalls = 0
        var invalidated = 0
        val api = object : StubAssignmentApi() {
            override suspend fun unassignTransactionWallet(authorization: String, transactionId: Long): Response<Unit> {
                deleteCalls++
                throw IOException("SocketTimeoutException")
            }
        }
        val repo = RemoteTransactionWalletRepository(
            api = api,
            sessionProvider = { currentSession },
            sessionRefresher = null,
            onBalancesInvalidated = { invalidated++ }
        )
        val res = repo.unassignWallet(105L)
        assertTrue(res is TransactionWalletResult.UncertainMutationTimeout)
        assertEquals(AssignmentMutationAction.UNASSIGN, (res as TransactionWalletResult.UncertainMutationTimeout).action)
        assertEquals(1, deleteCalls)
        assertEquals(0, invalidated)
    }

    // 12
    @Test
    fun put500ServerErrorDoesNotAutoRetryAndDoesNotInvalidateBalances() = runBlocking {
        var putCalls = 0
        var invalidated = 0
        val api = object : StubAssignmentApi() {
            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ): Response<TransactionWalletDto> {
                putCalls++
                return Response.error(500, """{"message":"Unexpected error"}""".toResponseBody())
            }
        }
        val repo = RemoteTransactionWalletRepository(api, { currentSession }, null, onBalancesInvalidated = { invalidated++ })
        val res = repo.assignWallet(105L, 10L)
        assertEquals(TransactionWalletResult.ServerError(500), res)
        assertEquals(1, putCalls)
        assertEquals(0, invalidated)
    }

    // 13
    @Test
    fun put409ArchivedWalletConflictAnd400ValidationErrorAnd404NotFound() = runBlocking {
        var invalidated = 0
        var mode = 409
        val api = object : StubAssignmentApi() {
            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ): Response<TransactionWalletDto> = when (mode) {
                409 -> Response.error(409, """{"message":"Archived wallet cannot be assigned to a transaction"}""".toResponseBody())
                400 -> Response.error(400, """{"message":"Valid walletId is required"}""".toResponseBody())
                404 -> Response.error(404, """{"message":"Wallet not found"}""".toResponseBody())
                else -> Response.error(403, "Forbidden".toResponseBody())
            }
        }
        val repo = RemoteTransactionWalletRepository(api, { currentSession }, null, onBalancesInvalidated = { invalidated++ })

        mode = 409
        val conflict = repo.assignWallet(105L, 99L)
        assertTrue(conflict is TransactionWalletResult.Conflict)
        assertEquals("Archived wallet cannot be assigned to a transaction", (conflict as TransactionWalletResult.Conflict).message)

        mode = 400
        val validation = repo.assignWallet(105L, 99L)
        assertTrue(validation is TransactionWalletResult.ValidationError)

        mode = 404
        assertEquals(TransactionWalletResult.NotFound, repo.assignWallet(105L, 99L))

        mode = 403
        assertEquals(TransactionWalletResult.Forbidden, repo.assignWallet(105L, 99L))
        assertEquals(0, invalidated)
    }

    // 14
    @Test
    fun invalidTransactionIdOrWalletIdRejectedLocallyWithoutNetworkCall() = runBlocking {
        var anyNetworkCall = 0
        val api = object : StubAssignmentApi() {
            override suspend fun getTransactionWallet(authorization: String, transactionId: Long): Response<TransactionWalletDto> {
                anyNetworkCall++
                return Response.success(TransactionWalletDto())
            }

            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ): Response<TransactionWalletDto> {
                anyNetworkCall++
                return Response.success(TransactionWalletDto())
            }

            override suspend fun unassignTransactionWallet(authorization: String, transactionId: Long): Response<Unit> {
                anyNetworkCall++
                return Response.success(204, Unit)
            }
        }
        val repo = RemoteTransactionWalletRepository(api) { currentSession }
        assertEquals(TransactionWalletResult.NotFound, repo.getAssignment(0L))
        assertEquals(TransactionWalletResult.NotFound, repo.getAssignment(-5L))
        assertEquals(TransactionWalletResult.NotFound, repo.assignWallet(0L, 10L))
        assertTrue(repo.assignWallet(105L, 0L) is TransactionWalletResult.ValidationError)
        assertEquals(TransactionWalletResult.NotFound, repo.unassignWallet(-1L))
        assertEquals(0, anyNetworkCall)
    }

    // 15
    @Test
    fun strictDtoValidationRejectsCorruptOrMismatchedResponses() = runBlocking {
        var nextDto = TransactionWalletDto(105L, true, null, "Ví", "CASH", true, false)
        val api = object : StubAssignmentApi() {
            override suspend fun getTransactionWallet(authorization: String, transactionId: Long) = Response.success(nextDto)
            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ) = Response.success(nextDto)
        }
        val repo = RemoteTransactionWalletRepository(api) { currentSession }

        // assigned=true with null walletId
        assertEquals(TransactionWalletResult.InvalidResponse, repo.getAssignment(105L))

        // invalid walletKind
        nextDto = TransactionWalletDto(105L, true, 10L, "Ví", "CRYPTO", true, false)
        assertEquals(TransactionWalletResult.InvalidResponse, repo.getAssignment(105L))

        // walletActive == walletArchived
        nextDto = TransactionWalletDto(105L, true, 10L, "Ví", "CASH", true, true)
        assertEquals(TransactionWalletResult.InvalidResponse, repo.getAssignment(105L))

        // assigned=false with non-null walletId
        nextDto = TransactionWalletDto(105L, false, 10L, null, null, null, null)
        assertEquals(TransactionWalletResult.InvalidResponse, repo.getAssignment(105L))

        // mismatched transactionId
        nextDto = TransactionWalletDto(999L, false)
        assertEquals(TransactionWalletResult.InvalidResponse, repo.getAssignment(105L))

        // PUT returning different walletId than requested
        nextDto = TransactionWalletDto(105L, true, 22L, "Ví khác", "CASH", true, false)
        assertEquals(TransactionWalletResult.InvalidResponse, repo.assignWallet(105L, 10L))
    }

    // 16
    @Test
    fun postMutationCanonicalGetFailureReturnsPostMutationReloadFailedAndStillInvalidatesBalances() = runBlocking {
        var invalidated = 0
        val api = object : StubAssignmentApi() {
            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ) = Response.success(
                TransactionWalletDto(105L, true, 10L, "Ví tiền mặt", "CASH", true, false)
            )

            override suspend fun getTransactionWallet(authorization: String, transactionId: Long): Response<TransactionWalletDto> =
                Response.error(503, "unavailable".toResponseBody())
        }
        val repo = RemoteTransactionWalletRepository(api, { currentSession }, null, onBalancesInvalidated = { invalidated++ })
        val res = repo.assignWallet(105L, 10L)
        assertTrue(res is TransactionWalletResult.PostMutationReloadFailed)
        val failed = res as TransactionWalletResult.PostMutationReloadFailed
        assertTrue(failed.mutationSucceeded)
        assertEquals(AssignmentMutationAction.ASSIGN, failed.action)
        assertEquals(TransactionWalletResult.ServerError(503), failed.reloadFailure)
        assertEquals(1, invalidated)
    }

    // 17
    @Test
    fun expiredAccessTokenRefreshesOnceBeforePutAnd401OnPutDoesNotAutoRetryMutation() = runBlocking {
        AuthSessionStore.save(
            accessToken = "old-access",
            userId = "101",
            fullName = "QA User",
            email = "qa101@example.com",
            expiresInSeconds = 1L,
            refreshToken = "refresh-1"
        )
        val nowMillis = System.currentTimeMillis() + 5_000L
        var refreshCalls = 0
        val coordinator = SessionRefreshCoordinator(
            apiProvider = {
                object : AuthApi {
                    override suspend fun login(request: LoginRequestDto) = throw UnsupportedOperationException()
                    override suspend fun loginWithGoogle(request: GoogleLoginRequestDto) = throw UnsupportedOperationException()
                    override suspend fun register(request: RegisterRequestDto) = throw UnsupportedOperationException()
                    override suspend fun requestRegistrationOtp(request: OtpRegisterRequestDto) = throw UnsupportedOperationException()
                    override suspend fun verifyRegistrationOtp(request: OtpVerifyRequestDto) = throw UnsupportedOperationException()
                    override suspend fun resendRegistrationOtp(request: OtpResendRequestDto) = throw UnsupportedOperationException()
                    override suspend fun requestPasswordReset(request: PasswordResetRequestDto) = throw UnsupportedOperationException()
                    override suspend fun verifyPasswordReset(request: PasswordResetVerifyRequestDto) = throw UnsupportedOperationException()
                    override suspend fun resendPasswordReset(request: PasswordResetResendRequestDto) = throw UnsupportedOperationException()
                    override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequestDto) = throw UnsupportedOperationException()
                    override suspend fun logout(request: LogoutRequestDto) = throw UnsupportedOperationException()
                    override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> {
                        refreshCalls++
                        val tokenSuffix = refreshCalls + 1
                        return Response.success(
                            RefreshResponseDto(
                                accessToken = "new-access-$tokenSuffix",
                                refreshToken = "refresh-$tokenSuffix",
                                tokenType = "Bearer",
                                expiresIn = 1800L,
                                refreshExpiresIn = 86400L
                            )
                        )
                    }
                }
            },
            snapshotProvider = { AuthSessionStore.snapshotOrNull(nowMillis) },
            nowMillisProvider = { nowMillis }
        )

        val putAuthHeaders = mutableListOf<String>()
        var putReturns401 = false
        var getCalls = 0
        val api = object : StubAssignmentApi() {
            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ): Response<TransactionWalletDto> {
                putAuthHeaders.add(authorization)
                return if (putReturns401) {
                    Response.error(401, "unauthorized".toResponseBody())
                } else {
                    Response.success(TransactionWalletDto(105L, true, 10L, "Ví", "CASH", true, false))
                }
            }

            override suspend fun getTransactionWallet(authorization: String, transactionId: Long): Response<TransactionWalletDto> {
                getCalls++
                return if (getCalls == 1) {
                    Response.error(401, "expired".toResponseBody())
                } else {
                    Response.success(TransactionWalletDto(105L, true, 10L, "Ví", "CASH", true, false))
                }
            }
        }

        val repo = RemoteTransactionWalletRepository(
            api = api,
            sessionProvider = { AuthSessionStore.snapshotOrNull(nowMillis) },
            sessionRefresher = { stale -> coordinator.refresh(stale) },
            nowMillisProvider = { nowMillis }
        )

        // Pre-call refresh rotates token before sending PUT; GET also performs bounded 1 retry on 401
        val ok = repo.assignWallet(105L, 10L)
        assertTrue(ok is TransactionWalletResult.Success)
        assertEquals(listOf("Bearer new-access-2"), putAuthHeaders)
        assertEquals(2, getCalls)
        assertEquals(2, refreshCalls)

        // Even if server rejects PUT with 401, PUT must NOT be auto-retried
        putAuthHeaders.clear()
        putReturns401 = true
        val unauthorizedPut = repo.assignWallet(105L, 10L)
        assertEquals(TransactionWalletResult.AuthenticationRequired, unauthorizedPut)
        assertEquals(1, putAuthHeaders.size)
        assertEquals(2, refreshCalls)
    }

    // 18
    @Test
    fun sessionLogoutOrAccountSwitchDuringInFlightMutationDiscardsResultAndSkipsBalanceInvalidation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var invalidated = 0

        val api = object : StubAssignmentApi() {
            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ): Response<TransactionWalletDto> {
                entered.complete(Unit)
                gate.await()
                return Response.success(TransactionWalletDto(105L, true, 10L, "Ví A", "CASH", true, false))
            }
        }
        val repo = RemoteTransactionWalletRepository(api, { currentSession }, null, onBalancesInvalidated = { invalidated++ })

        val deferred = async { repo.assignWallet(105L, 10L) }
        entered.await()

        // Switch account while PUT is in-flight
        currentSession = session202
        gate.complete(Unit)

        assertEquals(TransactionWalletResult.SessionChanged, deferred.await())
        assertEquals(0, invalidated)
        assertEquals(RemoteTransactionWalletState.Idle, repo.state)
    }

    // 19
    @Test
    fun assignmentOperationsNeverTouchLocalTransactionStoreOrFinanceStore() = runBlocking {
        val (_, localTx, localFinance) = setupTestLocalStores()
        val walletsBefore = localFinance.state.wallets.toList()
        val assignmentsBefore = localFinance.state.assignments.toMap()
        val txBefore = localTx.transactions.toList()

        val api = object : StubAssignmentApi() {
            override suspend fun getTransactionWallet(authorization: String, transactionId: Long) =
                Response.success(TransactionWalletDto(105L, true, 10L, "Ví", "CASH", true, false))

            override suspend fun assignTransactionWallet(
                authorization: String,
                transactionId: Long,
                request: AssignTransactionWalletRequestDto
            ) = Response.success(TransactionWalletDto(105L, true, 10L, "Ví", "CASH", true, false))

            override suspend fun unassignTransactionWallet(authorization: String, transactionId: Long) =
                Response.success(204, Unit)
        }
        val repo = RemoteTransactionWalletRepository(api) { currentSession }
        repo.getAssignment(105L)
        repo.assignWallet(105L, 10L)
        repo.unassignWallet(105L)

        assertEquals(walletsBefore, localFinance.state.wallets)
        assertEquals(assignmentsBefore, localFinance.state.assignments)
        assertEquals(txBefore, localTx.transactions)
        assertEquals(0, localFinance.assignTransactionCallCount)
        assertEquals(0, localTx.insertCallCount)
        assertEquals(0, localTx.saveCallCount)
        assertEquals(0, localTx.deleteCallCount)
    }
}
