
package com.moneylens.app.data.remote

import android.os.Build
import com.moneylens.app.BuildConfig
import com.moneylens.app.data.remote.auth.AuthApi
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.BindException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

object ApiClient {

    // Debug can target the emulator or a physical device using ADB reverse.
    private const val BASE_URL = BuildConfig.API_BASE_URL
    internal const val DEFAULT_READ_TIMEOUT_SECONDS = 20
    internal const val EMAIL_DELIVERY_READ_TIMEOUT_SECONDS = 70
    private const val MAX_GET_TRANSIENT_RETRIES = 1
    private const val CONNECTION_POOL_MAX_IDLE = 5
    private const val CONNECTION_POOL_KEEP_ALIVE_SECONDS = 30L

    private val EMAIL_DELIVERY_AUTH_PATHS = setOf(
        "/api/auth/register/request",
        "/api/auth/register/resend",
        "/api/auth/password-reset/request",
        "/api/auth/password-reset/resend",
        "/api/auth/password-reset/confirm",
    )

    internal fun readTimeoutSecondsForPath(encodedPath: String): Int =
        if (encodedPath in EMAIL_DELIVERY_AUTH_PATHS) {
            EMAIL_DELIVERY_READ_TIMEOUT_SECONDS
        } else {
            DEFAULT_READ_TIMEOUT_SECONDS
        }

    internal fun isLikelyAndroidEmulator(
        fingerprint: String? = Build.FINGERPRINT,
        model: String? = Build.MODEL,
        hardware: String? = Build.HARDWARE,
        product: String? = Build.PRODUCT,
        brand: String? = Build.BRAND,
        device: String? = Build.DEVICE
    ): Boolean {
        val fp = fingerprint.orEmpty().lowercase()
        val md = model.orEmpty().lowercase()
        val hw = hardware.orEmpty().lowercase()
        val pd = product.orEmpty().lowercase()
        val br = brand.orEmpty().lowercase()
        val dv = device.orEmpty().lowercase()
        return fp.startsWith("generic") ||
            fp.startsWith("unknown") ||
            fp.contains("emulator") ||
            md.contains("google_sdk") ||
            md.contains("emulator") ||
            md.contains("android sdk built for") ||
            md.contains("sdk_gphone") ||
            hw.contains("goldfish") ||
            hw.contains("ranchu") ||
            pd.contains("sdk_gphone") ||
            pd.contains("sdk_google") ||
            pd.contains("emulator") ||
            (br.startsWith("generic") && dv.startsWith("generic"))
    }

    private fun isStaleSocketMessage(message: String?): Boolean {
        val normalized = message?.lowercase()?.trim().orEmpty()
        if (normalized.isEmpty()) return false
        return normalized.contains("connection reset") ||
            normalized.contains("econnreset") ||
            normalized.contains("broken pipe") ||
            normalized.contains("epipe") ||
            normalized.contains("connection abort") ||
            normalized.contains("connection was aborted") ||
            normalized.contains("econnaborted")
    }

    internal fun isRetryableStaleGetException(error: Throwable): Boolean {
        if (error is InterruptedIOException ||
            error is UnknownHostException ||
            error is SSLException ||
            error is ConnectException ||
            error is NoRouteToHostException ||
            error is PortUnreachableException ||
            error is BindException
        ) {
            return false
        }
        if (error is EOFException) {
            return true
        }
        if (error is SocketException) {
            if (isStaleSocketMessage(error.message)) {
                return true
            }
            val cause = error.cause
            return cause != null && cause !== error && isRetryableStaleGetException(cause)
        }
        val cause = error.cause
        return cause != null && cause !== error && isRetryableStaleGetException(cause)
    }

    private fun proceedWithGetEmulatorHostFallback(
        chain: Interceptor.Chain,
        request: Request,
        isDebug: Boolean,
        isEmulator: Boolean,
        preferEmulatorHostAlias: AtomicBoolean
    ): Response {
        val canFallbackToEmulatorHost = isDebug &&
            isEmulator &&
            (request.url.host == "127.0.0.1" || request.url.host == "localhost")

        if (!canFallbackToEmulatorHost) {
            return chain.proceed(request)
        }

        if (preferEmulatorHostAlias.get()) {
            val aliasRequest = request.newBuilder()
                .url(request.url.newBuilder().host("10.0.2.2").build())
                .build()
            return chain.proceed(aliasRequest)
        }

        return try {
            chain.proceed(request)
        } catch (_: ConnectException) {
            preferEmulatorHostAlias.set(true)
            val aliasRequest = request.newBuilder()
                .url(request.url.newBuilder().host("10.0.2.2").build())
                .build()
            chain.proceed(aliasRequest)
        }
    }

