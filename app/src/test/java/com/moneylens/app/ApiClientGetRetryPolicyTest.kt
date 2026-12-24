package com.moneylens.app

import com.moneylens.app.data.remote.ApiClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.EOFException
import java.io.IOException
import java.io.InputStreamReader
import java.io.InterruptedIOException
import java.net.BindException
import java.net.ConnectException
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

class ApiClientGetRetryPolicyTest {

    private val serversToClose = mutableListOf<ServerSocket>()

    @After
    fun tearDown() {
        serversToClose.forEach { runCatching { it.close() } }
        serversToClose.clear()
    }

    private fun startScriptedTcpServer(
        handler: (attemptIndex: Int, methodLine: String, socket: Socket) -> Unit
    ): Pair<Int, AtomicInteger> {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        serversToClose.add(server)
        val attempts = AtomicInteger(0)

        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                thread(isDaemon = true) {
                    socket.use { client ->
                        val reader = BufferedReader(
                            InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8)
                        )
                        while (!client.isClosed && !server.isClosed) {
                            val requestLine = try {
                                reader.readLine()
                            } catch (_: IOException) {
                                null
                            } ?: break
                            var contentLength = 0
                            while (true) {
                                val headerLine = reader.readLine() ?: break
                                if (headerLine.isEmpty()) break
                                if (headerLine.startsWith("Content-Length:", ignoreCase = true)) {
                                    contentLength = headerLine.substringAfter(":").trim().toIntOrNull() ?: 0
                                }
                            }
                            if (contentLength > 0) {
                                val buf = CharArray(contentLength)
                                var readTotal = 0
                                while (readTotal < contentLength) {
                                    val r = reader.read(buf, readTotal, contentLength - readTotal)
                                    if (r <= 0) break
                                    readTotal += r
                                }
                            }
                            val index = attempts.incrementAndGet()
                            handler(index, requestLine, client)
                            if (client.isClosed) break
                        }
                    }
                }
            }
        }
        return server.localPort to attempts
    }

    private fun writeHttpResponse(
        socket: Socket,
        statusLine: String,
        body: String,
        keepAlive: Boolean = false
    ) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val connHeader = if (keepAlive) "keep-alive" else "close"
        val headers = buildString {
            append("HTTP/1.1 ").append(statusLine).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Connection: ").append(connHeader).append("\r\n")
            append("\r\n")
        }
        val out = socket.getOutputStream()
        out.write(headers.toByteArray(StandardCharsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    @Test
    fun getRequest_retriesOnceOnStaleSocketDrop_andSucceeds() {
        val (port, attempts) = startScriptedTcpServer { attempt, _, socket ->
            if (attempt == 1) {
                socket.close()
            } else {
                writeHttpResponse(socket, "200 OK", """{"ok":true}""")
            }
        }

        val client = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
        val request = Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/finance/categories")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            assertEquals(200, response.code)
            assertEquals("""{"ok":true}""", response.body?.string())
        }
        assertEquals(2, attempts.get())
    }

    @Test
    fun getRequest_recoversWhenIdleKeepAliveConnectionIsClosedAfterPriorRequest() {
        val firstClosed = CountDownLatch(1)
        val (port, attempts) = startScriptedTcpServer { attempt, _, socket ->
            when (attempt) {
                1 -> {
                    writeHttpResponse(socket, "200 OK", """{"step":1}""", keepAlive = true)
                    // Simulate backend/adb-reverse closing an idle keep-alive socket after delay
                    Thread.sleep(60)
                    socket.close()
                    firstClosed.countDown()
                }
                else -> {
                    writeHttpResponse(socket, "200 OK", """{"step":2}""", keepAlive = false)
                }
            }
        }

        val client = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
        val postReq = Request.Builder()
            .url("http://127.0.0.1:$port/api/auth/login")
            .post("""{"email":"a@b.c"}""".toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(postReq).execute().use { res ->
            assertEquals(200, res.code)
        }

        assertTrue(firstClosed.await(2, TimeUnit.SECONDS))

        val getReq = Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/finance/categories")
            .get()
            .build()
        client.newCall(getReq).execute().use { res ->
            assertEquals(200, res.code)
            assertEquals("""{"step":2}""", res.body?.string())
        }
        assertTrue("Expected at least 2 total server attempts, got ${attempts.get()}", attempts.get() >= 2)
        assertTrue("Expected at most 3 total server attempts (1 POST + max 2 GET), got ${attempts.get()}", attempts.get() <= 3)
    }

    @Test
    fun getRequest_stopsAfterSingleRetry_whenSocketDropsPersistently() {
        val (port, attempts) = startScriptedTcpServer { _, _, socket ->
            socket.close()
        }

        val client = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
        val request = Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/finance/categories")
            .get()
            .build()

        try {
            client.newCall(request).execute()
            fail("Expected IOException when socket drops on both attempts")
        } catch (_: IOException) {
            // Expected
        }
        assertEquals(2, attempts.get())
    }

    @Test
    fun getRequest_doesNotRetryOnReadTimeout() {
        val (port, attempts) = startScriptedTcpServer { _, _, socket ->
            try {
                Thread.sleep(2_000)
            } catch (_: InterruptedException) {
            }
            runCatching { socket.close() }
        }

        val client = ApiClient.buildHttpClient(
            isDebug = false,
            isEmulator = false,
            readTimeoutSeconds = 1L
        )
        val request = Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/finance/categories")
            .get()
            .build()

        try {
            client.newCall(request).execute()
            fail("Expected InterruptedIOException on read timeout")
        } catch (_: InterruptedIOException) {
            // Expected
        }
        assertEquals(1, attempts.get())
    }

    @Test
    fun getRequest_doesNotRetryWhenCallIsCanceled() {
        lateinit var callRef: okhttp3.Call
        val (port, attempts) = startScriptedTcpServer { _, _, socket ->
            callRef.cancel()
            socket.close()
        }

        val client = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
        val request = Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/finance/categories")
            .get()
            .build()
        callRef = client.newCall(request)

        try {
            callRef.execute()
            fail("Expected IOException on canceled call")
        } catch (_: IOException) {
            // Expected
        }
        assertEquals(1, attempts.get())
    }

    @Test
    fun getRequest_doesNotRetryOnHttpErrorStatus() {
        val (port, attempts) = startScriptedTcpServer { _, _, socket ->
            writeHttpResponse(socket, "500 Internal Server Error", """{"message":"boom"}""")
        }

        val client = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
        val request = Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/finance/categories")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            assertEquals(500, response.code)
        }
        assertEquals(1, attempts.get())
    }

    @Test
    fun mutations_neverAutoRetryOnSocketDrop() {
        val methods = listOf("POST", "PUT", "PATCH", "DELETE")
        val jsonBody = """{"name":"Test"}""".toRequestBody("application/json".toMediaType())

        for (method in methods) {
            val (port, attempts) = startScriptedTcpServer { _, _, socket ->
                socket.close()
            }

            val client = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
            val builder = Request.Builder()
                .url("http://127.0.0.1:$port/api/v1/finance/categories")
            val request = when (method) {
                "POST" -> builder.post(jsonBody).build()
                "PUT" -> builder.put(jsonBody).build()
                "PATCH" -> builder.patch(jsonBody).build()
                "DELETE" -> builder.delete(jsonBody).build()
                else -> error("Unsupported method $method")
            }

            val threwIo = AtomicBoolean(false)
            try {
                client.newCall(request).execute()
            } catch (_: IOException) {
                threwIo.set(true)
            }
            assertTrue("Expected IOException for $method when socket dropped", threwIo.get())
            assertEquals("Mutation $method must NEVER retry on socket drop", 1, attempts.get())
        }
    }

    @Test
    fun getRequest_retriesOnceOnSocketExceptionReset_andSucceeds() {
        val attempts = AtomicInteger(0)
        val client = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
            .newBuilder()
            .addInterceptor { chain ->
                if (attempts.incrementAndGet() == 1) {
                    throw SocketException("Connection reset")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"ok":true}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        try {
            val request = Request.Builder()
                .url("http://127.0.0.1:8081/api/v1/finance/categories")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
            }
            assertEquals(2, attempts.get())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun getRequest_doesNotRetryOnUnknownHostException() {
        val attempts = AtomicInteger(0)
        val client = ApiClient.buildHttpClient(isDebug = true, isEmulator = true)
            .newBuilder()
            .addInterceptor {
                attempts.incrementAndGet()
                throw UnknownHostException("Unable to resolve host")
            }
            .build()

        try {
            val request = Request.Builder()
                .url("http://127.0.0.1:8081/api/v1/finance/categories")
                .get()
                .build()
            try {
                client.newCall(request).execute()
                fail("Expected UnknownHostException")
            } catch (_: UnknownHostException) {
                // Expected
            }
            assertEquals(1, attempts.get())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun getRequest_doesNotRetryOnSslException() {
        val attempts = AtomicInteger(0)
        val client = ApiClient.buildHttpClient(isDebug = true, isEmulator = true)
            .newBuilder()
            .addInterceptor {
                attempts.incrementAndGet()
                throw SSLException("SSL handshake aborted")
            }
            .build()

        try {
            val request = Request.Builder()
                .url("https://api.example.com/api/v1/finance/categories")
                .get()
                .build()
            try {
                client.newCall(request).execute()
                fail("Expected SSLException")
            } catch (_: SSLException) {
                // Expected
            }
            assertEquals(1, attempts.get())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun getRequest_doesNotRetryOnConnectException() {
        val directAttempts = AtomicInteger(0)
        val directClient = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
            .newBuilder()
            .addInterceptor {
                directAttempts.incrementAndGet()
                throw ConnectException("Failed to connect to /127.0.0.1:8081")
            }
            .build()

        try {
            val request = Request.Builder()
                .url("http://127.0.0.1:8081/api/v1/finance/categories")
                .get()
                .build()
            try {
                directClient.newCall(request).execute()
                fail("Expected ConnectException")
            } catch (_: ConnectException) {
                // Expected
            }
            assertEquals(1, directAttempts.get())
        } finally {
            directClient.connectionPool.evictAll()
            directClient.dispatcher.executorService.shutdown()
        }

        // Even on debug emulator where 127.0.0.1 -> 10.0.2.2 host alias is tried once,
        // ConnectException from 10.0.2.2 must NOT trigger a stale-GET retry.
        val emulatorHosts = mutableListOf<String>()
        val emulatorClient = ApiClient.buildHttpClient(isDebug = true, isEmulator = true)
            .newBuilder()
            .addInterceptor { chain ->
                emulatorHosts += chain.request().url.host
                throw ConnectException("Failed to connect to /${chain.request().url.host}:8081")
            }
            .build()

        try {
            val request = Request.Builder()
                .url("http://127.0.0.1:8081/api/v1/finance/categories")
                .get()
                .build()
            try {
                emulatorClient.newCall(request).execute()
                fail("Expected ConnectException")
            } catch (_: ConnectException) {
                // Expected
            }
            assertEquals(listOf("127.0.0.1", "10.0.2.2"), emulatorHosts)
        } finally {
            emulatorClient.connectionPool.evictAll()
            emulatorClient.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun getRequest_allowsEmulatorHostAliasFallbackOnlyForGet() {
        val observedHosts = mutableListOf<String>()
        val emulatorClient = ApiClient.buildHttpClient(isDebug = true, isEmulator = true)
            .newBuilder()
            .addInterceptor { chain ->
                val host = chain.request().url.host
                observedHosts += host
                if (host == "127.0.0.1") {
                    throw ConnectException("Failed to connect to /127.0.0.1:8081")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"ok":true}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        try {
            val request = Request.Builder()
                .url("http://127.0.0.1:8081/api/v1/finance/categories")
                .get()
                .build()
            emulatorClient.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
            }
            assertEquals(listOf("127.0.0.1", "10.0.2.2"), observedHosts)
        } finally {
            emulatorClient.connectionPool.evictAll()
            emulatorClient.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun mutations_inDebugEmulatorConfig_neverFallbackToHostAliasAndNeverRetry() {
        val methods = listOf("POST", "PUT", "PATCH", "DELETE")
        val jsonBody = """{"name":"Test"}""".toRequestBody("application/json".toMediaType())
        val failureFactories: List<Pair<String, () -> IOException>> = listOf(
            "ConnectException" to { ConnectException("Failed to connect to /127.0.0.1:8081") },
            "EOFException" to { EOFException("Unexpected end of stream") },
            "SocketException" to { SocketException("Connection reset") }
        )

        for ((label, errorFactory) in failureFactories) {
            for (method in methods) {
                val observedHosts = mutableListOf<String>()
                val emulatorClient = ApiClient.buildHttpClient(isDebug = true, isEmulator = true)
                    .newBuilder()
                    .addInterceptor { chain ->
                        observedHosts += chain.request().url.host
                        throw errorFactory()
                    }
                    .build()

                try {
                    val builder = Request.Builder()
                        .url("http://127.0.0.1:8081/api/v1/finance/categories")
                    val request = when (method) {
                        "POST" -> builder.post(jsonBody).build()
                        "PUT" -> builder.put(jsonBody).build()
                        "PATCH" -> builder.patch(jsonBody).build()
                        "DELETE" -> builder.delete(jsonBody).build()
                        else -> error("Unsupported method $method")
                    }

                    try {
                        emulatorClient.newCall(request).execute()
                        fail("Expected IOException for $method ($label)")
                    } catch (_: IOException) {
                        // Expected
                    }
                    assertEquals(
                        "Mutation $method under $label must call 127.0.0.1 strictly once with no 10.0.2.2 fallback and no retry",
                        listOf("127.0.0.1"),
                        observedHosts
                    )
                } finally {
                    emulatorClient.connectionPool.evictAll()
                    emulatorClient.dispatcher.executorService.shutdown()
                }
            }
        }
    }

    @Test
    fun getRequest_doesNotRetryOnNonStaleSocketExceptions() {
        val nonStaleErrors: List<Pair<String, () -> IOException>> = listOf(
            "NoRouteToHostException" to { NoRouteToHostException("No route to host") },
            "PortUnreachableException" to { PortUnreachableException("ICMP Port Unreachable") },
            "BindException" to { BindException("Address already in use") },
            "NetworkUnreachable" to { SocketException("Network is unreachable") },
            "HostUnreachable" to { SocketException("Host is unreachable") },
            "ConnectionRefused" to { SocketException("Connection refused") },
            "PermissionDenied" to { SocketException("Permission denied") },
            "EmptyMessageSocketException" to { SocketException() },
            "WrappedConnectException" to {
                SocketException("Read failed").apply { initCause(ConnectException("Refused")) }
            }
        )

        for ((label, errorFactory) in nonStaleErrors) {
            val attempts = AtomicInteger(0)
            val client = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
                .newBuilder()
                .addInterceptor {
                    attempts.incrementAndGet()
                    throw errorFactory()
                }
                .build()

            try {
                val request = Request.Builder()
                    .url("http://127.0.0.1:8081/api/v1/finance/categories")
                    .get()
                    .build()
                try {
                    client.newCall(request).execute()
                    fail("Expected IOException for $label")
                } catch (_: IOException) {
                    // Expected
                }
                assertEquals("Non-stale SocketException ($label) must NOT retry", 1, attempts.get())
            } finally {
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    @Test
    fun getRequest_retriesOnceOnStaleSocketExceptions_andSucceeds() {
        val staleErrors: List<Pair<String, () -> SocketException>> = listOf(
            "ConnectionReset" to { SocketException("Connection reset") },
            "ConnectionResetByPeer" to { SocketException("recvfrom failed: ECONNRESET (Connection reset by peer)") },
            "BrokenPipe" to { SocketException("sendto failed: EPIPE (Broken pipe)") },
            "ConnectionAborted" to { SocketException("Software caused connection abort") }
        )

        for ((label, errorFactory) in staleErrors) {
            val attempts = AtomicInteger(0)
            val client = ApiClient.buildHttpClient(isDebug = false, isEmulator = false)
                .newBuilder()
                .addInterceptor { chain ->
                    if (attempts.incrementAndGet() == 1) {
                        throw errorFactory()
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"ok":true}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()

            try {
                val request = Request.Builder()
                    .url("http://127.0.0.1:8081/api/v1/finance/categories")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    assertEquals("Expected 200 OK after 1 stale retry for $label", 200, response.code)
                }
                assertEquals("Expected exactly 2 attempts for $label", 2, attempts.get())
            } finally {
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
            }
        }
    }
}
