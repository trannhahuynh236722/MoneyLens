package com.moneylens.app.data.smartsnap

import com.google.gson.Gson
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.DefaultSessionRefreshCoordinator
import com.moneylens.app.data.auth.SessionRefreshResult
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.smartsnap.CloudConsentAttestationDto
import com.moneylens.app.data.remote.smartsnap.HybridAnalyzeRequestDto
import com.moneylens.app.data.remote.smartsnap.HybridAnalyzeResponseDto
import com.moneylens.app.data.remote.smartsnap.HybridStatusResponseDto
import com.moneylens.app.data.remote.smartsnap.SmartSnapHybridApi
import com.moneylens.app.data.remote.smartsnap.SmartSnapHybridErrorDto
import kotlinx.coroutines.CancellationException
import retrofit2.Response
import java.io.IOException
import java.util.Locale
import java.util.UUID

private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")

sealed interface HybridStatusOutcome {
    data class Available(val status: HybridStatusResponseDto) : HybridStatusOutcome
    data class Unavailable(val reasonVi: String, val diagnostic: RecognitionDiagnostic = RecognitionDiagnostic.UNKNOWN) : HybridStatusOutcome
}

sealed interface HybridCloudOutcome {
    data class Success(
        val response: HybridAnalyzeResponseDto,
        val output: GeminiStructuredOutputDto
    ) : HybridCloudOutcome

    data class FallbackToLocal(
        val code: String,
        val reasonVi: String
    ) : HybridCloudOutcome

    data class ConsentOrPrivacyBlocked(
        val code: String,
        val reasonVi: String
    ) : HybridCloudOutcome

    data class RateLimited(
        val retryAfterSeconds: Long?,
        val reasonVi: String
    ) : HybridCloudOutcome

    data object AuthenticationRequired : HybridCloudOutcome
    data object SessionChanged : HybridCloudOutcome
}

/**
 * Backend-mediated Hybrid AI client repository.
 * - Never calls Google Gemini directly or embeds API keys.
 * - Never auto-retries POST /hybrid-analyze on IOException or timeout.
 * - Fails closed locally if explicit consent, age >= 18, crop preview, or privacy checks fail.
 * - Falls back gracefully to local Quick Scan & Product Memory whenever cloud AI is disabled, rate-limited, or offline.
 */