    internal fun buildHttpClient(
        isDebug: Boolean = BuildConfig.DEBUG,
        isEmulator: Boolean = isLikelyAndroidEmulator(),
        readTimeoutSeconds: Long = DEFAULT_READ_TIMEOUT_SECONDS.toLong()
    ): OkHttpClient {
        val preferEmulatorHostAlias = AtomicBoolean(false)
        val connectionPool = ConnectionPool(
            CONNECTION_POOL_MAX_IDLE,
            CONNECTION_POOL_KEEP_ALIVE_SECONDS,
            TimeUnit.SECONDS
        )
        return OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .connectionPool(connectionPool)
            // Never allow transport-level auto-retry across non-idempotent mutations (POST/PUT/PATCH/DELETE).
            .retryOnConnectionFailure(false)
            .addInterceptor { chain ->
                val originalRequest = chain.request()
                val pathTimeoutSeconds = readTimeoutSecondsForPath(originalRequest.url.encodedPath)
                val timedChain = if (pathTimeoutSeconds != DEFAULT_READ_TIMEOUT_SECONDS) {
                    chain.withReadTimeout(pathTimeoutSeconds, TimeUnit.SECONDS)
                } else {
                    chain
                }

                // Non-GET mutations (POST/PUT/PATCH/DELETE) must execute chain.proceed() strictly once
                // without host fallback or automatic retry on any IOException/ConnectException.
                if (!originalRequest.method.equals("GET", ignoreCase = true)) {
                    return@addInterceptor timedChain.proceed(originalRequest)
                }

                var attempt = 0
                var response: Response? = null
                while (response == null) {
                    try {
                        response = proceedWithGetEmulatorHostFallback(
                            chain = timedChain,
                            request = originalRequest,
                            isDebug = isDebug,
                            isEmulator = isEmulator,
                            preferEmulatorHostAlias = preferEmulatorHostAlias
                        )
                    } catch (e: IOException) {
                        val canRetryGet = attempt < MAX_GET_TRANSIENT_RETRIES &&
                            !timedChain.call().isCanceled() &&
                            isRetryableStaleGetException(e)
                        if (!canRetryGet) {
                            throw e
                        }
                        attempt += 1
                        connectionPool.evictAll()
                    }
                }
                response
            }
            .build()
    }

    internal val httpClient: OkHttpClient by lazy {
        buildHttpClient()
    }

    private val retrofit: Retrofit by lazy {
        check(BASE_URL.isNotBlank()) { "Backend URL is not configured for this build." }
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(httpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    val transactionApi: com.moneylens.app.data.remote.transaction.TransactionApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.transaction.TransactionApi::class.java)
    }

    val authApi: AuthApi by lazy {
        retrofit.create(AuthApi::class.java)
    }

    val financeCategoryApi: com.moneylens.app.data.remote.finance.FinanceCategoryApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.finance.FinanceCategoryApi::class.java)
    }

    val financeWalletApi: com.moneylens.app.data.remote.finance.FinanceWalletApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.finance.FinanceWalletApi::class.java)
    }

    val savingsApi: com.moneylens.app.data.remote.finance.SavingsApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.finance.SavingsApi::class.java)
    }

    val transactionWalletApi: com.moneylens.app.data.remote.finance.TransactionWalletApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.finance.TransactionWalletApi::class.java)
    }

    val walletTransferApi: com.moneylens.app.data.remote.finance.WalletTransferApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.finance.WalletTransferApi::class.java)
    }

    val monthlyBudgetApi: com.moneylens.app.data.remote.finance.MonthlyBudgetApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.finance.MonthlyBudgetApi::class.java)
    }

    val smartSnapScanApi: com.moneylens.app.data.remote.smartsnap.SmartSnapScanApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.smartsnap.SmartSnapScanApi::class.java)
    }

    val receiptImageApi: com.moneylens.app.data.remote.smartsnap.ReceiptImageApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.smartsnap.ReceiptImageApi::class.java)
    }

    internal val smartSnapCommitLookupApi: com.moneylens.app.data.remote.smartsnap.SmartSnapCommitLookupApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.smartsnap.SmartSnapCommitLookupApi::class.java)
    }

    val smartSnapHybridApi: com.moneylens.app.data.remote.smartsnap.SmartSnapHybridApi by lazy {
        retrofit.create(com.moneylens.app.data.remote.smartsnap.SmartSnapHybridApi::class.java)
    }
}
