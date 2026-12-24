package com.moneylens.app

import com.google.gson.JsonParser
import com.moneylens.app.data.RemoteBalanceCalculationStatus
import com.moneylens.app.data.RemoteBalanceUnavailableReason
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteFinanceWalletState
import com.moneylens.app.data.RemoteWalletDetailResult
import com.moneylens.app.data.RemoteWalletKind
import com.moneylens.app.data.RemoteWalletMutationInput
import com.moneylens.app.data.RemoteWalletMutationResult
import com.moneylens.app.data.RemoteWalletOwnership
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.SessionRefreshCoordinator
import com.moneylens.app.data.remote.auth.*
import com.moneylens.app.data.remote.finance.ArchiveWalletDto
import com.moneylens.app.data.remote.finance.CreateWalletDto
import com.moneylens.app.data.remote.finance.FinanceWalletApi
import com.moneylens.app.data.remote.finance.FinanceWalletBalanceDto
import com.moneylens.app.data.remote.finance.FinanceWalletBalancesSummaryDto
import com.moneylens.app.data.remote.finance.FinanceWalletDto
import com.moneylens.app.data.remote.finance.UpdateWalletDto
import kotlinx.coroutines.CancellationException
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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.math.BigDecimal
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class RemoteFinanceWalletRepositoryTest {

    private var currentSession: AuthSessionSnapshot? =
        AuthSessionSnapshot("jwt-user-101", "101", Long.MAX_VALUE)

    private fun walletDto(
        id: Long = 1L,
        name: String = "Ví tiền mặt",
        kind: String = "CASH",
        opening: Long = 1_000_000L,
        iconKey: String? = "wallet",
        defaultWallet: Boolean = false,
        active: Boolean = true,
        archived: Boolean = false
    ) = FinanceWalletDto(
        walletId = id,
        clientUuid = "11111111-1111-4111-8111-11111111111$id",
        name = name,
        kind = kind,
        openingBalance = BigDecimal.valueOf(opening),
        iconKey = iconKey,
        defaultWallet = defaultWallet,
        active = active,
        archived = archived,
        createdAt = "2026-11-29T10:00:00Z",
        updatedAt = "2026-11-29T10:05:00Z"
    )

    private fun balanceDto(
        id: Long = 1L,
        name: String = "Ví tiền mặt",
        kind: String = "CASH",
        opening: Long = 1_000_000L,
        income: Long? = 500_000L,
        expense: Long? = 200_000L,
        incoming: Long? = 0L,
        outgoing: Long? = 0L,
        current: Long? = 1_300_000L,
        txCount: Long = 2L,
        defaultWallet: Boolean = false,
        active: Boolean = true,
        archived: Boolean = false,
        status: String = "AVAILABLE",
        message: String? = null
    ) = FinanceWalletBalanceDto(
        walletId = id,
        name = name,
        kind = kind,
        openingBalance = BigDecimal.valueOf(opening),
        totalAssignedIncome = income?.let(BigDecimal::valueOf),
        totalAssignedExpense = expense?.let(BigDecimal::valueOf),
        totalIncomingTransfers = incoming?.let(BigDecimal::valueOf),
        totalOutgoingTransfers = outgoing?.let(BigDecimal::valueOf),
        currentBalance = current?.let(BigDecimal::valueOf),
        assignedTransactionCount = txCount,
        defaultWallet = defaultWallet,
        active = active,
        archived = archived,
        calculationStatus = status,
        calculationMessage = message
    )

    private open class StubWalletApi : FinanceWalletApi {
        override suspend fun getWallets(
            authorization: String,
            includeArchived: Boolean?
        ): Response<List<FinanceWalletDto>> = throw UnsupportedOperationException()

        override suspend fun getWallet(
            authorization: String,
            walletId: Long
        ): Response<FinanceWalletDto> = throw UnsupportedOperationException()

        override suspend fun getWalletBalances(
            authorization: String,
            includeArchived: Boolean?
        ): Response<FinanceWalletBalancesSummaryDto> = throw UnsupportedOperationException()

        override suspend fun getWalletBalance(
            authorization: String,
            walletId: Long
        ): Response<FinanceWalletBalanceDto> = throw UnsupportedOperationException()

        override suspend fun createWallet(
            authorization: String,
            request: CreateWalletDto
        ): Response<FinanceWalletDto> = throw UnsupportedOperationException()

        override suspend fun updateWallet(
            authorization: String,
            walletId: Long,
            request: UpdateWalletDto
        ): Response<FinanceWalletDto> = throw UnsupportedOperationException()

        override suspend fun archiveWallet(
            authorization: String,
            walletId: Long,
            request: ArchiveWalletDto
        ): Response<FinanceWalletDto> = throw UnsupportedOperationException()

        override suspend fun setDefaultWallet(
            authorization: String,
            walletId: Long
        ): Response<FinanceWalletDto> = throw UnsupportedOperationException()
    }

    private fun buildRetrofit(baseUrl: String, readTimeoutMs: Long = 5000L): Pair<OkHttpClient, FinanceWalletApi> {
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
            .create(FinanceWalletApi::class.java)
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
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream(), StandardCharsets.US_ASCII))
                    val requestLine = reader.readLine() ?: return@use
                    val parts = requestLine.split(" ")
                    val method = parts.getOrNull(0).orEmpty()
                    val fullTarget = parts.getOrNull(1).orEmpty()
                    val qIdx = fullTarget.indexOf('?')
                    val path = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
                    val query = if (qIdx >= 0) fullTarget.substring(qIdx + 1) else null

                    var authHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            authHeader = line.substringAfter(':').trim()
                        }
                    }

                    val (status, body, delayMs) = handler(method, path, query, authHeader)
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

    private data class MockHttpResponse(
        val status: Int,
        val body: String,
        val delayMs: Long = 0L,
        val extraHeaders: Map<String, String> = emptyMap()
    )

    private fun startHttpServerWithBody(
        handler: (method: String, path: String, query: String?, authHeader: String?, requestBody: String) -> MockHttpResponse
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
                    val reqBody = if (contentLength > 0) {
                        val buf = ByteArray(contentLength)
                        var readTotal = 0
                        while (readTotal < contentLength) {
                            val r = input.read(buf, readTotal, contentLength - readTotal)
                            if (r <= 0) break
                            readTotal += r
                        }
                        String(buf, 0, readTotal, StandardCharsets.UTF_8)
                    } else {
                        ""
                    }

                    val resp = handler(method, path, query, authHeader, reqBody)
                    if (resp.delayMs > 0) {
                        runCatching { Thread.sleep(resp.delayMs) }
                    }
                    val bytes = resp.body.toByteArray(StandardCharsets.UTF_8)
                    val responseHead = buildString {
                        append("HTTP/1.1 ").append(resp.status).append(" OK\r\n")
                        append("Content-Type: application/json; charset=utf-8\r\n")
                        append("Content-Length: ").append(bytes.size).append("\r\n")
                        for ((k, v) in resp.extraHeaders) {
                            append(k).append(": ").append(v).append("\r\n")
                        }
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
    fun walletApiExposesExpectedCrudAndBalanceEndpoints() {
        val methodsByName = FinanceWalletApi::class.java.declaredMethods
            .filter { !it.isSynthetic && !it.name.contains("$") }
            .associateBy { it.name }
        assertEquals(
            setOf(
                "getWallets",
                "getWallet",
                "getWalletBalances",
                "getWalletBalance",
                "createWallet",
                "updateWallet",
                "archiveWallet",
                "setDefaultWallet"
            ),
            methodsByName.keys
        )
        listOf("getWallets", "getWallet", "getWalletBalances", "getWalletBalance").forEach { name ->
            val m = methodsByName.getValue(name)
            assertTrue("Expected @GET on $name", m.isAnnotationPresent(GET::class.java))
            assertFalse(m.isAnnotationPresent(DELETE::class.java))
        }
        assertTrue(methodsByName.getValue("createWallet").isAnnotationPresent(POST::class.java))
        assertTrue(methodsByName.getValue("updateWallet").isAnnotationPresent(PUT::class.java))
        assertTrue(methodsByName.getValue("archiveWallet").isAnnotationPresent(PATCH::class.java))
        assertTrue(methodsByName.getValue("setDefaultWallet").isAnnotationPresent(PATCH::class.java))
        methodsByName.values.forEach { m ->
            assertFalse("Unexpected @DELETE on ${m.name}", m.isAnnotationPresent(DELETE::class.java))
        }
    }

    @Test
    fun authenticatedHttpGetParsesWalletsAndBalancesWithLargeExactVndAndNegativeBalance() = runBlocking {
        val requests = mutableListOf<Triple<String, String, String?>>()
        val walletsJson = """
            [
              {
                "walletId": 10,
                "clientUuid": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                "name": "Tiền mặt chính",
                "kind": "CASH",
                "openingBalance": 999999999999999,
                "iconKey": "wallet",
                "defaultWallet": true,
                "active": true,
                "archived": false,
                "createdAt": "2026-11-29T08:00:00Z",
                "updatedAt": "2026-11-29T09:00:00Z"
              },
              {
                "walletId": 11,
                "clientUuid": null,
                "name": "Ngân hàng âm",
                "kind": "BANK",
                "openingBalance": 100000,
                "iconKey": null,
                "defaultWallet": false,
                "active": true,
                "archived": false,
                "createdAt": "2026-11-29T08:10:00Z",
                "updatedAt": "2026-11-29T09:10:00Z"
              },
              {
                "walletId": 12,
                "clientUuid": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
                "name": "Ví Momo cũ",
                "kind": "EWALLET",
                "openingBalance": 50000,
                "iconKey": "bag",
                "defaultWallet": false,
                "active": false,
                "archived": true,
                "createdAt": "2026-11-28T08:00:00Z",
                "updatedAt": "2026-11-29T07:00:00Z"
              }
            ]
        """.trimIndent()
        val balancesJson = """
            {
              "includeArchived": true,
              "walletCount": 3,
              "unavailableWalletCount": 0,
              "totalOpeningBalance": 1000000000149999,
              "totalAssignedIncome": 50000,
              "totalAssignedExpense": 650000,
              "totalCurrentBalance": 999999999549999,
              "calculationStatus": "AVAILABLE",
              "calculationMessage": null,
              "wallets": [
                {
                  "walletId": 10,
                  "name": "Tiền mặt chính",
                  "kind": "CASH",
                  "openingBalance": 999999999999999,
                  "totalAssignedIncome": 0,
                  "totalAssignedExpense": 0,
                  "totalIncomingTransfers": 0,
                  "totalOutgoingTransfers": 0,
                  "currentBalance": 999999999999999,
                  "assignedTransactionCount": 0,
                  "defaultWallet": true,
                  "active": true,
                  "archived": false,
                  "calculationStatus": "AVAILABLE",
                  "calculationMessage": null
                },
                {
                  "walletId": 11,
                  "name": "Ngân hàng âm",
                  "kind": "BANK",
                  "openingBalance": 100000,
                  "totalAssignedIncome": 50000,
                  "totalAssignedExpense": 650000,
                  "totalIncomingTransfers": 0,
                  "totalOutgoingTransfers": 0,
                  "currentBalance": -500000,
                  "assignedTransactionCount": 3,
                  "defaultWallet": false,
                  "active": true,
                  "archived": false,
                  "calculationStatus": "AVAILABLE",
                  "calculationMessage": null
                },
                {
                  "walletId": 12,
                  "name": "Ví Momo cũ",
                  "kind": "EWALLET",
                  "openingBalance": 50000,
                  "totalAssignedIncome": 0,
                  "totalAssignedExpense": 0,
                  "totalIncomingTransfers": 0,
                  "totalOutgoingTransfers": 0,
                  "currentBalance": 50000,
                  "assignedTransactionCount": 0,
                  "defaultWallet": false,
                  "active": false,
                  "archived": true,
                  "calculationStatus": "AVAILABLE",
                  "calculationMessage": null
                }
              ]
            }
        """.trimIndent()

        startHttpServer { method, path, query, authHeader ->
            requests.add(Triple(method, path, "$query|$authHeader"))
            when (path) {
                "/api/v1/finance/wallets" -> Triple(200, walletsJson, 0L)
                "/api/v1/finance/wallets/balances" -> Triple(200, balancesJson, 0L)
                else -> Triple(404, "{}", 0L)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteFinanceWalletRepository(api) { currentSession }
                val state = repo.load(includeArchived = true)

                assertEquals(2, requests.size)
                assertEquals("GET", requests[0].first)
                assertEquals("/api/v1/finance/wallets", requests[0].second)
                assertEquals("includeArchived=true|Bearer jwt-user-101", requests[0].third)
                assertEquals("GET", requests[1].first)
                assertEquals("/api/v1/finance/wallets/balances", requests[1].second)
                assertEquals("includeArchived=true|Bearer jwt-user-101", requests[1].third)

                assertTrue(state is RemoteFinanceWalletState.Success)
                val success = state as RemoteFinanceWalletState.Success
                assertEquals(3, success.items.size)
                assertEquals(RemoteWalletOwnership.USER, success.items[0].metadata.ownership)
                assertEquals(RemoteWalletKind.CASH, success.items[0].metadata.kind)
                assertEquals(999_999_999_999_999L, success.items[0].metadata.openingBalance)
                assertTrue(success.items[0].metadata.defaultWallet)

                assertEquals(RemoteWalletKind.BANK, success.items[1].metadata.kind)
                assertEquals(-500_000L, success.items[1].balance?.currentBalance)
                assertEquals(3L, success.items[1].balance?.assignedTransactionCount)

                assertEquals(RemoteWalletKind.EWALLET, success.items[2].metadata.kind)
                assertTrue(success.items[2].metadata.archived)
                assertFalse(success.items[2].metadata.active)
                assertEquals(50_000L, success.items[2].balance?.currentBalance)

                assertEquals(999_999_999_549_999L, success.summary.totalCurrentBalance)
                assertEquals(RemoteBalanceCalculationStatus.AVAILABLE, success.summary.calculationStatus)
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
    }

    @Test
    fun singleWalletAndBalanceHttpGetEndpointsWorkAndValidateStrictly() = runBlocking {
        val walletJson = """
            {
              "walletId": 77,
              "clientUuid": null,
              "name": "Ví tiết kiệm",
              "kind": "BANK",
              "openingBalance": 2500000,
              "iconKey": "wallet",
              "defaultWallet": false,
              "active": true,
              "archived": false,
              "createdAt": "2026-11-29T08:00:00Z",
              "updatedAt": "2026-11-29T08:00:00Z"
            }
        """.trimIndent()
        val balanceJson = """
            {
              "walletId": 77,
              "name": "Ví tiết kiệm",
              "kind": "BANK",
              "openingBalance": 2500000,
              "totalAssignedIncome": 1000000,
              "totalAssignedExpense": 250000,
              "totalIncomingTransfers": 500000,
              "totalOutgoingTransfers": 100000,
              "currentBalance": 3650000,
              "assignedTransactionCount": 4,
              "defaultWallet": false,
              "active": true,
              "archived": false,
              "calculationStatus": "AVAILABLE",
              "calculationMessage": null
            }
        """.trimIndent()

        startHttpServer { _, path, _, _ ->
            when (path) {
                "/api/v1/finance/wallets/77" -> Triple(200, walletJson, 0L)
                "/api/v1/finance/wallets/77/balance" -> Triple(200, balanceJson, 0L)
                else -> Triple(404, "{}", 0L)
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteFinanceWalletRepository(api) { currentSession }
                val state = repo.loadSingleWallet(77L)
                assertTrue(state is RemoteFinanceWalletState.Success)
                val success = state as RemoteFinanceWalletState.Success
                assertEquals(1, success.items.size)
                assertEquals(3_650_000L, success.items[0].balance?.currentBalance)
                assertEquals(3_650_000L, success.summary.totalCurrentBalance)
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
    }

    @Test
    fun unavailableFractionalAndOverflowStatesKeepNullBalancesAndNullTotal() = runBlocking {
        val api = object : StubWalletApi() {
            override suspend fun getWallets(
                authorization: String,
                includeArchived: Boolean?
            ): Response<List<FinanceWalletDto>> = Response.success(
                listOf(
                    walletDto(1L, "Ví lẻ", "CASH", 100_000L),
                    walletDto(2L, "Ví tràn", "BANK", 200_000L),
                    walletDto(3L, "Ví ổn", "EWALLET", 300_000L)
                )
            )

            override suspend fun getWalletBalances(
                authorization: String,
                includeArchived: Boolean?
            ): Response<FinanceWalletBalancesSummaryDto> = Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = true,
                    walletCount = 3,
                    unavailableWalletCount = 2,
                    totalOpeningBalance = BigDecimal.valueOf(600_000L),
                    totalAssignedIncome = null,
                    totalAssignedExpense = null,
                    totalCurrentBalance = null,
                    calculationStatus = "UNAVAILABLE_OVERFLOW",
                    calculationMessage = "Fractional and overflow",
                    wallets = listOf(
                        balanceDto(
                            id = 1L,
                            name = "Ví lẻ",
                            kind = "CASH",
                            opening = 100_000L,
                            income = null,
                            expense = null,
                            incoming = null,
                            outgoing = null,
                            current = null,
                            txCount = 1L,
                            status = "UNAVAILABLE_FRACTIONAL_AMOUNT",
                            message = "Fractional"
                        ),
                        balanceDto(
                            id = 2L,
                            name = "Ví tràn",
                            kind = "BANK",
                            opening = 200_000L,
                            income = null,
                            expense = null,
                            incoming = null,
                            outgoing = null,
                            current = null,
                            txCount = 1L,
                            status = "UNAVAILABLE_OVERFLOW",
                            message = "Overflow"
                        ),
                        balanceDto(
                            id = 3L,
                            name = "Ví ổn",
                            kind = "EWALLET",
                            opening = 300_000L,
                            income = 100_000L,
                            expense = 50_000L,
                            incoming = 0L,
                            outgoing = 0L,
                            current = 350_000L,
                            txCount = 2L,
                            status = "AVAILABLE",
                            message = null
                        )
                    )
                )
            )
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val result = repo.load()
        assertTrue(result is RemoteFinanceWalletState.Success)
        val success = result as RemoteFinanceWalletState.Success
        assertEquals(RemoteBalanceCalculationStatus.UNAVAILABLE_OVERFLOW, success.summary.calculationStatus)
        assertNull(success.summary.totalCurrentBalance)
        assertEquals(2, success.summary.unavailableWalletCount)

        assertEquals(RemoteBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, success.items[0].balance?.calculationStatus)
        assertNull(success.items[0].balance?.currentBalance)
        assertEquals(RemoteBalanceCalculationStatus.UNAVAILABLE_OVERFLOW, success.items[1].balance?.calculationStatus)
        assertNull(success.items[1].balance?.currentBalance)
        assertEquals(RemoteBalanceCalculationStatus.AVAILABLE, success.items[2].balance?.calculationStatus)
        assertEquals(350_000L, success.items[2].balance?.currentBalance)
    }

    @Test
    fun emptyListReturnsSuccessWithoutModifyingLocalStores() = runBlocking {
        val (_, localTx, localFinance) = setupTestLocalStores()
        val walletsBefore = localFinance.state.wallets.toList()
        val assignmentsBefore = localFinance.state.assignments.toMap()
        val txBefore = localTx.transactions.toList()

        val api = object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                Response.success(emptyList<FinanceWalletDto>())

            override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?) =
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 0,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.ZERO,
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.ZERO,
                        calculationStatus = "AVAILABLE",
                        calculationMessage = null,
                        wallets = emptyList()
                    )
                )
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val result = repo.load()
        assertTrue(result is RemoteFinanceWalletState.Success)
        assertTrue((result as RemoteFinanceWalletState.Success).items.isEmpty())
        assertEquals(walletsBefore, localFinance.state.wallets)
        assertEquals(assignmentsBefore, localFinance.state.assignments)
        assertEquals(txBefore, localTx.transactions)
        assertEquals(0, localFinance.assignTransactionCallCount)
        assertEquals(0, localTx.insertCallCount)
        assertEquals(0, localTx.saveCallCount)
        assertEquals(0, localTx.deleteCallCount)
    }

    @Test
    fun missingJwtOrExpiredLegacySessionDoesNotInvokeNetwork() = runBlocking {
        var networkCalls = 0
        val api = object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?): Response<List<FinanceWalletDto>> {
                networkCalls++
                return Response.success(emptyList())
            }
        }

        currentSession = null
        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        assertEquals(RemoteFinanceWalletState.AuthenticationRequired, repo.load())
        assertEquals(0, networkCalls)

        // Expired legacy session without refresh token
        AuthSessionStore.save("legacy-jwt", "101", "QA", "qa@example.com", 1L, refreshToken = null)
        val expiredLegacy = AuthSessionStore.snapshotOrNull(nowMillis = System.currentTimeMillis() + 60_000L)
        assertNull(expiredLegacy)

        val legacySnapshot = AuthSessionSnapshot("legacy-jwt", "101", 1_000L, refreshToken = null)
        val repoExpired = RemoteFinanceWalletRepository(
            api = api,
            sessionProvider = { legacySnapshot },
            sessionRefresher = null,
            nowMillisProvider = { 5_000L }
        )
        assertEquals(RemoteFinanceWalletState.AuthenticationRequired, repoExpired.load())
        assertEquals(0, networkCalls)
    }

    @Test
    fun httpStatusCodesMapExplicitlyAndSeparateBalancesFailuresFromMetadata() = runBlocking {
        fun errorBody(msg: String) = msg.toResponseBody()

        // Metadata endpoint errors
        val metadataCases = listOf(
            400 to RemoteFinanceWalletState.ValidationError(),
            401 to RemoteFinanceWalletState.AuthenticationRequired,
            403 to RemoteFinanceWalletState.Forbidden,
            404 to RemoteFinanceWalletState.NotFound,
            409 to RemoteFinanceWalletState.Conflict,
            500 to RemoteFinanceWalletState.ServerError(500)
        )
        for ((code, expected) in metadataCases) {
            val api = object : StubWalletApi() {
                override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                    Response.error<List<FinanceWalletDto>>(code, errorBody("secret sql error $code"))
            }
            val result = RemoteFinanceWalletRepository(api) { currentSession }.load()
            assertEquals(expected, result)
        }

        // Balances endpoint errors when metadata succeeded: auth/forbidden fail top-level, others keep metadata + BalancesUnavailable
        val authBalancesApi = object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                Response.success(listOf(walletDto(1L)))
            override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?) =
                Response.error<FinanceWalletBalancesSummaryDto>(401, errorBody("unauthorized"))
        }
        assertEquals(
            RemoteFinanceWalletState.AuthenticationRequired,
            RemoteFinanceWalletRepository(authBalancesApi) { currentSession }.load()
        )

        val serverBalancesApi = object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                Response.success(listOf(walletDto(1L)))
            override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?) =
                Response.error<FinanceWalletBalancesSummaryDto>(500, errorBody("db down"))
        }
        val balanceFailure = RemoteFinanceWalletRepository(serverBalancesApi) { currentSession }.load()
        assertTrue(balanceFailure is RemoteFinanceWalletState.BalancesUnavailable)
        val unavailable = balanceFailure as RemoteFinanceWalletState.BalancesUnavailable
        assertEquals(1, unavailable.wallets.size)
        assertEquals(RemoteBalanceUnavailableReason.ServerError(500), unavailable.reason)
    }

    @Test
    fun inconsistentSnapshotBetweenWalletsAndBalancesReturnsBalancesUnavailable() = runBlocking {
        val api = object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                Response.success(listOf(walletDto(1L, opening = 100_000L), walletDto(2L, opening = 200_000L)))

            override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?) =
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(100_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(100_000L),
                        calculationStatus = "AVAILABLE",
                        calculationMessage = null,
                        wallets = listOf(balanceDto(id = 1L, opening = 100_000L, current = 100_000L))
                    )
                )
        }

        val state = RemoteFinanceWalletRepository(api) { currentSession }.load()
        assertTrue(state is RemoteFinanceWalletState.BalancesUnavailable)
        assertEquals(
            RemoteBalanceUnavailableReason.InconsistentSnapshot,
            (state as RemoteFinanceWalletState.BalancesUnavailable).reason
        )
    }

    @Test
    fun timeoutAndConnectionRefusedReturnNetworkError() = runBlocking {
        startHttpServer { _, _, _, _ -> Triple(200, "[]", 500L) }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/", readTimeoutMs = 100L)
            try {
                val repo = RemoteFinanceWalletRepository(api) { currentSession }
                assertEquals(RemoteFinanceWalletState.NetworkError, repo.load())
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }

        val closedSocket = ServerSocket(0)
        val unusedPort = closedSocket.localPort
        closedSocket.close()
        val (client, api) = buildRetrofit("http://127.0.0.1:$unusedPort/", readTimeoutMs = 1000L)
        try {
            val repo = RemoteFinanceWalletRepository(api) { currentSession }
            assertEquals(RemoteFinanceWalletState.NetworkError, repo.load())
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    @Test
    fun malformedJsonUnknownKindFractionalAndOverflowingValuesReturnInvalidResponse() = runBlocking {
        // 1. Real malformed JSON
        startHttpServer { _, _, _, _ -> Triple(200, "{not-valid-json", 0L) }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                assertEquals(
                    RemoteFinanceWalletState.InvalidResponse,
                    RemoteFinanceWalletRepository(api) { currentSession }.load()
                )
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }

        // 2. Real fractional JSON number in balances response (must NOT round silently!)
        val validWalletsJson = """[{"walletId":1,"name":"W","kind":"CASH","openingBalance":1000,"defaultWallet":false,"active":true,"archived":false}]"""
        val fractionalBalanceJson = """
            {
              "includeArchived": true,
              "walletCount": 1,
              "unavailableWalletCount": 0,
              "totalOpeningBalance": 1000,
              "totalAssignedIncome": 0,
              "totalAssignedExpense": 0,
              "totalCurrentBalance": 1000.50,
              "calculationStatus": "AVAILABLE",
              "wallets": [
                {
                  "walletId": 1,
                  "name": "W",
                  "kind": "CASH",
                  "openingBalance": 1000,
                  "totalAssignedIncome": 0,
                  "totalAssignedExpense": 0,
                  "totalIncomingTransfers": 0,
                  "totalOutgoingTransfers": 0,
                  "currentBalance": 1000.50,
                  "assignedTransactionCount": 1,
                  "defaultWallet": false,
                  "active": true,
                  "archived": false,
                  "calculationStatus": "AVAILABLE"
                }
              ]
            }
        """.trimIndent()
        startHttpServer { _, path, _, _ ->
            if (path == "/api/v1/finance/wallets") Triple(200, validWalletsJson, 0L)
            else Triple(200, fractionalBalanceJson, 0L)
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                assertEquals(
                    RemoteFinanceWalletState.InvalidResponse,
                    RemoteFinanceWalletRepository(api) { currentSession }.load()
                )
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }

        // 3. Overflowing JSON number (> Long.MAX_VALUE)
        val overflowBalanceJson = fractionalBalanceJson.replace("1000.50", "9223372036854775808")
        startHttpServer { _, path, _, _ ->
            if (path == "/api/v1/finance/wallets") Triple(200, validWalletsJson, 0L)
            else Triple(200, overflowBalanceJson, 0L)
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                assertEquals(
                    RemoteFinanceWalletState.InvalidResponse,
                    RemoteFinanceWalletRepository(api) { currentSession }.load()
                )
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }

        // 4. DTO invariant rejections (unknown kind, AVAILABLE with null currentBalance, UNAVAILABLE with non-null balance, archived default)
        val badWalletDtos = listOf(
            walletDto(kind = "CRYPTO"),
            walletDto(opening = -1L),
            walletDto(defaultWallet = true, active = false, archived = true),
            walletDto(active = true, archived = true),
            FinanceWalletDto(walletId = 1L, name = null, kind = "CASH")
        )
        for (bad in badWalletDtos) {
            val api = object : StubWalletApi() {
                override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                    Response.success(listOf(bad))
            }
            assertEquals(
                RemoteFinanceWalletState.InvalidResponse,
                RemoteFinanceWalletRepository(api) { currentSession }.load()
            )
        }

        val badBalanceDtos = listOf(
            balanceDto(status = "AVAILABLE", current = null),
            balanceDto(status = "UNAVAILABLE_FRACTIONAL_AMOUNT", income = 0L, expense = 0L, incoming = 0L, outgoing = 0L, current = 0L)
        )
        for (badBal in badBalanceDtos) {
            val api = object : StubWalletApi() {
                override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                    Response.success(listOf(walletDto(1L)))
                override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?) =
                    Response.success(
                        FinanceWalletBalancesSummaryDto(
                            includeArchived = true,
                            walletCount = 1,
                            unavailableWalletCount = if (badBal.calculationStatus == "AVAILABLE") 0 else 1,
                            totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                            totalAssignedIncome = null,
                            totalAssignedExpense = null,
                            totalCurrentBalance = null,
                            calculationStatus = badBal.calculationStatus,
                            wallets = listOf(badBal)
                        )
                    )
            }
            assertEquals(
                RemoteFinanceWalletState.InvalidResponse,
                RemoteFinanceWalletRepository(api) { currentSession }.load()
            )
        }
    }

    @Test
    fun expiredAccessTokenRefreshesOnceAndRetriesGet() = runBlocking {
        var now = System.currentTimeMillis()
        AuthSessionStore.save("expired-jwt", "101", "QA", "qa@example.com", 10L, "refresh-1")
        now += 20_000L

        var refreshCalls = 0
        val fakeAuthApi = object : AuthApi {
            override suspend fun login(request: LoginRequestDto) = error("unused")
            override suspend fun loginWithGoogle(request: GoogleLoginRequestDto) = error("unused")
            override suspend fun register(request: RegisterRequestDto) = error("unused")
            override suspend fun requestRegistrationOtp(request: OtpRegisterRequestDto) = error("unused")
            override suspend fun verifyRegistrationOtp(request: OtpVerifyRequestDto) = error("unused")
            override suspend fun resendRegistrationOtp(request: OtpResendRequestDto) = error("unused")
            override suspend fun requestPasswordReset(request: PasswordResetRequestDto) = error("unused")
            override suspend fun verifyPasswordReset(request: PasswordResetVerifyRequestDto) = error("unused")
            override suspend fun resendPasswordReset(request: PasswordResetResendRequestDto) = error("unused")
            override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequestDto) = error("unused")
            override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> {
                refreshCalls++
                return Response.success(
                    RefreshResponseDto(
                        accessToken = "fresh-jwt-2",
                        refreshToken = "refresh-2",
                        tokenType = "Bearer",
                        expiresIn = 1800L,
                        refreshExpiresIn = 86400L
                    )
                )
            }
            override suspend fun logout(request: LogoutRequestDto) = error("unused")
        }

        val coordinator = SessionRefreshCoordinator(
            apiProvider = { fakeAuthApi },
            snapshotProvider = { AuthSessionStore.snapshotOrNull(now) },
            nowMillisProvider = { now }
        )

        val seenAuths = mutableListOf<String>()
        val api = object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?): Response<List<FinanceWalletDto>> {
                seenAuths.add(authorization)
                return Response.success(listOf(walletDto(1L)))
            }
            override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?): Response<FinanceWalletBalancesSummaryDto> {
                seenAuths.add(authorization)
                return Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.valueOf(500_000L),
                        totalAssignedExpense = BigDecimal.valueOf(200_000L),
                        totalCurrentBalance = BigDecimal.valueOf(1_300_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(1L))
                    )
                )
            }
        }

        val repo = RemoteFinanceWalletRepository(
            api = api,
            sessionProvider = { AuthSessionStore.snapshotOrNull(now) },
            sessionRefresher = { coordinator.refresh(it) },
            nowMillisProvider = { now }
        )

        val state = repo.load()
        assertTrue(state is RemoteFinanceWalletState.Success)
        assertEquals(1, refreshCalls)
        assertEquals(listOf("Bearer fresh-jwt-2", "Bearer fresh-jwt-2"), seenAuths)
    }

    @Test
    fun staleRefreshResponseCannotRestoreLoggedOutSession() = runBlocking {
        var now = System.currentTimeMillis()
        AuthSessionStore.save("expired-jwt", "101", "QA", "qa@example.com", 10L, "refresh-1")
        now += 20_000L

        val refreshEntered = CompletableDeferred<Unit>()
        val allowRefreshComplete = CompletableDeferred<Unit>()
        val fakeAuthApi = object : AuthApi {
            override suspend fun login(request: LoginRequestDto) = error("unused")
            override suspend fun loginWithGoogle(request: GoogleLoginRequestDto) = error("unused")
            override suspend fun register(request: RegisterRequestDto) = error("unused")
            override suspend fun requestRegistrationOtp(request: OtpRegisterRequestDto) = error("unused")
            override suspend fun verifyRegistrationOtp(request: OtpVerifyRequestDto) = error("unused")
            override suspend fun resendRegistrationOtp(request: OtpResendRequestDto) = error("unused")
            override suspend fun requestPasswordReset(request: PasswordResetRequestDto) = error("unused")
            override suspend fun verifyPasswordReset(request: PasswordResetVerifyRequestDto) = error("unused")
            override suspend fun resendPasswordReset(request: PasswordResetResendRequestDto) = error("unused")
            override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequestDto) = error("unused")
            override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> {
                refreshEntered.complete(Unit)
                allowRefreshComplete.await()
                return Response.success(
                    RefreshResponseDto("fresh-jwt", "refresh-2", "Bearer", 1800L, 86400L)
                )
            }
            override suspend fun logout(request: LogoutRequestDto) = error("unused")
        }

        val coordinator = SessionRefreshCoordinator(
            apiProvider = { fakeAuthApi },
            snapshotProvider = { AuthSessionStore.snapshotOrNull(now) },
            nowMillisProvider = { now }
        )
        val walletCalls = AtomicBoolean(false)
        val api = object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?): Response<List<FinanceWalletDto>> {
                walletCalls.set(true)
                return Response.success(emptyList())
            }
        }
        val repo = RemoteFinanceWalletRepository(
            api = api,
            sessionProvider = { AuthSessionStore.snapshotOrNull(now) },
            sessionRefresher = { coordinator.refresh(it) },
            nowMillisProvider = { now }
        )

        val deferred = async { repo.load() }
        refreshEntered.await()
        AuthSessionStore.clearForLogout()
        allowRefreshComplete.complete(Unit)

        assertEquals(RemoteFinanceWalletState.SessionChanged, deferred.await())
        assertNull(AuthSessionStore.snapshotOrNull(now))
        assertFalse(walletCalls.get())
    }

    @Test
    fun logoutAccountSwitchAndSameUserReloginDiscardStaleMetadataAndBalances() = runBlocking {
        // 1. Account switch between /wallets and /wallets/balances discards User A metadata & never displays User A balance under User B
        val balancesEntered = CompletableDeferred<Unit>()
        val releaseBalances = CompletableDeferred<Unit>()
        val userASession = AuthSessionSnapshot("jwt-A", "101", Long.MAX_VALUE)
        val userBSession = AuthSessionSnapshot("jwt-B", "202", Long.MAX_VALUE)
        currentSession = userASession

        val apiSwitch = object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                Response.success(listOf(walletDto(1L, name = "Ví A")))

            override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?): Response<FinanceWalletBalancesSummaryDto> {
                balancesEntered.complete(Unit)
                releaseBalances.await()
                return Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(1L, name = "Ví A", income = 0L, expense = 0L, current = 1_000_000L))
                    )
                )
            }
        }

        val repo = RemoteFinanceWalletRepository(apiSwitch) { currentSession }
        val deferred = async { repo.load() }
        balancesEntered.await()
        currentSession = userBSession
        releaseBalances.complete(Unit)

        assertEquals(RemoteFinanceWalletState.SessionChanged, deferred.await())
        assertEquals(RemoteFinanceWalletState.Idle, repo.state)

        // 2. Logout and same-user relogin invalidates previously cached state
        val repoRelogin = RemoteFinanceWalletRepository(object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                Response.success(listOf(walletDto(1L)))
            override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?) =
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.valueOf(500_000L),
                        totalAssignedExpense = BigDecimal.valueOf(200_000L),
                        totalCurrentBalance = BigDecimal.valueOf(1_300_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(1L))
                    )
                )
        }) { currentSession }

        currentSession = AuthSessionSnapshot("jwt-101-login1", "101", Long.MAX_VALUE)
        assertTrue(repoRelogin.load() is RemoteFinanceWalletState.Success)

        currentSession = null
        assertEquals(RemoteFinanceWalletState.AuthenticationRequired, repoRelogin.state)

        currentSession = AuthSessionSnapshot("jwt-101-login2", "101", Long.MAX_VALUE)
        assertEquals(RemoteFinanceWalletState.Idle, repoRelogin.state)
    }

    @Test
    fun cancelledRequestPropagatesAndResetsLoadingState() = runBlocking {
        val repo = RemoteFinanceWalletRepository(object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?): Response<List<FinanceWalletDto>> {
                throw CancellationException("cancelled")
            }
        }) { currentSession }

        var caught = false
        try {
            repo.load()
        } catch (_: CancellationException) {
            caught = true
        }
        assertTrue(caught)
        assertEquals(RemoteFinanceWalletState.Idle, repo.state)
    }

    @Test
    fun httpCrudEndpointsSendStrictJsonPayloadsAndHandleIdempotentCreate() = runBlocking {
        val recorded = mutableListOf<Triple<String, String, String>>()
        var createCount = 0

        startHttpServerWithBody { method, path, _, authHeader, reqBody ->
            recorded.add(Triple(method, path, reqBody))
            assertEquals("Bearer jwt-user-101", authHeader)
            when {
                method == "POST" && path == "/api/v1/finance/wallets" -> {
                    createCount++
                    val json = JsonParser.parseString(reqBody).asJsonObject
                    assertEquals(
                        setOf("name", "kind", "openingBalance", "iconKey", "defaultWallet", "clientUuid"),
                        json.keySet()
                    )
                    assertEquals("Ví mới", json.get("name").asString)
                    assertEquals("BANK", json.get("kind").asString)
                    assertEquals(5_000_000L, json.get("openingBalance").asLong)
                    assertEquals("home", json.get("iconKey").asString)
                    assertTrue(json.get("defaultWallet").asBoolean)
                    assertEquals("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa", json.get("clientUuid").asString)

                    val body = """
                        {
                          "walletId": 77,
                          "clientUuid": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                          "name": "Ví mới",
                          "kind": "BANK",
                          "openingBalance": 5000000,
                          "iconKey": "home",
                          "defaultWallet": true,
                          "active": true,
                          "archived": false
                        }
                    """.trimIndent()
                    if (createCount == 1) {
                        MockHttpResponse(201, body, extraHeaders = mapOf("Idempotency-Replayed" to "false"))
                    } else {
                        MockHttpResponse(200, body, extraHeaders = mapOf("Idempotency-Replayed" to "true"))
                    }
                }
                method == "PUT" && path == "/api/v1/finance/wallets/77" -> {
                    val json = JsonParser.parseString(reqBody).asJsonObject
                    assertEquals(
                        setOf("name", "kind", "openingBalance", "iconKey", "defaultWallet"),
                        json.keySet()
                    )
                    assertFalse(json.has("clientUuid"))
                    assertEquals("Ví đã sửa", json.get("name").asString)
                    MockHttpResponse(
                        200,
                        """
                        {
                          "walletId": 77,
                          "clientUuid": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                          "name": "Ví đã sửa",
                          "kind": "EWALLET",
                          "openingBalance": 1200000,
                          "iconKey": "bag",
                          "defaultWallet": false,
                          "active": true,
                          "archived": false
                        }
                        """.trimIndent()
                    )
                }
                method == "PATCH" && path == "/api/v1/finance/wallets/77/archive" -> {
                    val json = JsonParser.parseString(reqBody).asJsonObject
                    assertEquals(setOf("archived"), json.keySet())
                    val archived = json.get("archived").asBoolean
                    MockHttpResponse(
                        200,
                        """
                        {
                          "walletId": 77,
                          "clientUuid": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                          "name": "Ví đã sửa",
                          "kind": "EWALLET",
                          "openingBalance": 1200000,
                          "iconKey": "bag",
                          "defaultWallet": false,
                          "active": ${!archived},
                          "archived": $archived
                        }
                        """.trimIndent()
                    )
                }
                method == "PATCH" && path == "/api/v1/finance/wallets/77/default" -> {
                    assertEquals("", reqBody)
                    MockHttpResponse(
                        200,
                        """
                        {
                          "walletId": 77,
                          "clientUuid": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                          "name": "Ví đã sửa",
                          "kind": "EWALLET",
                          "openingBalance": 1200000,
                          "iconKey": "bag",
                          "defaultWallet": true,
                          "active": true,
                          "archived": false
                        }
                        """.trimIndent()
                    )
                }
                else -> MockHttpResponse(404, "{}")
            }
        }.use { server ->
            val (client, api) = buildRetrofit("http://127.0.0.1:${server.port}/")
            try {
                val repo = RemoteFinanceWalletRepository(api) { currentSession }
                val versionBefore = RemoteFinanceWalletRepository.currentInvalidationVersion()

                val createRes = repo.createWallet(
                    RemoteWalletMutationInput(
                        name = "  Ví mới  ",
                        kind = RemoteWalletKind.BANK,
                        openingBalance = 5_000_000L,
                        iconKey = "home",
                        defaultWallet = true,
                        clientUuid = "AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA"
                    )
                ) as RemoteWalletMutationResult.Success
                assertEquals(77L, createRes.data.walletId)
                assertFalse(createRes.idempotencyReplayed)

                val replayRes = repo.createWallet(
                    RemoteWalletMutationInput(
                        name = "Ví mới",
                        kind = RemoteWalletKind.BANK,
                        openingBalance = 5_000_000L,
                        iconKey = "home",
                        defaultWallet = true,
                        clientUuid = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
                    )
                ) as RemoteWalletMutationResult.Success
                assertTrue(replayRes.idempotencyReplayed)

                val updateRes = repo.updateWallet(
                    77L,
                    RemoteWalletMutationInput(
                        name = "Ví đã sửa",
                        kind = RemoteWalletKind.EWALLET,
                        openingBalance = 1_200_000L,
                        iconKey = "bag",
                        defaultWallet = false
                    )
                ) as RemoteWalletMutationResult.Success
                assertEquals(RemoteWalletKind.EWALLET, updateRes.data.kind)

                val archiveRes = repo.archiveWallet(77L, archived = true) as RemoteWalletMutationResult.Success
                assertTrue(archiveRes.data.archived)
                assertFalse(archiveRes.data.active)

                val restoreRes = repo.archiveWallet(77L, archived = false) as RemoteWalletMutationResult.Success
                assertFalse(restoreRes.data.archived)
                assertTrue(restoreRes.data.active)

                val defaultRes = repo.setDefaultWallet(77L) as RemoteWalletMutationResult.Success
                assertTrue(defaultRes.data.defaultWallet)

                assertEquals(versionBefore + 6L, RemoteFinanceWalletRepository.currentInvalidationVersion())
                assertEquals(6, recorded.size)
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
    }

    @Test
    fun mutationsPreRefreshOnceAndNeverAutoRetryOnErrorOrIoExceptionAndSanitizeMessages() = runBlocking {
        var now = System.currentTimeMillis()
        AuthSessionStore.save("expired-jwt", "101", "QA", "qa@example.com", 10L, "refresh-1")
        now += 20_000L

        var refreshCalls = 0
        val fakeAuthApi = object : AuthApi {
            override suspend fun login(request: LoginRequestDto) = error("unused")
            override suspend fun loginWithGoogle(request: GoogleLoginRequestDto) = error("unused")
            override suspend fun register(request: RegisterRequestDto) = error("unused")
            override suspend fun requestRegistrationOtp(request: OtpRegisterRequestDto) = error("unused")
            override suspend fun verifyRegistrationOtp(request: OtpVerifyRequestDto) = error("unused")
            override suspend fun resendRegistrationOtp(request: OtpResendRequestDto) = error("unused")
            override suspend fun requestPasswordReset(request: PasswordResetRequestDto) = error("unused")
            override suspend fun verifyPasswordReset(request: PasswordResetVerifyRequestDto) = error("unused")
            override suspend fun resendPasswordReset(request: PasswordResetResendRequestDto) = error("unused")
            override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequestDto) = error("unused")
            override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> {
                refreshCalls++
                return Response.success(
                    RefreshResponseDto("fresh-jwt-2", "refresh-2", "Bearer", 1800L, 86400L)
                )
            }
            override suspend fun logout(request: LogoutRequestDto) = error("unused")
        }
        val coordinator = SessionRefreshCoordinator(
            apiProvider = { fakeAuthApi },
            snapshotProvider = { AuthSessionStore.snapshotOrNull(now) },
            nowMillisProvider = { now }
        )

        var postCalls = 0
        var putCalls = 0
        var archiveCalls = 0
        var defaultCalls = 0
        val api = object : StubWalletApi() {
            override suspend fun createWallet(authorization: String, request: CreateWalletDto): Response<FinanceWalletDto> {
                postCalls++
                assertEquals("Bearer fresh-jwt-2", authorization)
                return Response.error(401, """{"message":"token expired"}""".toResponseBody())
            }
            override suspend fun updateWallet(authorization: String, walletId: Long, request: UpdateWalletDto): Response<FinanceWalletDto> {
                putCalls++
                throw java.io.IOException("network drop")
            }
            override suspend fun archiveWallet(authorization: String, walletId: Long, request: ArchiveWalletDto): Response<FinanceWalletDto> {
                archiveCalls++
                return Response.error(409, """{"message":"SELECT * FROM wallets failed"}""".toResponseBody())
            }
            override suspend fun setDefaultWallet(authorization: String, walletId: Long): Response<FinanceWalletDto> {
                defaultCalls++
                return Response.error(500, """{"message":"Archived wallet cannot be set as default"}""".toResponseBody())
            }
        }

        val repo = RemoteFinanceWalletRepository(
            api = api,
            sessionProvider = { AuthSessionStore.snapshotOrNull(now) },
            sessionRefresher = { coordinator.refresh(it) },
            nowMillisProvider = { now }
        )

        val res401 = repo.createWallet(RemoteWalletMutationInput("Ví A", RemoteWalletKind.CASH, 0L))
        assertEquals(RemoteWalletMutationResult.AuthenticationRequired, res401)
        assertEquals(1, refreshCalls)
        assertEquals(1, postCalls) // Never retries POST even after 401

        val resIo = repo.updateWallet(1L, RemoteWalletMutationInput("Ví A", RemoteWalletKind.CASH, 100L))
        assertEquals(RemoteWalletMutationResult.NetworkError, resIo)
        assertEquals(1, putCalls) // Never retries PUT on IOException

        val resSqlLeak = repo.archiveWallet(1L, true) as RemoteWalletMutationResult.Conflict
        assertNull(resSqlLeak.message) // SQL leak stripped
        assertEquals(1, archiveCalls)

        val res500 = repo.setDefaultWallet(1L) as RemoteWalletMutationResult.ServerError
        assertEquals(500, res500.statusCode)
        assertEquals("Archived wallet cannot be set as default", res500.message)
        assertEquals(1, defaultCalls)
    }

    @Test
    fun fetchWalletDetailDoesNotOverwriteListStateAndValidatesBalanceSnapshot() = runBlocking {
        val api = object : StubWalletApi() {
            override suspend fun getWallets(authorization: String, includeArchived: Boolean?) =
                Response.success(listOf(walletDto(1L, name = "Ví 1"), walletDto(2L, name = "Ví 2")))
            override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?) =
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 2,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(2_000_000L),
                        totalAssignedIncome = BigDecimal.valueOf(1_000_000L),
                        totalAssignedExpense = BigDecimal.valueOf(400_000L),
                        totalCurrentBalance = BigDecimal.valueOf(2_600_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(1L, name = "Ví 1"), balanceDto(2L, name = "Ví 2"))
                    )
                )
            override suspend fun getWallet(authorization: String, walletId: Long) =
                Response.success(walletDto(2L, name = "Ví 2"))
            override suspend fun getWalletBalance(authorization: String, walletId: Long) =
                Response.success(
                    balanceDto(
                        id = 2L,
                        name = "Ví 2",
                        income = null,
                        expense = null,
                        incoming = null,
                        outgoing = null,
                        current = null,
                        status = "UNAVAILABLE_FRACTIONAL_AMOUNT"
                    )
                )
        }
        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val listState = repo.load()
        assertTrue(listState is RemoteFinanceWalletState.Success)

        val detail = repo.fetchWalletDetail(2L) as RemoteWalletDetailResult.Success
        assertEquals(2L, detail.item.metadata.walletId)
        assertNull(detail.item.balance?.currentBalance)
        assertEquals(RemoteBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, detail.item.balance?.calculationStatus)
        assertTrue(repo.state is RemoteFinanceWalletState.Success)
        assertEquals(2, (repo.state as RemoteFinanceWalletState.Success).items.size)
    }
}