class HybridCloudAnalysisRepository internal constructor(
    api: SmartSnapHybridApi?,
    private val sessionProvider: () -> AuthSessionSnapshot?,
    private val sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
    private val nowMillisProvider: () -> Long = { System.currentTimeMillis() }
) {
    @JvmOverloads
    constructor(
        api: SmartSnapHybridApi? = null,
        sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() }
    ) : this(
        api = api,
        sessionProvider = sessionProvider,
        sessionRefresher = if (api == null) ({ snap -> DefaultSessionRefreshCoordinator.refresh(snap) }) else null
    )

    private val api by lazy { api ?: ApiClient.smartSnapHybridApi }
    private val gson = Gson()

    suspend fun fetchStatus(): HybridStatusOutcome {
        val owner = sessionProvider()
            ?: return HybridStatusOutcome.Unavailable("Chế độ cục bộ đang hoạt động; phân tích sâu AI Cloud yêu cầu đăng nhập.")

        android.util.Log.d("SmartSnapLive", "--> GET /api/v1/smart-snap/hybrid-status (owner=${owner.loginId})")
        return try {
            var activeOwner = owner
            if (activeOwner.isAccessExpired(nowMillisProvider())) {
                val refreshed = sessionRefresher?.invoke(activeOwner)
                if (refreshed is SessionRefreshResult.Refreshed && refreshed.snapshot.sameLogin(owner)) {
                    activeOwner = refreshed.snapshot
                } else {
                    android.util.Log.d("SmartSnapLive", "<-- GET hybrid-status Unavailable: Session expired")
                    return HybridStatusOutcome.Unavailable("Phiên đăng nhập đã hết hạn; tiếp tục với AI cục bộ.")
                }
            }
            val resp = api.getHybridStatus("Bearer ${activeOwner.accessToken}")
            android.util.Log.d("SmartSnapLive", "<-- GET hybrid-status HTTP ${resp.code()} isSuccessful=${resp.isSuccessful}")
            if (resp.isSuccessful && resp.body() != null) {
                HybridStatusOutcome.Available(resp.body()!!)
            } else {
                android.util.Log.d("SmartSnapLive", "<-- GET hybrid-status HTTP ${resp.code()} errorBody=${resp.errorBody()?.string()}")
                HybridStatusOutcome.Unavailable("Dịch vụ AI Cloud hiện chưa sẵn sàng (${resp.code()}); tiếp tục với AI cục bộ.", RecognitionDiagnostic.cloud(resp.code()))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ioEx: IOException) {
            android.util.Log.d("SmartSnapLive", "<-- GET hybrid-status IOException: ${ioEx.message}")
            HybridStatusOutcome.Unavailable("Không kết nối được máy chủ AI Cloud; tiếp tục với AI cục bộ.", RecognitionDiagnostic.NETWORK_FAILURE)
        } catch (ex: Exception) {
            android.util.Log.d("SmartSnapLive", "<-- GET hybrid-status Exception: ${ex.message}", ex)
            HybridStatusOutcome.Unavailable("Không đọc được trạng thái AI Cloud; tiếp tục với AI cục bộ.", RecognitionDiagnostic.UNKNOWN)
        }
    }

    suspend fun analyzeCroppedProduct(
        croppedImageBase64: String,
        rawOcrHint: String?,
        rawBarcodeHint: String?,
        consent: CloudConsentAttestation,
        clientRequestId: String? = null,
        idempotencyKey: String = UUID.randomUUID().toString().lowercase(Locale.ROOT)
    ): HybridCloudOutcome {
        // 1. Local Consent + Age >= 18 + Privacy Notice Version + Separation from SS-04 check
        if (!consent.cloudConsentAccepted ||
            !consent.cropPreviewConfirmed ||
            !consent.privacyNoticeAcknowledged ||
            !consent.age18Confirmed ||
            !consent.regionNotEeaUkChConfirmed
        ) {
            return HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = "CONSENT_INCOMPLETE",
                reasonVi = "Cần xác nhận đủ điều kiện (ảnh đã cắt, đồng ý điều khoản và >= 18 tuổi) trước khi hỏi AI Online."
            )
        }
        if (consent.privacyNoticeVersion != CloudPrivacyTextSanitizer.PRIVACY_NOTICE_VERSION) {
            return HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = "CONSENT_NOTICE_VERSION_INVALID",
                reasonVi = "Phiên bản thông báo quyền riêng tư chưa khớp (${consent.privacyNoticeVersion}); vui lòng mở lại xem trước ảnh cắt."
            )
        }
        if (consent.trainingConsentIncluded) {
            return HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = "TRAINING_CONSENT_SEPARATE",
                reasonVi = "Sự đồng ý nhận diện sản phẩm không được gộp với đồng ý đóng góp dữ liệu huấn luyện."
            )
        }

        // 2. Client-side fail-closed privacy check BEFORE any upload
        val sanitization = CloudPrivacyTextSanitizer.evaluateForCloud(rawOcrHint, rawBarcodeHint)
        if (!sanitization.isAllowed) {
            return HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = "PRIVACY_SENSITIVE_BLOCKED",
                reasonVi = sanitization.blockReasonVi ?: "Nội dung chứa thông tin nhạy cảm; không gửi lên AI Cloud."
            )
        }

        if (croppedImageBase64.isBlank()) {
            return HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = "EMPTY_IMAGE",
                reasonVi = "Chưa có vùng ảnh đã cắt hợp lệ."
            )
        }
        if (croppedImageBase64.length > CloudImageCropPreparer.MAX_CLOUD_BASE64_CHARS) {
            return HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = "IMAGE_TOO_LARGE",
                reasonVi = "Ảnh đã cắt vượt quá giới hạn dung lượng trước khi giải mã."
            )
        }
        val decodedBytes = runCatching { java.util.Base64.getDecoder().decode(croppedImageBase64) }.getOrNull()
            ?: return HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = "INVALID_BASE64_IMAGE",
                reasonVi = "Dữ liệu ảnh Base64 không hợp lệ."
            )
        val computedCropSha = CloudImageCropPreparer.sha256Hex(decodedBytes)
        val expectedCropSha = consent.cropSha256?.trim()?.lowercase(Locale.ROOT)
        if (expectedCropSha != null) {
            if (!SHA256_HEX_REGEX.matches(expectedCropSha) || expectedCropSha != computedCropSha) {
                return HybridCloudOutcome.ConsentOrPrivacyBlocked(
                    code = "CROP_CONSENT_HASH_MISMATCH",
                    reasonVi = "Vùng ảnh cắt đã thay đổi sau khi xác nhận; vui lòng xem lại và xác nhận lại."
                )
            }
        }
        val cleanedClientReqId = clientRequestId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanedClientReqId != null && cleanedClientReqId.length > 64) {
            return HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = "INVALID_CLIENT_REQUEST_ID",
                reasonVi = "Mã yêu cầu nội bộ không hợp lệ."
            )
        }

        val owner = sessionProvider() ?: return HybridCloudOutcome.AuthenticationRequired

        val request = HybridAnalyzeRequestDto(
            analysisMode = "DEEP_OBJECT",
            croppedImageBase64 = croppedImageBase64,
            ocrHint = sanitization.sanitizedOcrHint,
            barcodeHint = sanitization.sanitizedBarcodeHint,
            consent = CloudConsentAttestationDto(
                cloudConsentAccepted = consent.cloudConsentAccepted,
                age18Confirmed = consent.age18Confirmed,
                cropPreviewConfirmed = consent.cropPreviewConfirmed,
                privacyNoticeAcknowledged = consent.privacyNoticeAcknowledged,
                regionNotEeaUkChConfirmed = consent.regionNotEeaUkChConfirmed,
                trainingConsentIncluded = false,
                privacyNoticeVersion = consent.privacyNoticeVersion,
                cropSha256 = computedCropSha
            ),
            clientRequestId = cleanedClientReqId
        )

        return try {
            var activeOwner = owner
            if (activeOwner.isAccessExpired(nowMillisProvider())) {
                val refresher = sessionRefresher
                if (refresher == null || !activeOwner.hasRefreshToken()) {
                    return HybridCloudOutcome.AuthenticationRequired
                }
                when (val refreshed = refresher(activeOwner)) {
                    is SessionRefreshResult.Refreshed -> {
                        if (!refreshed.snapshot.sameLogin(owner) || sessionProvider()?.sameLogin(owner) != true) {
                            return HybridCloudOutcome.SessionChanged
                        }
                        activeOwner = refreshed.snapshot
                    }
                    SessionRefreshResult.SessionChanged -> return HybridCloudOutcome.SessionChanged
                    SessionRefreshResult.AuthenticationRequired -> return HybridCloudOutcome.AuthenticationRequired
                    SessionRefreshResult.NetworkError -> {
                        return HybridCloudOutcome.FallbackToLocal(
                            code = "OFFLINE_OR_TIMEOUT",
                            reasonVi = "Mất kết nối khi xác thực phiên; tiếp tục sử dụng Quick Scan và Bộ nhớ sản phẩm."
                        )
                    }
                    is SessionRefreshResult.ServerError -> {
                        return HybridCloudOutcome.FallbackToLocal(
                            code = "AUTH_REFRESH_FAILED",
                            reasonVi = "Không làm mới được phiên (${refreshed.statusCode}); tiếp tục bằng AI cục bộ."
                        )
                    }
                }
            }

            // Single-flight POST execution (NEVER auto-retries POST on IOException/timeout)
            android.util.Log.d("SmartSnapLive", "--> POST /api/v1/smart-snap/hybrid-analyze idempotencyKey=$idempotencyKey cropSha=$computedCropSha b64Len=${croppedImageBase64.length}")
            val response = api.analyzeHybrid("Bearer ${activeOwner.accessToken}", idempotencyKey, request)
            val rawErrorString = if (!response.isSuccessful) {
                runCatching { response.errorBody()?.string() }.getOrNull()
            } else null

            android.util.Log.d("SmartSnapLive", "<-- POST hybrid-analyze HTTP ${response.code()} isSuccessful=${response.isSuccessful} errorBody=$rawErrorString")

            if (sessionProvider()?.sameLogin(owner) != true) {
                return HybridCloudOutcome.SessionChanged
            }

            mapResponse(response, rawErrorString)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ioEx: IOException) {
            android.util.Log.d("SmartSnapLive", "<-- POST hybrid-analyze IOException: ${ioEx.message}")
            HybridCloudOutcome.FallbackToLocal(
                code = "NETWORK_FAILURE",
                reasonVi = "Kết nối gián đoạn hoặc quá thời gian chờ (${ioEx.message}); tiếp tục sử dụng AI cục bộ."
            )
        } catch (ex: Exception) {
            android.util.Log.d("SmartSnapLive", "<-- POST hybrid-analyze Exception: ${ex.message}", ex)
            HybridCloudOutcome.FallbackToLocal(
                code = "UNKNOWN",
                reasonVi = "Không thể phân tích AI Cloud lúc này (${ex.message}); ứng dụng giữ nguyên kết quả AI cục bộ."
            )
        }
    }

    private fun mapResponse(response: Response<HybridAnalyzeResponseDto>, rawErrorString: String?): HybridCloudOutcome {
        val code = response.code()
        if (code == 200) {
            val body = response.body()
            val output = body?.structuredOutput
            if (body != null && output != null) {
                return HybridCloudOutcome.Success(body, output)
            }
            return HybridCloudOutcome.FallbackToLocal(
                code = "EMPTY_STRUCTURED_OUTPUT",
                reasonVi = "AI Cloud trả về thiếu cấu trúc; tiếp tục với AI cục bộ."
            )
        }

        val errDto = runCatching {
            if (rawErrorString.isNullOrBlank()) null else gson.fromJson(rawErrorString, SmartSnapHybridErrorDto::class.java)
        }.getOrNull()
        val errCode = errDto?.code ?: "HTTP_$code"
        val errMsg = errDto?.message?.takeIf { it.isNotBlank() }

        android.util.Log.d("SmartSnapLive", "mapResponse parsed errCode=$errCode errMsg=$errMsg")

        return when (code) {
            401 -> HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = "UNAUTHORIZED_401",
                reasonVi = errMsg ?: "Phiên xác thực không hợp lệ hoặc đã hết hạn (401). Vui lòng đăng nhập lại!"
            )
            400, 403, 422 -> HybridCloudOutcome.ConsentOrPrivacyBlocked(
                code = errCode,
                reasonVi = errMsg ?: "Yêu cầu bị từ chối ($code): Yêu cầu AI Cloud không hợp lệ hoặc bị chặn."
            )
            429 -> {
                val retryAfter = response.headers()["Retry-After"]?.toLongOrNull()
                HybridCloudOutcome.RateLimited(
                    retryAfterSeconds = retryAfter,
                    reasonVi = "AI Cloud chạm ngưỡng giới hạn (429)${if (retryAfter != null) " (thử lại sau ${retryAfter}s)" else ""}. ${errMsg.orEmpty()}"
                )
            }
            503 -> HybridCloudOutcome.FallbackToLocal(
                code = errCode,
                reasonVi = "Dịch vụ AI Cloud tạm thời chưa sẵn sàng (503): ${errMsg ?: "Máy chủ quá tải hoặc cờ tính năng bị tắt."}"
            )
            else -> HybridCloudOutcome.FallbackToLocal(
                code = errCode,
                reasonVi = "Máy chủ AI Cloud phản hồi lỗi ($code): ${errMsg ?: "Lỗi hệ thống không xác định."}"
            )
        }
    }
}
