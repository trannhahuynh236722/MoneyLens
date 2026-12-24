package com.moneylens.app.buddy

import com.moneylens.app.BuildConfig
import com.moneylens.app.data.auth.AuthSessionStore
import com.google.gson.JsonParseException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.BufferedSink
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal const val BUDDY_INPUT_LIMIT = 1000
private const val OUTPUT_CHAR_LIMIT = 1500
private const val CONTEXT_TURNS = 3
private const val CONTEXT_MESSAGE_LIMIT = 400
private const val OUTPUT_TOKEN_LIMIT = 384

internal data class BuddyExchange(val input: String, val reply: String)
internal data class BuddyChatTurn(val input: String, val result: BuddyAssistantResult, val sentOnline: Boolean = false)

internal fun buddyOnlineHistory(turns: List<BuddyChatTurn>): List<BuddyExchange> = turns.mapNotNull { turn ->
    if (!turn.sentOnline) null else (turn.result as? BuddyAssistantResult.Reply)?.let {
        BuddyExchange(turn.input, it.text)
    }
}
internal data class BuddyMessage(val role: String, val text: String)
internal data class BuddyAssistantRequest(
    val mode: String,
    val messages: List<BuddyMessage>,
    val targetLanguage: String?,
    val maxOutputTokens: Int
)

internal data class BuddyAssistantResponse(val text: String?)

internal interface BuddyAssistantApi {
    @POST("api/buddy/assistant")
    suspend fun submit(
        @Header("Authorization") authorization: String,
        @Body request: BuddyAssistantRequest
    ): Response<BuddyAssistantResponse>
}

internal class BuddyAssistantAdapter(
    private val enabled: Boolean,
    private val api: () -> BuddyAssistantApi,
    private val accessToken: () -> String?
) {
    suspend fun respond(
        mode: BuddyAssistantMode,
        input: String,
        direction: BuddyTranslationDirection,
        history: List<BuddyExchange> = emptyList()
    ): BuddyAssistantResult {
        val text = input.trim()
        if (text.isEmpty() || text.length > BUDDY_INPUT_LIMIT) {
            return failure("Hãy nhập văn bản từ 1 đến $BUDDY_INPUT_LIMIT ký tự.")
        }
        if (!enabled) return BuddyAssistantPreview.respond(mode, text, direction)
        val token = accessToken()?.takeIf { it.isNotBlank() }
            ?: return failure("Hãy đăng nhập để sử dụng dịch vụ AI.")

        val chat = mode == BuddyAssistantMode.CHAT
        val messages = buildList {
            if (chat) {
                history.takeLast(CONTEXT_TURNS).forEach { exchange ->
                    add(BuddyMessage("user", exchange.input.take(CONTEXT_MESSAGE_LIMIT)))
                    add(BuddyMessage("assistant", exchange.reply.take(CONTEXT_MESSAGE_LIMIT)))
                }
            }
            add(BuddyMessage("user", text))
        }
        val request = BuddyAssistantRequest(
            mode = if (chat) "chat" else "translate",
            messages = messages,
            targetLanguage = if (chat) null else direction.outputLocale.language,
            maxOutputTokens = OUTPUT_TOKEN_LIMIT
        )

        return try {
            val response = api().submit("Bearer $token", request)
            currentCoroutineContext().ensureActive()
            if (!response.isSuccessful) {
                response.errorBody()?.close()
                return when (response.code()) {
                    401, 403 -> failure("Phiên đăng nhập hết hạn hoặc chưa được cấp quyền sử dụng AI.")
                    429 -> failure("Đã đạt giới hạn yêu cầu AI. Hãy thử lại sau.")
                    503 -> failure("Dịch vụ AI đang tạm gián đoạn. Hãy thử lại sau.")
                    else -> failure("Dịch vụ AI không thể xử lý yêu cầu.")
                }
            }
            val reply = response.body()?.text?.trim()?.takeIf { it.isNotEmpty() }
                ?: return failure("Dịch vụ AI chưa trả về nội dung.")
            BuddyAssistantResult.Reply(
                reply.take(OUTPUT_CHAR_LIMIT),
                if (chat) Locale.forLanguageTag("vi-VN") else direction.outputLocale
            )
        } catch (_: InterruptedIOException) {
            currentCoroutineContext().ensureActive()
            failure("Dịch vụ AI phản hồi quá thời gian chờ. Hãy thử lại.")
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            failure("Không kết nối được dịch vụ AI. Hãy thử lại.")
        } catch (_: JsonParseException) {
            failure("Dịch vụ AI trả về dữ liệu không hợp lệ.")
        }
    }

    private fun failure(message: String) = BuddyAssistantResult.Unsupported(message)
}

internal object BuddyAssistantService {
    val liveEnabled = BuildConfig.DEBUG && BuildConfig.BUDDY_ASSISTANT_LIVE

    private val api by lazy {
        val client = OkHttpClient.Builder()
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .addInterceptor { chain ->
                val request = chain.request()
                val body = checkNotNull(request.body)
                val oneShot = object : RequestBody() {
                    override fun contentType() = body.contentType()
                    override fun contentLength() = body.contentLength()
                    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
                    // Also prevents status-driven resubmission, such as 503 with Retry-After: 0.
                    override fun isOneShot() = true
                }
                chain.proceed(request.newBuilder().post(oneShot).build())
            }
            .build()
        Retrofit.Builder()
            .baseUrl(BuildConfig.API_BASE_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(BuddyAssistantApi::class.java)
    }

    val adapter = BuddyAssistantAdapter(liveEnabled, { api }) {
        AuthSessionStore.snapshotOrNull()?.accessToken
    }
}
