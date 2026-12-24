package com.moneylens.app

import com.google.gson.JsonParser
import com.moneylens.app.data.RemoteCategoryMutationInput
import com.moneylens.app.data.RemoteCategoryMutationResult
import com.moneylens.app.data.RemoteCategoryOwnership
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategoryRepository
import com.moneylens.app.data.RemoteFinanceCategoryState
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.SessionRefreshCoordinator
import com.moneylens.app.data.remote.auth.*
import com.moneylens.app.data.remote.finance.ArchiveCategoryDto
import com.moneylens.app.data.remote.finance.CreateCategoryDto
import com.moneylens.app.data.remote.finance.FinanceCategoryApi
import com.moneylens.app.data.remote.finance.FinanceCategoryDto
import com.moneylens.app.data.remote.finance.UpdateCategoryDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class RemoteFinanceCategoryRepositoryTest {

    private var currentSession: AuthSessionSnapshot? =
        AuthSessionSnapshot("jwt-user-101", "101", Long.MAX_VALUE)

    private val systemDto = FinanceCategoryDto(
        categoryId = 10L,
        ownership = "SYSTEM",
        systemCategory = true,
        name = "Ăn uống hệ thống",
        type = "EXPENSE",
        iconKey = "food",
        colorHex = "#ffe9cf",
        defaultCategory = true,
        active = true,
        archived = false
    )

    private val personalDto = FinanceCategoryDto(
        categoryId = 21L,
        ownership = "USER",
        systemCategory = false,
        name = "Cà phê riêng",
        type = "EXPENSE",
        iconKey = "coffee_custom_unsupported",
        colorHex = "#E3F1FF",
        defaultCategory = false,
        active = true,
        archived = false
    )

    private val archivedIncomeDto = FinanceCategoryDto(
        categoryId = 22L,
        ownership = "USER",
        systemCategory = false,
        name = "Thưởng cũ",
        type = "INCOME",
        iconKey = null,
        colorHex = null,
        defaultCategory = false,
        active = false,
        archived = true
    )

    private open class StubCategoryApi : FinanceCategoryApi {
        override suspend fun getCategories(
            authorization: String,
            type: String?,
            includeArchived: Boolean?
        ): Response<List<FinanceCategoryDto>> = throw UnsupportedOperationException()

        override suspend fun createCategory(
            authorization: String,
            request: CreateCategoryDto
        ): Response<FinanceCategoryDto> = throw UnsupportedOperationException()

        override suspend fun updateCategory(
            authorization: String,
            categoryId: Long,
            request: UpdateCategoryDto
        ): Response<FinanceCategoryDto> = throw UnsupportedOperationException()

        override suspend fun archiveCategory(
            authorization: String,
            categoryId: Long,
            request: ArchiveCategoryDto
        ): Response<FinanceCategoryDto> = throw UnsupportedOperationException()
    }

    private fun repository(
        call: suspend (String, String?, Boolean?) -> Response<List<FinanceCategoryDto>>
    ): RemoteFinanceCategoryRepository {
        val api = object : StubCategoryApi() {
            override suspend fun getCategories(
                authorization: String,
                type: String?,
                includeArchived: Boolean?
            ): Response<List<FinanceCategoryDto>> = call(authorization, type, includeArchived)
        }
        return RemoteFinanceCategoryRepository(api) { currentSession }
    }

    private fun buildRetrofit(baseUrl: String, readTimeoutMs: Long = 5000L): Pair<OkHttpClient, FinanceCategoryApi> {
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(1500L, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .build()
        val api = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(FinanceCategoryApi::class.java)
        return client to api
    }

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

    private fun startHttpServer(
        handler: (method: String, path: String, query: String?, authHeader: String?) -> Triple<Int, String, Long>
    ): LocalMockHttpServer = startBodyHttpServer { method, path, query, authHeader, _ ->
        handler(method, path, query, authHeader)
    }

    private fun startBodyHttpServer(
        handler: (method: String, path: String, query: String?, authHeader: String?, requestBody: String) -> Triple<Int, String, Long>
    ): LocalMockHttpServer {
        val server = ServerSocket(0)
        val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                socket.use { conn ->
                    val input = conn.getInputStream()
                    val headerLines = mutableListOf<String>()
                    val lineBytes = java.io.ByteArrayOutputStream()
                    while (true) {
                        val b = input.read()
                        if (b == -1) break
                        if (b == '\n'.code) {
                            val line = lineBytes.toString(StandardCharsets.US_ASCII.name()).trimEnd('\r')
                            lineBytes.reset()
                            if (line.isEmpty()) break
                            headerLines.add(line)
                        } else {
                            lineBytes.write(b)
                        }
                    }
                    val requestLine = headerLines.firstOrNull() ?: return@use
                    val parts = requestLine.split(" ")
                    val method = parts.getOrNull(0).orEmpty()
                    val fullTarget = parts.getOrNull(1).orEmpty()
                    val qIdx = fullTarget.indexOf('?')
                    val path = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
                    val query = if (qIdx >= 0) fullTarget.substring(qIdx + 1) else null

                    var authHeader: String? = null
                    var contentLength = 0
                    for (line in headerLines.drop(1)) {
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            authHeader = line.substringAfter(':').trim()
                        } else if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                    }

                    val bodyBytes = ByteArray(contentLength)
                    var readTotal = 0
                    while (readTotal < contentLength) {
                        val n = input.read(bodyBytes, readTotal, contentLength - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    val requestBody = String(bodyBytes, 0, readTotal, StandardCharsets.UTF_8)

                    val (status, body, delayMs) = handler(method, path, query, authHeader, requestBody)
                    if (delayMs > 0) {
                        try {
                            Thread.sleep(delayMs)
                        } catch (_: InterruptedException) {
                        }
                    }
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    val responseHead = buildString {
                        append("HTTP/1.1 ").append(status).append(" OK\r\n")
                        append("Content-Type: application/json; charset=utf-8\r\n")
                        append("Content-Length: ").append(bytes.size).append("\r\n")
                        append("Connection: close\r\n\r\n")
                    }.toByteArray(StandardCharsets.US_ASCII)
                    runCatching {
                        val out = conn.getOutputStream()
                        out.write(responseHead)
                        out.write(bytes)
                        out.flush()
                    }
                }
            }
        }
        return LocalMockHttpServer(server, worker)
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    @Test
    fun categoryApiExposesCrudMethods() {
        val declared = FinanceCategoryApi::class.java.declaredMethods
            .filter { !it.isSynthetic && !it.name.contains("$") }
            .map { it.name }
            .toSet()
        assertEquals(
            setOf("getCategories", "createCategory", "updateCategory", "archiveCategory"),
            declared
        )
    }

    @Test
    fun authenticatedHttpGetParsesSystemPersonalAndArchivedCategories() = runBlocking {
        var capturedMethod = ""
        var capturedPath = ""
        var capturedQuery: String? = null
        var capturedAuth: String? = null
        val payload = """
            [
              {
                "categoryId": 10,
                "ownership": "SYSTEM",
                "systemCategory": true,
                "name": "Ăn uống hệ thống",
                "type": "EXPENSE",
                "iconKey": "food",
                "colorHex": "#ffe9cf",
                "defaultCategory": true,
                "active": true,
                "archived": false
              },
              {
                "categoryId": 21,
                "ownership": "USER",
                "systemCategory": false,
                "name": "Cà phê riêng",
                "type": "EXPENSE",
                "iconKey": "custom_unknown_icon",
                "colorHex": "#E3F1FF",
                "defaultCategory": false,
                "active": true,
                "archived": false
              },
              {
                "categoryId": 22,
                "ownership": "USER",
                "systemCategory": false,
                "name": "Thưởng cũ",
                "type": "INCOME",
                "iconKey": null,
                "colorHex": null,
                "defaultCategory": false,
                "active": false,
                "archived": true
              }
            ]
        """.trimIndent()

        val server = startHttpServer { method, path, query, auth ->
            capturedMethod = method
            capturedPath = path
            capturedQuery = query
            capturedAuth = auth
            Triple(200, payload, 0L)
        }
        val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
        try {
            val repo = RemoteFinanceCategoryRepository(api) { currentSession }
            val result = repo.load()
            assertTrue(result is RemoteFinanceCategoryState.Success)
            val categories = (result as RemoteFinanceCategoryState.Success).categories

            assertEquals("GET", capturedMethod)
            assertEquals("/api/v1/finance/categories", capturedPath)
            assertEquals("includeArchived=true", capturedQuery)
            assertEquals("Bearer jwt-user-101", capturedAuth)
            assertEquals(3, categories.size)

            val sys = categories[0]
            assertEquals(10L, sys.categoryId)
            assertEquals(RemoteCategoryOwnership.SYSTEM, sys.ownership)
            assertTrue(sys.systemCategory)
            assertEquals("Ăn uống hệ thống", sys.name)
            assertEquals(RemoteCategoryType.EXPENSE, sys.type)
            assertEquals("food", sys.iconKey)
            assertEquals("#FFE9CF", sys.colorHex)
            assertTrue(sys.defaultCategory)
            assertTrue(sys.active)
            assertFalse(sys.archived)

            val own = categories[1]
            assertEquals(21L, own.categoryId)
            assertEquals(RemoteCategoryOwnership.USER, own.ownership)
            assertFalse(own.systemCategory)
            assertEquals("custom_unknown_icon", own.iconKey)

            val archived = categories[2]
            assertEquals(22L, archived.categoryId)
            assertEquals(RemoteCategoryType.INCOME, archived.type)
            assertNull(archived.iconKey)
            assertNull(archived.colorHex)
            assertFalse(archived.active)
            assertTrue(archived.archived)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            server.close()
        }
    }

    @Test
    fun emptyListReturnsSuccessAndDoesNotModifyLocalStores() = runBlocking {
        val (_, txStore, finStore) = setupTestLocalStores()
        val localCategoriesBefore = finStore.state.categories.toList()
        val localWalletsBefore = finStore.state.wallets.toList()

        val repo = repository { _, _, _ -> Response.success(emptyList()) }
        val result = repo.load()

        assertEquals(RemoteFinanceCategoryState.Success(emptyList()), result)
        assertEquals(localCategoriesBefore, finStore.state.categories)
        assertEquals(localWalletsBefore, finStore.state.wallets)
        assertEquals(0, txStore.insertCallCount)
        assertEquals(0, finStore.assignTransactionCallCount)
    }

    @Test
    fun missingJwtOrExpiredLegacySessionDoesNotCallNetwork() = runBlocking {
        currentSession = null
        var called = false
        val repoMissing = repository { _, _, _ ->
            called = true
            Response.success(emptyList())
        }
        assertEquals(RemoteFinanceCategoryState.AuthenticationRequired, repoMissing.load())
        assertFalse(called)

        AuthSessionStore.save("legacy-jwt", "101", "QA User", "qa@example.com", 30, refreshToken = null)
        AuthSessionStore.snapshotOrNull(Long.MAX_VALUE)
        var calledExpired = false
        val api = object : StubCategoryApi() {
            override suspend fun getCategories(
                authorization: String,
                type: String?,
                includeArchived: Boolean?
            ): Response<List<FinanceCategoryDto>> {
                calledExpired = true
                return Response.success(emptyList())
            }
        }
        val repoExpired = RemoteFinanceCategoryRepository(api)
        assertEquals(RemoteFinanceCategoryState.AuthenticationRequired, repoExpired.load())
        assertFalse(calledExpired)
    }

    @Test
    fun httpStatusCodesAreMappedExplicitlyWithoutLeakingErrorBodies() = runBlocking {
        val cases = listOf(
            400 to RemoteFinanceCategoryState.ValidationError(),
            401 to RemoteFinanceCategoryState.AuthenticationRequired,
            403 to RemoteFinanceCategoryState.Forbidden,
            404 to RemoteFinanceCategoryState.NotFound,
            500 to RemoteFinanceCategoryState.ServerError(500),
            503 to RemoteFinanceCategoryState.ServerError(503)
        )
        for ((code, expected) in cases) {
            val server = startHttpServer { _, _, _, _ ->
                Triple(code, """{"message":"SQLSTATE[42S22] secret details"}""", 0L)
            }
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteFinanceCategoryRepository(api) { currentSession }
                assertEquals(expected, repo.load())
            } finally {
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
                server.close()
            }
        }
    }

    @Test
    fun timeoutReturnsNetworkError() = runBlocking {
        val server = startHttpServer { _, _, _, _ ->
            Triple(200, "[]", 800L)
        }
        val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/", readTimeoutMs = 150L)
        try {
            val repo = RemoteFinanceCategoryRepository(api) { currentSession }
            assertEquals(RemoteFinanceCategoryState.NetworkError, repo.load())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            server.close()
        }
    }

    @Test
    fun connectionRefusedReturnsNetworkError() = runBlocking {
        val closedPort = ServerSocket(0).use { it.localPort }
        val (client, api) = buildRetrofit("http://127.0.0.1:$closedPort/")
        try {
            val repo = RemoteFinanceCategoryRepository(api) { currentSession }
            assertEquals(RemoteFinanceCategoryState.NetworkError, repo.load())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun malformedJsonAndInvalidDtoFieldsReturnInvalidResponse() = runBlocking {
        val server = startHttpServer { _, _, _, _ ->
            Triple(200, """[{"categoryId": "not-a-number"""", 0L)
        }
        val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
        try {
            val repo = RemoteFinanceCategoryRepository(api) { currentSession }
            assertEquals(RemoteFinanceCategoryState.InvalidResponse, repo.load())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            server.close()
        }

        val invalidDtos = listOf(
            systemDto.copy(categoryId = null),
            systemDto.copy(categoryId = 0L),
            systemDto.copy(ownership = "UNKNOWN"),
            systemDto.copy(ownership = "SYSTEM", systemCategory = false),
            systemDto.copy(name = "   "),
            systemDto.copy(type = "TRANSFER"),
            systemDto.copy(colorHex = "red"),
            systemDto.copy(active = true, archived = true),
            systemDto.copy(defaultCategory = null)
        )
        for (bad in invalidDtos) {
            val repo = repository { _, _, _ -> Response.success(listOf(bad)) }
            assertEquals(RemoteFinanceCategoryState.InvalidResponse, repo.load())
        }
    }

    @Test
    fun expiredAccessTokenRefreshesOnceAndRetriesGet() = runBlocking {
        var now = System.currentTimeMillis()
        AuthSessionStore.save(
            accessToken = "old-access",
            userId = "101",
            fullName = "QA 101",
            email = "qa101@example.com",
            expiresInSeconds = 10,
            refreshToken = "refresh-1"
        )
        now += 20_000L // expired access token with refreshToken available

        var refreshCalled = 0
        var getAuthHeader: String? = null

        val fakeAuthApi = object : AuthApi {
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
            override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> {
                refreshCalled++
                assertEquals("refresh-1", request.refreshToken)
                return Response.success(
                    RefreshResponseDto(
                        accessToken = "rotated-access",
                        refreshToken = "refresh-2",
                        tokenType = "Bearer",
                        expiresIn = 1800,
                        refreshExpiresIn = 604800
                    )
                )
            }
            override suspend fun logout(request: LogoutRequestDto) = throw UnsupportedOperationException()
        }
        val coordinator = SessionRefreshCoordinator(
            apiProvider = { fakeAuthApi },
            snapshotProvider = { AuthSessionStore.snapshotOrNull(now) },
            nowMillisProvider = { now }
        )
        val catApi = object : StubCategoryApi() {
            override suspend fun getCategories(
                authorization: String,
                type: String?,
                includeArchived: Boolean?
            ): Response<List<FinanceCategoryDto>> {
                getAuthHeader = authorization
                return Response.success(listOf(systemDto, personalDto, archivedIncomeDto))
            }
        }
        val repo = RemoteFinanceCategoryRepository(
            api = catApi,
            sessionProvider = { AuthSessionStore.snapshotOrNull(now) },
            sessionRefresher = { coordinator.refresh(it) },
            nowMillisProvider = { now }
        )

        val result = repo.load()
        assertTrue(result is RemoteFinanceCategoryState.Success)
        assertEquals(1, refreshCalled)
        assertEquals("Bearer rotated-access", getAuthHeader)
        assertEquals("rotated-access", AuthSessionStore.snapshotOrNull(now)?.accessToken)
    }

    @Test
    fun staleRefreshResponseCannotRestoreLoggedOutSession() = runBlocking {
        AuthSessionStore.save(
            accessToken = "access-1",
            userId = "101",
            fullName = "QA 101",
            email = "qa101@example.com",
            expiresInSeconds = 1800,
            refreshToken = "refresh-1"
        )
        val refreshStarted = CompletableDeferred<Unit>()
        val allowRefreshReturn = CompletableDeferred<Unit>()

        val fakeAuthApi = object : AuthApi {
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
            override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> {
                refreshStarted.complete(Unit)
                allowRefreshReturn.await()
                return Response.success(
                    RefreshResponseDto(
                        accessToken = "stale-rotated-access",
                        refreshToken = "stale-rotated-refresh",
                        tokenType = "Bearer",
                        expiresIn = 1800,
                        refreshExpiresIn = 604800
                    )
                )
            }
            override suspend fun logout(request: LogoutRequestDto) = throw UnsupportedOperationException()
        }
        val coordinator = SessionRefreshCoordinator(apiProvider = { fakeAuthApi })
        val retriedAfterRefresh = AtomicBoolean(false)
        val catApi = object : StubCategoryApi() {
            override suspend fun getCategories(
                authorization: String,
                type: String?,
                includeArchived: Boolean?
            ): Response<List<FinanceCategoryDto>> {
                if (authorization == "Bearer stale-rotated-access") {
                    retriedAfterRefresh.set(true)
                }
                return Response.error(401, "Expired".toResponseBody())
            }
        }
        val repo = RemoteFinanceCategoryRepository(
            api = catApi,
            sessionProvider = { AuthSessionStore.snapshotOrNull() },
            sessionRefresher = { coordinator.refresh(it) }
        )

        val job = async { repo.load() }
        refreshStarted.await()
        // User logs out while refresh is in flight
        AuthSessionStore.clearForLogout()
        allowRefreshReturn.complete(Unit)

        assertEquals(RemoteFinanceCategoryState.SessionChanged, job.await())
        assertNull(AuthSessionStore.snapshotOrNull())
        assertNull(AuthSessionStore.currentUser)
        assertFalse(retriedAfterRefresh.get())
        assertEquals(RemoteFinanceCategoryState.AuthenticationRequired, repo.state)
    }

    @Test
    fun logoutAndAccountSwitchDuringInFlightDiscardStaleResponses() = runBlocking {
        // Logout in flight
        val started1 = CompletableDeferred<Unit>()
        val release1 = CompletableDeferred<Unit>()
        val repo1 = repository { _, _, _ ->
            started1.complete(Unit)
            release1.await()
            Response.success(listOf(systemDto, personalDto))
        }
        val pendingLogout = async { repo1.load() }
        started1.await()
        currentSession = null
        release1.complete(Unit)
        assertEquals(RemoteFinanceCategoryState.SessionChanged, pendingLogout.await())
        assertEquals(RemoteFinanceCategoryState.AuthenticationRequired, repo1.state)

        // Account switch in flight
        currentSession = AuthSessionSnapshot("jwt-user-101", "101", Long.MAX_VALUE)
        val started2 = CompletableDeferred<Unit>()
        val release2 = CompletableDeferred<Unit>()
        var callIndex = 0
        val repo2 = repository { auth, _, _ ->
            callIndex++
            if (callIndex == 1) {
                started2.complete(Unit)
                release2.await()
                Response.success(listOf(personalDto))
            } else {
                assertEquals("Bearer jwt-user-202", auth)
                Response.success(listOf(systemDto))
            }
        }
        val pendingSwitch = async { repo2.load() }
        started2.await()
        currentSession = AuthSessionSnapshot("jwt-user-202", "202", Long.MAX_VALUE)
        assertEquals(RemoteFinanceCategoryState.Idle, repo2.state)
        release2.complete(Unit)

        assertEquals(RemoteFinanceCategoryState.SessionChanged, pendingSwitch.await())
        assertEquals(RemoteFinanceCategoryState.Idle, repo2.state)
        val next = repo2.load() as RemoteFinanceCategoryState.Success
        assertEquals(listOf(10L), next.categories.map { it.categoryId })
    }

    @Test
    fun cancelledRequestPropagatesAndResetsLoadingState() = runBlocking {
        val repo = repository { _, _, _ -> throw CancellationException() }
        try {
            repo.load()
            fail("CancellationException must not be swallowed")
        } catch (_: CancellationException) {
        }
        assertEquals(RemoteFinanceCategoryState.Idle, repo.state)
    }

    @Test
    fun completedDataIsHiddenAfterLogoutAndSameAccountRelogin() = runBlocking {
        val repo = repository { _, _, _ -> Response.success(listOf(systemDto, personalDto)) }
        assertTrue(repo.load() is RemoteFinanceCategoryState.Success)

        currentSession = null
        assertEquals(RemoteFinanceCategoryState.AuthenticationRequired, repo.state)

        currentSession = AuthSessionSnapshot("jwt-user-101-relogin", "101", Long.MAX_VALUE)
        assertEquals(RemoteFinanceCategoryState.Idle, repo.state)
    }

    @Test
    fun httpCrudEndpointsSendStrictContractBodiesAndParseUserCategories() = runBlocking {
        val requests = mutableListOf<Triple<String, String, String>>()
        val createdJson = """
            {
              "categoryId": 31,
              "ownership": "USER",
              "systemCategory": false,
              "name": "Thú cưng",
              "type": "EXPENSE",
              "iconKey": "gift",
              "colorHex": "#E3F1FF",
              "defaultCategory": false,
              "active": true,
              "archived": false
            }
        """.trimIndent()
        val updatedJson = """
            {
              "categoryId": 31,
              "ownership": "USER",
              "systemCategory": false,
              "name": "Thú cưng & Thú y",
              "type": "EXPENSE",
              "iconKey": "health",
              "colorHex": "#FBE2EC",
              "defaultCategory": true,
              "active": true,
              "archived": false
            }
        """.trimIndent()
        val archivedJson = """
            {
              "categoryId": 31,
              "ownership": "USER",
              "systemCategory": false,
              "name": "Thú cưng & Thú y",
              "type": "EXPENSE",
              "iconKey": "health",
              "colorHex": "#FBE2EC",
              "defaultCategory": false,
              "active": false,
              "archived": true
            }
        """.trimIndent()

        val server = startBodyHttpServer { method, path, _, auth, body ->
            assertEquals("Bearer jwt-user-101", auth)
            requests.add(Triple(method, path, body))
            when {
                method == "POST" && path == "/api/v1/finance/categories" -> Triple(201, createdJson, 0L)
                method == "PUT" && path == "/api/v1/finance/categories/31" -> Triple(200, updatedJson, 0L)
                method == "PATCH" && path == "/api/v1/finance/categories/31/archive" -> {
                    val wantArchived = JsonParser.parseString(body).asJsonObject.get("archived").asBoolean
                    Triple(200, if (wantArchived) archivedJson else updatedJson, 0L)
                }
                else -> Triple(404, """{"message":"Unexpected route"}""", 0L)
            }
        }
        val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
        val events = mutableListOf<Unit>()
        val collectJob = launch {
            RemoteFinanceCategoryRepository.globalMutationEvents.take(4).collect { events.add(it) }
        }
        try {
            val repo = RemoteFinanceCategoryRepository(api) { currentSession }

            val createRes = repo.createCategory(
                RemoteCategoryMutationInput(
                    type = RemoteCategoryType.EXPENSE,
                    name = "  Thú cưng  ",
                    iconKey = "gift",
                    colorHex = "#e3f1ff",
                    defaultCategory = false
                )
            )
            assertTrue(createRes is RemoteCategoryMutationResult.Success)
            assertEquals(31L, (createRes as RemoteCategoryMutationResult.Success).data.categoryId)

            val postObj = JsonParser.parseString(requests[0].third).asJsonObject
            assertEquals(setOf("type", "name", "iconKey", "colorHex", "defaultCategory"), postObj.keySet())
            assertEquals("Thú cưng", postObj.get("name").asString)
            assertEquals("#E3F1FF", postObj.get("colorHex").asString)

            val updateRes = repo.updateCategory(
                categoryId = 31L,
                input = RemoteCategoryMutationInput(
                    type = RemoteCategoryType.EXPENSE,
                    name = "Thú cưng & Thú y",
                    iconKey = "health",
                    colorHex = "#fbe2ec",
                    defaultCategory = true
                )
            )
            assertTrue(updateRes is RemoteCategoryMutationResult.Success)
            assertTrue((updateRes as RemoteCategoryMutationResult.Success).data.defaultCategory)
            val putObj = JsonParser.parseString(requests[1].third).asJsonObject
            assertEquals(setOf("type", "name", "iconKey", "colorHex", "defaultCategory"), putObj.keySet())

            val archiveRes = repo.archiveCategory(categoryId = 31L, archived = true)
            assertTrue(archiveRes is RemoteCategoryMutationResult.Success)
            assertTrue((archiveRes as RemoteCategoryMutationResult.Success).data.archived)
            val patchArchiveObj = JsonParser.parseString(requests[2].third).asJsonObject
            assertEquals(setOf("archived"), patchArchiveObj.keySet())
            assertTrue(patchArchiveObj.get("archived").asBoolean)

            val restoreRes = repo.archiveCategory(categoryId = 31L, archived = false)
            assertTrue(restoreRes is RemoteCategoryMutationResult.Success)
            assertFalse((restoreRes as RemoteCategoryMutationResult.Success).data.archived)
            val patchRestoreObj = JsonParser.parseString(requests[3].third).asJsonObject
            assertEquals(setOf("archived"), patchRestoreObj.keySet())
            assertFalse(patchRestoreObj.get("archived").asBoolean)

            collectJob.join()
            assertEquals(4, events.size)
        } finally {
            collectJob.cancel()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            server.close()
        }
    }

    @Test
    fun mutationPreValidationBlocksInvalidInputsWithoutNetworkCall() = runBlocking {
        var apiCalled = false
        val api = object : StubCategoryApi() {
            override suspend fun createCategory(authorization: String, request: CreateCategoryDto): Response<FinanceCategoryDto> {
                apiCalled = true
                return Response.success(personalDto)
            }

            override suspend fun updateCategory(authorization: String, categoryId: Long, request: UpdateCategoryDto): Response<FinanceCategoryDto> {
                apiCalled = true
                return Response.success(personalDto)
            }

            override suspend fun archiveCategory(authorization: String, categoryId: Long, request: ArchiveCategoryDto): Response<FinanceCategoryDto> {
                apiCalled = true
                return Response.success(personalDto)
            }
        }
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }

        assertTrue(
            repo.createCategory(RemoteCategoryMutationInput(RemoteCategoryType.EXPENSE, "   "))
                is RemoteCategoryMutationResult.ValidationError
        )
        assertTrue(
            repo.createCategory(RemoteCategoryMutationInput(RemoteCategoryType.EXPENSE, "a".repeat(81)))
                is RemoteCategoryMutationResult.ValidationError
        )
        assertTrue(
            repo.createCategory(RemoteCategoryMutationInput(RemoteCategoryType.EXPENSE, "Hợp lệ", colorHex = "blue"))
                is RemoteCategoryMutationResult.ValidationError
        )
        assertTrue(
            repo.createCategory(RemoteCategoryMutationInput(RemoteCategoryType.INCOME, "Lương", defaultCategory = true))
                is RemoteCategoryMutationResult.ValidationError
        )
        assertEquals(
            RemoteCategoryMutationResult.NotFound,
            repo.updateCategory(0L, RemoteCategoryMutationInput(RemoteCategoryType.EXPENSE, "Test"))
        )
        assertEquals(RemoteCategoryMutationResult.NotFound, repo.archiveCategory(-1L, true))
        assertFalse(apiCalled)
    }

    @Test
    fun mutationErrorMappingSanitizesSqlNeverRetriesAndValidatesResponseOwnership() = runBlocking {
        var createCalls = 0
        val api = object : StubCategoryApi() {
            var nextAction: () -> Response<FinanceCategoryDto> = {
                Response.error(500, """{"message":"SQLSTATE[42000] internal"}""".toResponseBody())
            }
            override suspend fun createCategory(
                authorization: String,
                request: CreateCategoryDto
            ): Response<FinanceCategoryDto> {
                createCalls++
                return nextAction()
            }

            override suspend fun updateCategory(
                authorization: String,
                categoryId: Long,
                request: UpdateCategoryDto
            ): Response<FinanceCategoryDto> = Response.success(personalDto.copy(categoryId = 999L))
        }
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }
        val sampleInput = RemoteCategoryMutationInput(RemoteCategoryType.EXPENSE, "Test")

        // 500 with SQL leak -> sanitized null message, no auto-retry
        val err500 = repo.createCategory(sampleInput) as RemoteCategoryMutationResult.ServerError
        assertEquals(500, err500.statusCode)
        assertNull(err500.message)
        assertEquals(1, createCalls)

        // 403 system category
        api.nextAction = {
            Response.error(403, """{"message":"System categories cannot be modified"}""".toResponseBody())
        }
        val err403 = repo.createCategory(sampleInput) as RemoteCategoryMutationResult.Forbidden
        assertEquals("System categories cannot be modified", err403.message)

        // 409 conflict
        api.nextAction = {
            Response.error(409, """{"message":"Category 'Test' already exists for EXPENSE"}""".toResponseBody())
        }
        val err409 = repo.createCategory(sampleInput) as RemoteCategoryMutationResult.Conflict
        assertEquals("Category 'Test' already exists for EXPENSE", err409.message)

        // 429 rate limited
        api.nextAction = {
            Response.error(429, """{"message":"Too many requests"}""".toResponseBody())
        }
        val err429 = repo.createCategory(sampleInput) as RemoteCategoryMutationResult.RateLimited
        assertEquals("Too many requests", err429.message)

        // 404 not found
        api.nextAction = { Response.error(404, """{"message":"Not found"}""".toResponseBody()) }
        assertEquals(RemoteCategoryMutationResult.NotFound, repo.createCategory(sampleInput))

        // 401 unauthorized (no retry on mutation)
        val callsBefore401 = createCalls
        api.nextAction = { Response.error(401, "Unauthorized".toResponseBody()) }
        assertEquals(RemoteCategoryMutationResult.AuthenticationRequired, repo.createCategory(sampleInput))
        assertEquals(callsBefore401 + 1, createCalls)

        // IOException -> NetworkError with zero auto-retry
        val callsBeforeIo = createCalls
        api.nextAction = { throw IOException("timeout") }
        assertEquals(RemoteCategoryMutationResult.NetworkError, repo.createCategory(sampleInput))
        assertEquals(callsBeforeIo + 1, createCalls)

        // Response claims systemCategory=true -> InvalidResponse
        api.nextAction = { Response.success(201, systemDto) }
        assertEquals(RemoteCategoryMutationResult.InvalidResponse, repo.createCategory(sampleInput))

        // PUT response returns mismatched categoryId -> InvalidResponse
        assertEquals(RemoteCategoryMutationResult.InvalidResponse, repo.updateCategory(21L, sampleInput))
    }

    @Test
    fun mutationPreRefreshesExpiredAccessTokenOnceBeforePostAndDiscardsOnSessionChange() = runBlocking {
        var now = System.currentTimeMillis()
        AuthSessionStore.save(
            accessToken = "old-access",
            userId = "101",
            fullName = "QA 101",
            email = "qa101@example.com",
            expiresInSeconds = 10,
            refreshToken = "refresh-1"
        )
        now += 20_000L

        var refreshCalled = 0
        var seenAuth: String? = null
        val fakeAuthApi = object : AuthApi {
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
            override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> {
                refreshCalled++
                return Response.success(
                    RefreshResponseDto("fresh-access", "refresh-2", "Bearer", 1800, 604800)
                )
            }
            override suspend fun logout(request: LogoutRequestDto) = throw UnsupportedOperationException()
        }
        val coordinator = SessionRefreshCoordinator(
            apiProvider = { fakeAuthApi },
            snapshotProvider = { AuthSessionStore.snapshotOrNull(now) },
            nowMillisProvider = { now }
        )
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var postAttempt = 0
        val catApi = object : StubCategoryApi() {
            override suspend fun createCategory(authorization: String, request: CreateCategoryDto): Response<FinanceCategoryDto> {
                postAttempt++
                if (postAttempt == 1) {
                    seenAuth = authorization
                    return Response.success(201, personalDto)
                }
                started.complete(Unit)
                release.await()
                return Response.success(201, personalDto)
            }
        }
        val repo = RemoteFinanceCategoryRepository(
            api = catApi,
            sessionProvider = { AuthSessionStore.snapshotOrNull(now) },
            sessionRefresher = { coordinator.refresh(it) },
            nowMillisProvider = { now }
        )

        val firstRes = repo.createCategory(RemoteCategoryMutationInput(RemoteCategoryType.EXPENSE, "Cà phê riêng"))
        assertTrue(firstRes is RemoteCategoryMutationResult.Success)
        assertEquals(1, refreshCalled)
        assertEquals("Bearer fresh-access", seenAuth)

        // Account switch mid-flight discards mutation result without touching local stores
        val (_, txStore, finStore) = setupTestLocalStores()
        val localCatsBefore = finStore.state.categories.toList()
        val bound = AuthSessionStore.snapshotOrNull(now)!!
        val pending = async {
            repo.createCategory(
                RemoteCategoryMutationInput(RemoteCategoryType.EXPENSE, "Đang chuyển"),
                boundSession = bound
            )
        }
        started.await()
        AuthSessionStore.save("user-202-jwt", "202", "QA 202", "qa202@example.com", 1800, "ref-202")
        release.complete(Unit)

        assertEquals(RemoteCategoryMutationResult.SessionChanged, pending.await())
        assertEquals(localCatsBefore, finStore.state.categories)
        assertEquals(0, txStore.insertCallCount)
    }
}
