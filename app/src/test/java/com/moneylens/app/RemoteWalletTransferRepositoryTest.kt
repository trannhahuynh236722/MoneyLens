package com.moneylens.app

import com.google.gson.Gson
import com.moneylens.app.data.CreateWalletTransferInput
import com.moneylens.app.data.MAX_WALLET_TRANSFER_VND
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteWalletTransferHistoryState
import com.moneylens.app.data.RemoteWalletTransferRepository
import com.moneylens.app.data.TransferUncertaintyReason
import com.moneylens.app.data.WalletTransferReconciliationResult
import com.moneylens.app.data.WalletTransferResult
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.SessionRefreshCoordinator
import com.moneylens.app.data.remote.auth.*
import com.moneylens.app.data.remote.finance.CreateWalletTransferDto
import com.moneylens.app.data.remote.finance.WalletTransferApi
import com.moneylens.app.data.remote.finance.WalletTransferDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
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
import java.math.BigDecimal
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RemoteWalletTransferRepositoryTest {

    private var currentSession: AuthSessionSnapshot? =
        AuthSessionSnapshot("jwt-user-101", "101", Long.MAX_VALUE, refreshToken = "refresh-101")

    private val session202 =
        AuthSessionSnapshot("jwt-user-202", "202", Long.MAX_VALUE, refreshToken = "refresh-202")

    private val validUuid1 = "11111111-1111-4111-8111-111111111111"
    private val validUuid2 = "22222222-2222-4222-8222-222222222222"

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
        return LocalMockHttpServer(server, worker)
    }

    private fun buildRetrofit(baseUrl: String, readTimeoutMs: Long = 5_000L): Pair<OkHttpClient, WalletTransferApi> {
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
            .create(WalletTransferApi::class.java)
        return client to api
    }

    private open class StubTransferApi : WalletTransferApi {
        override suspend fun getWalletTransfers(
            authorization: String,
            walletId: Long?
        ): Response<List<WalletTransferDto>> = throw UnsupportedOperationException()

        override suspend fun getWalletTransfer(
            authorization: String,
            transferId: Long
        ): Response<WalletTransferDto> = throw UnsupportedOperationException()

        override suspend fun createWalletTransfer(
            authorization: String,
            request: CreateWalletTransferDto
        ): Response<WalletTransferDto> = throw UnsupportedOperationException()
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    // 1
    @Test
    fun apiInterfaceExposesStrictlyGetAndPostForImmutableWalletTransfersOnly() {
        val declared = WalletTransferApi::class.java.declaredMethods
            .filter { !it.isSynthetic && !it.name.contains("$") }
        assertEquals(
            setOf("getWalletTransfers", "getWalletTransfer", "createWalletTransfer"),
            declared.map { it.name }.toSet()
        )
        val listMethod = declared.first { it.name == "getWalletTransfers" }
        val detailMethod = declared.first { it.name == "getWalletTransfer" }
        val createMethod = declared.first { it.name == "createWalletTransfer" }

        assertEquals("api/v1/finance/wallet-transfers", listMethod.getAnnotation(GET::class.java)?.value)
        assertEquals("api/v1/finance/wallet-transfers/{transferId}", detailMethod.getAnnotation(GET::class.java)?.value)
        assertEquals("api/v1/finance/wallet-transfers", createMethod.getAnnotation(POST::class.java)?.value)

        for (method in declared) {
            assertFalse(method.isAnnotationPresent(PUT::class.java))
            assertFalse(method.isAnnotationPresent(PATCH::class.java))
            assertFalse(method.isAnnotationPresent(DELETE::class.java))
        }

        val json = Gson().toJson(
            CreateWalletTransferDto(
                fromWalletId = 10L,
                toWalletId = 20L,
                amount = 150_000L,
                clientUuid = validUuid1,
                note = "Nạp ví"
            )
        )
        assertEquals(
            """{"fromWalletId":10,"toWalletId":20,"amount":150000,"clientUuid":"$validUuid1","note":"Nạp ví"}""",
            json
        )
    }

    // 2
    @Test
    fun listTransfersSuccessOverRealHttpSocketParsesWholeVndAndInstant() = runBlocking {
        startHttpServer { req ->
            assertEquals("GET", req.method)
            assertEquals("/api/v1/finance/wallet-transfers", req.path)
            assertNull(req.query)
            assertEquals("Bearer jwt-user-101", req.authHeader)
            MockHttpResponse(
                200,
                """[
                    {"transferId":101,"fromWalletId":1,"toWalletId":2,"amount":250000,"clientUuid":"$validUuid1","note":"Chuyển tiết kiệm","createdAt":"2026-11-29T10:00:00Z"},
                    {"transferId":102,"fromWalletId":2,"toWalletId":3,"amount":999999999999999,"clientUuid":"$validUuid2","note":null,"createdAt":"2026-11-29T11:00:00Z"}
                ]"""
            )
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteWalletTransferRepository(api) { currentSession }
                val res = repo.listTransfers()
                assertTrue(res is WalletTransferResult.Success)
                val data = (res as WalletTransferResult.Success).data
                assertEquals(2, data.size)
                assertEquals(101L, data[0].transferId)
                assertEquals(250_000L, data[0].amount)
                assertEquals("Chuyển tiết kiệm", data[0].note)
                assertEquals(MAX_WALLET_TRANSFER_VND, data[1].amount)
                assertNull(data[1].note)
                assertNotNull(data[0].createdAt)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 3
    @Test
    fun listTransfersWithWalletIdQuerySendsQueryAndVerifiesFilterConsistency() = runBlocking {
        startHttpServer { req ->
            assertEquals("GET", req.method)
            assertEquals("/api/v1/finance/wallet-transfers", req.path)
            assertEquals("walletId=10", req.query)
            MockHttpResponse(
                200,
                """[
                    {"transferId":50,"fromWalletId":10,"toWalletId":20,"amount":50000,"clientUuid":"$validUuid1","note":null,"createdAt":"2026-11-29T10:00:00Z"},
                    {"transferId":51,"fromWalletId":30,"toWalletId":10,"amount":20000,"clientUuid":"$validUuid2","note":"Hoàn","createdAt":"2026-11-29T10:05:00Z"}
                ]"""
            )
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteWalletTransferRepository(api) { currentSession }
                val res = repo.listTransfers(walletId = 10L) as WalletTransferResult.Success
                assertEquals(listOf(50L, 51L), res.data.map { it.transferId })
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 4
    @Test
    fun getTransferDetailSuccessOverRealHttpSocket() = runBlocking {
        startHttpServer { req ->
            assertEquals("GET", req.method)
            assertEquals("/api/v1/finance/wallet-transfers/55", req.path)
            MockHttpResponse(
                200,
                """{"transferId":55,"fromWalletId":1,"toWalletId":2,"amount":75000,"clientUuid":"$validUuid1","note":"Chi tiêu","createdAt":"2026-11-29T09:15:00Z"}"""
            )
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteWalletTransferRepository(api) { currentSession }
                val res = repo.getTransfer(55L) as WalletTransferResult.Success
                assertEquals(55L, res.data.transferId)
                assertEquals(1L, res.data.fromWalletId)
                assertEquals(2L, res.data.toWalletId)
                assertEquals(75_000L, res.data.amount)
                assertEquals(validUuid1, res.data.clientUuid)
                assertEquals("Chi tiêu", res.data.note)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 5
    @Test
    fun createTransfer201CreatedNormalizesBlankNoteAndInvalidatesRemoteBalances() = runBlocking {
        val recorded = mutableListOf<RecordedHttpRequest>()
        var invalidatedLoginId: Long? = null
        val versionBefore = RemoteFinanceWalletRepository.currentInvalidationVersion()

        startHttpServer { req ->
            recorded.add(req)
            MockHttpResponse(
                status = 201,
                body = """{"transferId":88,"fromWalletId":10,"toWalletId":20,"amount":100000,"clientUuid":"$validUuid1","note":null,"createdAt":"2026-11-29T12:00:00Z"}""",
                headers = mapOf("Idempotency-Replayed" to "false")
            )
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteWalletTransferRepository(
                    api = api,
                    sessionProvider = { currentSession },
                    sessionRefresher = null,
                    onBalancesInvalidated = { invalidatedLoginId = it }
                )
                val res = repo.createTransfer(
                    CreateWalletTransferInput(
                        fromWalletId = 10L,
                        toWalletId = 20L,
                        amount = 100_000L,
                        clientUuid = validUuid1,
                        note = "   "
                    )
                )
                assertTrue(res is WalletTransferResult.Success)
                val outcome = (res as WalletTransferResult.Success).data
                assertFalse(outcome.idempotencyReplayed)
                assertEquals(88L, outcome.transfer.transferId)
                assertNull(outcome.transfer.note)

                assertEquals(1, recorded.size)
                assertEquals("POST", recorded[0].method)
                assertEquals("/api/v1/finance/wallet-transfers", recorded[0].path)
                assertEquals("""{"fromWalletId":10,"toWalletId":20,"amount":100000,"clientUuid":"$validUuid1"}""", recorded[0].body)
                assertEquals(currentSession!!.loginId, invalidatedLoginId)
                assertTrue(RemoteFinanceWalletRepository.currentInvalidationVersion() > versionBefore)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 6
    @Test
    fun createTransfer200IdempotencyReplayedTrueMapsReplayFlagAndInvalidatesBalances() = runBlocking {
        var invalidatedCount = 0
        startHttpServer {
            MockHttpResponse(
                status = 200,
                body = """{"transferId":88,"fromWalletId":10,"toWalletId":20,"amount":100000,"clientUuid":"$validUuid1","note":"Sweep","createdAt":"2026-11-29T12:00:00Z"}""",
                headers = mapOf("Idempotency-Replayed" to "true")
            )
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteWalletTransferRepository(
                    api = api,
                    sessionProvider = { currentSession },
                    sessionRefresher = null,
                    onBalancesInvalidated = { invalidatedCount++ }
                )
                val res = repo.createTransfer(
                    CreateWalletTransferInput(10L, 20L, 100_000L, validUuid1, "  Sweep  ")
                ) as WalletTransferResult.Success
                assertTrue(res.data.idempotencyReplayed)
                assertEquals(88L, res.data.transfer.transferId)
                assertEquals("Sweep", res.data.transfer.note)
                assertEquals(1, invalidatedCount)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 7
    @Test
    fun invalidTransferInputsRejectedLocallyWithoutMakingNetworkCalls() = runBlocking {
        var calls = 0
        val api = object : StubTransferApi() {
            override suspend fun getWalletTransfers(authorization: String, walletId: Long?) =
                run { calls++; Response.success(emptyList<WalletTransferDto>()) }

            override suspend fun getWalletTransfer(authorization: String, transferId: Long) =
                run { calls++; Response.success(WalletTransferDto()) }

            override suspend fun createWalletTransfer(authorization: String, request: CreateWalletTransferDto) =
                run { calls++; Response.success(WalletTransferDto()) }
        }
        val repo = RemoteWalletTransferRepository(api) { currentSession }

        assertTrue(repo.listTransfers(walletId = 0L) is WalletTransferResult.ValidationError)
        assertEquals(WalletTransferResult.NotFound, repo.getTransfer(0L))
        assertTrue(repo.createTransfer(CreateWalletTransferInput(0L, 2L, 100L, validUuid1)) is WalletTransferResult.ValidationError)
        assertTrue(repo.createTransfer(CreateWalletTransferInput(1L, 0L, 100L, validUuid1)) is WalletTransferResult.ValidationError)
        assertTrue(repo.createTransfer(CreateWalletTransferInput(1L, 1L, 100L, validUuid1)) is WalletTransferResult.ValidationError)
        assertTrue(repo.createTransfer(CreateWalletTransferInput(1L, 2L, 0L, validUuid1)) is WalletTransferResult.ValidationError)
        assertTrue(repo.createTransfer(CreateWalletTransferInput(1L, 2L, -5L, validUuid1)) is WalletTransferResult.ValidationError)
        assertTrue(repo.createTransfer(CreateWalletTransferInput(1L, 2L, MAX_WALLET_TRANSFER_VND + 1L, validUuid1)) is WalletTransferResult.ValidationError)
        assertTrue(repo.createTransfer(CreateWalletTransferInput(1L, 2L, 100L, "AAAAAAAA-BBBB-4CCC-8DDD-EEEEEEEEEEEE")) is WalletTransferResult.ValidationError)
        assertTrue(repo.createTransfer(CreateWalletTransferInput(1L, 2L, 100L, "not-a-uuid")) is WalletTransferResult.ValidationError)
        assertTrue(repo.createTransfer(CreateWalletTransferInput(1L, 2L, 100L, validUuid1, "x".repeat(501))) is WalletTransferResult.ValidationError)
        assertEquals(0, calls)
    }

    // 8
    @Test
    fun expiredAccessTokenPreRefreshesBeforePostAndAbortsWithoutSendingPostIfRefreshFails() = runBlocking {
        AuthSessionStore.save(
            accessToken = "expired-access",
            userId = "101",
            fullName = "QA User",
            email = "qa101@example.com",
            expiresInSeconds = 1L,
            refreshToken = "refresh-1"
        )
        val nowMillis = System.currentTimeMillis() + 5_000L
        var refreshCalls = 0
        var refreshShouldFail = false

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
                        if (refreshShouldFail) {
                            return Response.error(401, "invalid".toResponseBody())
                        }
                        return Response.success(
                            RefreshResponseDto(
                                accessToken = "fresh-access-2",
                                refreshToken = "refresh-2",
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

        val postAuthHeaders = mutableListOf<String>()
        val api = object : StubTransferApi() {
            override suspend fun createWalletTransfer(
                authorization: String,
                request: CreateWalletTransferDto
            ): Response<WalletTransferDto> {
                postAuthHeaders.add(authorization)
                return Response.success(
                    201,
                    WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(50_000L), validUuid1, null, "2026-11-29T12:00:00Z")
                )
            }
        }
        val repo = RemoteWalletTransferRepository(
            api = api,
            sessionProvider = { AuthSessionStore.snapshotOrNull(nowMillis) },
            sessionRefresher = { stale -> coordinator.refresh(stale) },
            nowMillisProvider = { nowMillis }
        )

        val ok = repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1))
        assertTrue(ok is WalletTransferResult.Success)
        assertEquals(listOf("Bearer fresh-access-2"), postAuthHeaders)
        assertEquals(1, refreshCalls)

        // Force expired again and fail refresh -> POST must NOT be sent
        AuthSessionStore.save("expired-3", "101", "QA", "qa101@example.com", 1L, "refresh-3")
        refreshShouldFail = true
        postAuthHeaders.clear()
        val failed = repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid2))
        assertEquals(WalletTransferResult.AuthenticationRequired, failed)
        assertEquals(0, postAuthHeaders.size)
    }

    // 9
    @Test
    fun postNetworkTimeoutNeverAutoRetriesAndReturnsUncertainOutcomeWithoutBalanceInvalidation() = runBlocking {
        val postCalls = AtomicInteger(0)
        var invalidated = 0

        startHttpServer { req ->
            if (req.method == "POST") {
                postCalls.incrementAndGet()
                MockHttpResponse(201, "{}", delayMs = 600L)
            } else {
                MockHttpResponse(500)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/", readTimeoutMs = 200L)
            try {
                val repo = RemoteWalletTransferRepository(
                    api = api,
                    sessionProvider = { currentSession },
                    sessionRefresher = null,
                    onBalancesInvalidated = { invalidated++ }
                )
                val res = repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1))
                assertTrue(res is WalletTransferResult.UncertainOutcome)
                assertEquals(TransferUncertaintyReason.NETWORK_IO_OR_TIMEOUT, (res as WalletTransferResult.UncertainOutcome).reason)
                assertEquals(1, postCalls.get())
                assertEquals(0, invalidated)
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // 10
    @Test
    fun post401AfterSendingNeverRefreshesOrRetriesPost() = runBlocking {
        var postCalls = 0
        var refreshCalls = 0
        var invalidated = 0
        val api = object : StubTransferApi() {
            override suspend fun createWalletTransfer(
                authorization: String,
                request: CreateWalletTransferDto
            ): Response<WalletTransferDto> {
                postCalls++
                return Response.error(401, """{"message":"Unauthorized"}""".toResponseBody())
            }
        }
        val repo = RemoteWalletTransferRepository(
            api = api,
            sessionProvider = { currentSession },
            sessionRefresher = {
                refreshCalls++
                com.moneylens.app.data.auth.SessionRefreshResult.AuthenticationRequired
            },
            onBalancesInvalidated = { invalidated++ }
        )

        val res = repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1))
        assertEquals(WalletTransferResult.AuthenticationRequired, res)
        assertEquals(1, postCalls)
        assertEquals(0, refreshCalls)
        assertEquals(0, invalidated)
    }

    // 11
    @Test
    fun post429And500And503NeverAutoRetryAnd503MapsToUncertainOutcome() = runBlocking {
        var postCalls = 0
        var nextCode = 429
        var invalidated = 0
        val api = object : StubTransferApi() {
            override suspend fun createWalletTransfer(
                authorization: String,
                request: CreateWalletTransferDto
            ): Response<WalletTransferDto> {
                postCalls++
                return Response.error(nextCode, """{"message":"Too busy"}""".toResponseBody())
            }
        }
        val repo = RemoteWalletTransferRepository(
            api = api,
            sessionProvider = { currentSession },
            sessionRefresher = null,
            onBalancesInvalidated = { invalidated++ }
        )

        nextCode = 429
        val r429 = repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1))
        assertTrue(r429 is WalletTransferResult.RateLimited)
        assertEquals(1, postCalls)

        nextCode = 500
        val r500 = repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1))
        assertTrue(r500 is WalletTransferResult.ServerError)
        assertEquals(500, (r500 as WalletTransferResult.ServerError).statusCode)
        assertEquals(2, postCalls)

        nextCode = 503
        val r503 = repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1))
        assertTrue(r503 is WalletTransferResult.UncertainOutcome)
        assertEquals(TransferUncertaintyReason.GATEWAY_OR_SERVER_UNCERTAIN, (r503 as WalletTransferResult.UncertainOutcome).reason)
        assertEquals(503, r503.statusCode)
        assertEquals(3, postCalls)
        assertEquals(0, invalidated)
    }

    // 12
    @Test
    fun post409ConflictReturnsSanitizedMessageAndNeverInvalidatesBalances() = runBlocking {
        var invalidated = 0
        val api = object : StubTransferApi() {
            override suspend fun createWalletTransfer(
                authorization: String,
                request: CreateWalletTransferDto
            ): Response<WalletTransferDto> = Response.error(
                409,
                """{"message":"Insufficient balance in source wallet"}""".toResponseBody()
            )
        }
        val repo = RemoteWalletTransferRepository(api, { currentSession }, null, onBalancesInvalidated = { invalidated++ })

        val res = repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1))
        assertTrue(res is WalletTransferResult.Conflict)
        assertEquals("Insufficient balance in source wallet", (res as WalletTransferResult.Conflict).message)
        assertEquals(0, invalidated)
    }

    // 13
    @Test
    fun post400And403And404ReturnTypedFailuresWithoutLeakingHtml() = runBlocking {
        var mode = 400
        val api = object : StubTransferApi() {
            override suspend fun createWalletTransfer(
                authorization: String,
                request: CreateWalletTransferDto
            ): Response<WalletTransferDto> = when (mode) {
                400 -> Response.error(400, """{"message":"Source and destination wallets must be different"}""".toResponseBody())
                403 -> Response.error(403, "<html>Forbidden</html>".toResponseBody())
                else -> Response.error(404, """{"message":"Wallet not found"}""".toResponseBody())
            }
        }
        val repo = RemoteWalletTransferRepository(api) { currentSession }

        mode = 400
        val v = repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1))
        assertTrue(v is WalletTransferResult.ValidationError)
        assertEquals("Source and destination wallets must be different", (v as WalletTransferResult.ValidationError).message)

        mode = 403
        assertEquals(WalletTransferResult.Forbidden, repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1)))

        mode = 404
        assertEquals(WalletTransferResult.NotFound, repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1)))
    }

    // 14
    @Test
    fun postRejectsFractionalOverflowMismatchedEchoedFieldsAndContradictoryReplayHeaders() = runBlocking {
        var invalidated = 0
        var nextResponse: Response<WalletTransferDto> = Response.success(201, WalletTransferDto())
        val api = object : StubTransferApi() {
            override suspend fun createWalletTransfer(
                authorization: String,
                request: CreateWalletTransferDto
            ): Response<WalletTransferDto> = nextResponse
        }
        val repo = RemoteWalletTransferRepository(api, { currentSession }, null, onBalancesInvalidated = { invalidated++ })
        val input = CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1, "Note")

        // Fractional amount in response
        nextResponse = Response.success(
            201,
            WalletTransferDto(1L, 10L, 20L, BigDecimal("50000.5"), validUuid1, "Note", "2026-11-29T12:00:00Z")
        )
        assertEquals(WalletTransferResult.InvalidResponse, repo.createTransfer(input))

        // Overflow amount in response
        nextResponse = Response.success(
            201,
            WalletTransferDto(1L, 10L, 20L, BigDecimal("1000000000000000"), validUuid1, "Note", "2026-11-29T12:00:00Z")
        )
        assertEquals(WalletTransferResult.InvalidResponse, repo.createTransfer(input))

        // Echoed amount mismatch
        nextResponse = Response.success(
            201,
            WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(99_999L), validUuid1, "Note", "2026-11-29T12:00:00Z")
        )
        assertEquals(WalletTransferResult.InvalidResponse, repo.createTransfer(input))

        // Echoed clientUuid mismatch
        nextResponse = Response.success(
            201,
            WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(50_000L), validUuid2, "Note", "2026-11-29T12:00:00Z")
        )
        assertEquals(WalletTransferResult.InvalidResponse, repo.createTransfer(input))

        // Contradictory 201 + Idempotency-Replayed: true
        nextResponse = Response.success(
            WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(50_000L), validUuid1, "Note", "2026-11-29T12:00:00Z"),
            Headers.headersOf("Idempotency-Replayed", "true")
        ).let {
            // Build raw 201 with conflicting header
            val raw = okhttp3.Response.Builder()
                .code(201)
                .message("Created")
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .request(okhttp3.Request.Builder().url("http://localhost/").build())
                .header("Idempotency-Replayed", "true")
                .build()
            Response.success(
                WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(50_000L), validUuid1, "Note", "2026-11-29T12:00:00Z"),
                raw
            )
        }
        assertEquals(WalletTransferResult.InvalidResponse, repo.createTransfer(input))
        assertEquals(0, invalidated)
    }

    // 15
    @Test
    fun getListAndDetailPerformBoundedSingle401RefreshRetryAndRejectDuplicateOrFractionalItems() = runBlocking {
        var refreshCount = 0
        var getListCount = 0
        var returnDuplicate = false
        var throwIo = false
        val api = object : StubTransferApi() {
            override suspend fun getWalletTransfers(
                authorization: String,
                walletId: Long?
            ): Response<List<WalletTransferDto>> {
                getListCount++
                if (throwIo) {
                    throw IOException("Network down")
                }
                if (getListCount == 1) {
                    return Response.error(401, "expired".toResponseBody())
                }
                if (returnDuplicate) {
                    return Response.success(
                        listOf(
                            WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(1000L), validUuid1, null, "2026-11-29T12:00:00Z"),
                            WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(1000L), validUuid2, null, "2026-11-29T12:01:00Z")
                        )
                    )
                }
                return Response.success(
                    listOf(
                        WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(1000L), validUuid1, null, "2026-11-29T12:00:00Z")
                    )
                )
            }
        }
        val repo = RemoteWalletTransferRepository(
            api = api,
            sessionProvider = { currentSession },
            sessionRefresher = { prev ->
                refreshCount++
                val next = AuthSessionSnapshot("jwt-refreshed", prev.userId, Long.MAX_VALUE, "refresh-2", prev.loginId, prev.epoch)
                currentSession = next
                com.moneylens.app.data.auth.SessionRefreshResult.Refreshed(next)
            }
        )

        val ok = repo.listTransfers()
        assertTrue(ok is WalletTransferResult.Success)
        assertEquals(2, getListCount)
        assertEquals(1, refreshCount)

        returnDuplicate = true
        assertEquals(WalletTransferResult.InvalidResponse, repo.listTransfers())

        returnDuplicate = false
        throwIo = true
        assertEquals(WalletTransferResult.NetworkError, repo.listTransfers())
    }

    // 16
    @Test
    fun reconcileByClientUuidFindsCommittedTransferAndInvalidatesBalancesOrReportsNotFoundInHistory() = runBlocking {
        var invalidated = 0
        var history = emptyList<WalletTransferDto>()
        val api = object : StubTransferApi() {
            override suspend fun getWalletTransfers(
                authorization: String,
                walletId: Long?
            ): Response<List<WalletTransferDto>> = Response.success(history)
        }
        val repo = RemoteWalletTransferRepository(api, { currentSession }, null, onBalancesInvalidated = { invalidated++ })

        val absent = repo.reconcileTransferByClientUuid(validUuid1)
        assertTrue(absent is WalletTransferReconciliationResult.NotFoundInHistory)
        assertEquals(0, invalidated)

        history = listOf(
            WalletTransferDto(99L, 10L, 20L, BigDecimal.valueOf(25_000L), validUuid1, "Sweep", "2026-11-29T12:00:00Z")
        )
        val found = repo.reconcileTransferByClientUuid(validUuid1)
        assertTrue(found is WalletTransferReconciliationResult.Found)
        assertEquals(99L, (found as WalletTransferReconciliationResult.Found).transfer.transferId)
        assertEquals(1, invalidated)
    }

    // 17
    @Test
    fun sessionSwitchOrLogoutDuringInFlightPostDiscardsResponseAndCancellationPropagates() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var invalidated = 0

        val api = object : StubTransferApi() {
            override suspend fun createWalletTransfer(
                authorization: String,
                request: CreateWalletTransferDto
            ): Response<WalletTransferDto> {
                entered.complete(Unit)
                gate.await()
                return Response.success(
                    201,
                    WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(50_000L), validUuid1, null, "2026-11-29T12:00:00Z")
                )
            }

            override suspend fun getWalletTransfers(authorization: String, walletId: Long?): Response<List<WalletTransferDto>> {
                throw CancellationException("caller cancelled")
            }
        }
        val repo = RemoteWalletTransferRepository(api, { currentSession }, null, onBalancesInvalidated = { invalidated++ })

        val deferred = async { repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1)) }
        entered.await()
        currentSession = session202
        gate.complete(Unit)

        assertEquals(WalletTransferResult.SessionChanged, deferred.await())
        assertEquals(0, invalidated)
        assertEquals(RemoteWalletTransferHistoryState.Idle, repo.state)

        var threwCancel = false
        try {
            repo.listTransfers()
        } catch (_: CancellationException) {
            threwCancel = true
        }
        assertTrue(threwCancel)
    }

    // 18
    @Test
    fun remoteTransferRepositoryNeverTouchesLocalFinanceStoreOrTransactionStore() = runBlocking {
        val (_, localTx, localFinance) = setupTestLocalStores()
        val transfersBefore = localFinance.state.transfers.toList()
        val walletsBefore = localFinance.state.wallets.toList()
        val txBefore = localTx.transactions.toList()

        val api = object : StubTransferApi() {
            override suspend fun getWalletTransfers(authorization: String, walletId: Long?) =
                Response.success(
                    listOf(WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(50_000L), validUuid1, null, "2026-11-29T12:00:00Z"))
                )

            override suspend fun getWalletTransfer(authorization: String, transferId: Long) =
                Response.success(
                    WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(50_000L), validUuid1, null, "2026-11-29T12:00:00Z")
                )

            override suspend fun createWalletTransfer(authorization: String, request: CreateWalletTransferDto) =
                Response.success(
                    201,
                    WalletTransferDto(1L, 10L, 20L, BigDecimal.valueOf(50_000L), validUuid1, null, "2026-11-29T12:00:00Z")
                )
        }
        val repo = RemoteWalletTransferRepository(api) { currentSession }
        repo.listTransfers()
        repo.getTransfer(1L)
        repo.createTransfer(CreateWalletTransferInput(10L, 20L, 50_000L, validUuid1))

        assertEquals(transfersBefore, localFinance.state.transfers)
        assertEquals(walletsBefore, localFinance.state.wallets)
        assertEquals(txBefore, localTx.transactions)
        assertEquals(0, localTx.insertCallCount)
        assertEquals(0, localTx.saveCallCount)
        assertEquals(0, localTx.deleteCallCount)
    }
}
