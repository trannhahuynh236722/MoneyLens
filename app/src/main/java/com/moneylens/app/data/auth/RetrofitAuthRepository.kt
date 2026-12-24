package com.moneylens.app.data.auth

import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.auth.*
import com.google.gson.JsonParser

import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException

class RetrofitAuthRepository(
    api: AuthApi? = null,
    refreshCoordinator: SessionRefreshCoordinator? = null
) : AuthRepository {

    // Resolve build configuration inside request error handling, not while opening the screen.
    private val api: AuthApi by lazy { api ?: ApiClient.authApi }
    private val coordinator: SessionRefreshCoordinator by lazy {
        refreshCoordinator ?: SessionRefreshCoordinator(apiProvider = { this.api })
    }

    private val unconfigured = UnconfiguredAuthRepository()

    override suspend fun login(
        email: String,
        password: String,
        rememberSession: Boolean
    ): AuthResult {

        // Xoa phien cu va danh dau attempt epoch de tranh request cu ghi de sau logout
        val attemptEpoch = AuthSessionStore.beginAuthAttempt()

        return try {
            val response = api.login(
                LoginRequestDto(
                    email = email.trim(),
                    password = password
                )
            )

            if (!response.isSuccessful) {
                response.errorBody()?.close()
                return when (response.code()) {
                    400 -> AuthResult.Failure(
                        "Email hoặc mật khẩu không hợp lệ."
                    )

                    401 -> AuthResult.Failure(
                        "Email hoặc mật khẩu không chính xác."
                    )

                    403 -> AuthResult.Failure(
                        "Tài khoản không có quyền truy cập."
                    )

                    429 -> AuthResult.Failure(
                        rateLimitMessage(response.headers()["Retry-After"])
                    )

                    else -> AuthResult.Failure(
                        "Máy chủ đang gặp lỗi (${response.code()})."
                    )
                }
            }

            val result = response.body()
                ?: return AuthResult.Failure(
                    "Máy chủ không trả dữ liệu đăng nhập."
                )

            if (
                result.userId <= 0 ||
                result.accessToken.isBlank() ||
                result.tokenType != "Bearer" ||
                result.expiresIn <= 0
            ) {
                return AuthResult.Failure(
                    "Thông tin phiên đăng nhập không hợp lệ."
                )
            }

            // Tam thoi chi luu token trong bo nho; rememberSession se duoc hoan thien sau
            val saved = AuthSessionStore.saveIfEpoch(
                expectedEpoch = attemptEpoch,
                accessToken = result.accessToken,
                userId = result.userId.toString(),
                fullName = result.fullName,
                email = result.email,
                expiresInSeconds = result.expiresIn,
                refreshToken = result.refreshToken
            )
            if (!saved) {
                return AuthResult.Failure(
                    "Phiên đăng nhập đã thay đổi. Vui lòng thử lại."
                )
            }

            AuthResult.Authenticated(
                userId = result.userId.toString()
            )

        } catch (cancelled: CancellationException) {
            throw cancelled

        } catch (_: IOException) {
            AuthResult.Failure(
                "Không thể kết nối máy chủ. Kiểm tra mạng và Backend."
            )

        } catch (_: Exception) {
            AuthResult.Failure(
                "Có lỗi khi xử lý đăng nhập. Vui lòng thử lại."
            )
        }
    }

    override suspend fun loginWithGoogle(idToken: String): AuthResult {
        val attemptEpoch = AuthSessionStore.beginAuthAttempt()

        return try {
            val response = api.loginWithGoogle(
                GoogleLoginRequestDto(
                    idToken = idToken
                )
            )

            if (!response.isSuccessful) {
                response.errorBody()?.close()
                return when (response.code()) {
                    400 -> AuthResult.Failure(
                        "Google ID Token không hợp lệ."
                    )
                    401 -> AuthResult.Failure(
                        "Đăng nhập Google không thành công. Token không hợp lệ hoặc đã hết hạn."
                    )
                    403 -> AuthResult.Failure(
                        "Tài khoản của bạn đã bị khóa hoặc ngừng hoạt động."
                    )
                    409 -> AuthResult.Failure(
                        "Email này đã được đăng ký bằng mật khẩu. Vui lòng đăng nhập bằng mật khẩu."
                    )
                    429 -> AuthResult.Failure(
                        rateLimitMessage(response.headers()["Retry-After"])
                    )
                    503 -> AuthResult.Failure(
                        "Đăng nhập Google hiện chưa được kích hoạt trên máy chủ."
                    )
                    else -> AuthResult.Failure(
                        "Máy chủ đang gặp lỗi (${response.code()})."
                    )
                }
            }

            val result = response.body()
                ?: return AuthResult.Failure(
                    "Máy chủ không trả dữ liệu đăng nhập."
                )

            if (
                result.userId <= 0 ||
                result.accessToken.isBlank() ||
                result.tokenType != "Bearer" ||
                result.expiresIn <= 0
            ) {
                return AuthResult.Failure(
                    "Thông tin phiên đăng nhập không hợp lệ."
                )
            }

            val saved = AuthSessionStore.saveIfEpoch(
                expectedEpoch = attemptEpoch,
                accessToken = result.accessToken,
                userId = result.userId.toString(),
                fullName = result.fullName,
                email = result.email,
                expiresInSeconds = result.expiresIn,
                refreshToken = result.refreshToken
            )
            if (!saved) {
                return AuthResult.Failure(
                    "Phiên đăng nhập đã thay đổi. Vui lòng thử lại."
                )
            }

            AuthResult.Authenticated(
                userId = result.userId.toString()
            )

        } catch (cancelled: CancellationException) {
            throw cancelled

        } catch (_: IOException) {
            AuthResult.Failure(
                "Không thể kết nối máy chủ. Kiểm tra mạng và Backend."
            )

        } catch (_: Exception) {
            AuthResult.Failure(
                "Có lỗi khi xử lý đăng nhập Google. Vui lòng thử lại."
            )
        }
    }

    override suspend fun register(
        name: String,
        email: String,
        password: String
    ): AuthResult {
        // Không chạm AuthSessionStore, không tự động đăng nhập, không tự động retry POST.
        return try {
            val response = api.register(
                RegisterRequestDto(
                    fullName = name.trim(),
                    email = email.trim(),
                    password = password
                )
            )

            if (!response.isSuccessful) {
                response.errorBody()?.close()
                return when (response.code()) {
                    400 -> AuthResult.Failure(
                        "Thông tin đăng ký không hợp lệ. Vui lòng kiểm tra họ tên, email và mật khẩu."
                    )

                    409 -> AuthResult.Failure(
                        "Email này đã được đăng ký."
                    )

                    429 -> AuthResult.Failure(
                        rateLimitMessage(response.headers()["Retry-After"])
                    )

                    in 500..599 -> AuthResult.Failure(
                        "Máy chủ đang gặp lỗi (${response.code()}). Vui lòng thử lại sau."
                    )

                    else -> AuthResult.Failure(
                        "Đăng ký không thành công (${response.code()})."
                    )
                }
            }

            val body = response.body()
                ?: return AuthResult.Failure(
                    "Máy chủ không trả dữ liệu xác nhận đăng ký."
                )

            if (body.userId <= 0 || body.email.isBlank()) {
                return AuthResult.Failure(
                    "Thông tin tài khoản đăng ký không hợp lệ."
                )
            }

            AuthResult.Registered(
                userId = body.userId.toString(),
                email = body.email
            )

        } catch (cancelled: CancellationException) {
            throw cancelled

        } catch (_: IOException) {
            AuthResult.Failure(
                "Không thể kết nối máy chủ hoặc kết nối bị gián đoạn. Vui lòng kiểm tra mạng trước khi thử lại."
            )

        } catch (_: Exception) {
            AuthResult.Failure(
                "Có lỗi khi xử lý đăng ký. Vui lòng thử lại."
            )
        }
    }

    override suspend fun requestRegistrationOtp(
        name: String,
        email: String,
        password: String
    ): OtpRequestResult {
        // Không chạm AuthSessionStore, không tự động retry POST khi timeout.
        return try {
            val response = api.requestRegistrationOtp(
                OtpRegisterRequestDto(
                    fullName = name.trim(),
                    email = email.trim(),
                    password = password
                )
            )

            if (!response.isSuccessful) {
                val errBody = response.errorBody()?.string()
                return when (response.code()) {
                    400 -> OtpRequestResult.Failure(
                        extractErrorMessage(errBody, "Thông tin đăng ký không hợp lệ. Vui lòng kiểm tra lại."),
                        400
                    )
                    403 -> OtpRequestResult.Failure(
                        extractErrorMessage(errBody, "Yêu cầu đăng ký không được phép thực hiện."),
                        403
                    )
                    409 -> OtpRequestResult.Failure(
                        extractErrorMessage(errBody, "Email này đã được đăng ký."),
                        409
                    )
                    429 -> OtpRequestResult.Failure(
                        rateLimitMessage(response.headers()["Retry-After"]),
                        429
                    )
                    503 -> OtpRequestResult.Failure(
                        extractErrorMessage(errBody, "Dịch vụ gửi mã OTP tạm thời không khả dụng. Vui lòng thử lại sau."),
                        503
                    )
                    in 500..599 -> OtpRequestResult.Failure(
                        "Máy chủ đang gặp sự cố (${response.code()}). Vui lòng thử lại sau.",
                        response.code()
                    )
                    else -> OtpRequestResult.Failure(
                        extractErrorMessage(errBody, "Không thể gửi yêu cầu OTP (${response.code()})."),
                        response.code()
                    )
                }
            }

            val body = response.body()
                ?: return OtpRequestResult.Failure("Máy chủ không trả kết quả đăng ký OTP.")

            if (body.registrationId.isBlank() || body.expiresInSeconds <= 0) {
                return OtpRequestResult.Failure("Phản hồi đăng ký OTP từ máy chủ không hợp lệ.")
            }

            OtpRequestResult.Success(
                registrationId = body.registrationId,
                expiresInSeconds = body.expiresInSeconds,
                email = email.trim()
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            OtpRequestResult.Failure(
                "Hết thời gian chờ phản hồi từ máy chủ khi gửi mã OTP. Vui lòng kiểm tra hộp thư hoặc thử lại sau."
            )
        } catch (_: IOException) {
            OtpRequestResult.Failure(
                "Không thể kết nối máy chủ hoặc kết nối bị gián đoạn. Vui lòng kiểm tra mạng trước khi thử lại."
            )
        } catch (_: Exception) {
            OtpRequestResult.Failure("Có lỗi khi yêu cầu mã OTP. Vui lòng thử lại.")
        }
    }

    override suspend fun verifyRegistrationOtp(
        registrationId: String,
        otp: String
    ): OtpVerifyResult {
        // Tuyệt đối không ghi OTP ra log, không tự tạo token/session, không tự động retry khi lỗi.
        return try {
            val response = api.verifyRegistrationOtp(
                OtpVerifyRequestDto(
                    registrationId = registrationId.trim(),
                    otp = otp.trim()
                )
            )

            if (!response.isSuccessful) {
                val errBody = response.errorBody()?.string()
                val message = extractErrorMessage(errBody, "Mã xác thực không chính xác.")
                return when (response.code()) {
                    400 -> {
                        val lower = message.lowercase()
                        when {
                            lower.contains("het han") || lower.contains("hết hạn") ->
                                OtpVerifyResult.Expired(message)
                            lower.contains("khoa") || lower.contains("khóa") || lower.contains("vuot qua") || lower.contains("vượt quá") ->
                                OtpVerifyResult.Locked(message)
                            lower.contains("khong chinh xac") || lower.contains("không chính xác") || lower.contains("lan thu") || lower.contains("lần thử") -> {
                                val remaining = Regex("""(\d+)\s+(?:lan|lần)""").find(lower)?.groupValues?.get(1)?.toIntOrNull()
                                OtpVerifyResult.InvalidOtp(message, remaining)
                            }
                            else -> OtpVerifyResult.Failure(message, 400)
                        }
                    }
                    429 -> OtpVerifyResult.Failure(
                        rateLimitMessage(response.headers()["Retry-After"]),
                        429
                    )
                    in 500..599 -> OtpVerifyResult.Failure(
                        "Máy chủ đang gặp lỗi (${response.code()}). Vui lòng thử lại sau.",
                        response.code()
                    )
                    else -> OtpVerifyResult.Failure(message, response.code())
                }
            }

            val body = response.body()
                ?: return OtpVerifyResult.Failure("Máy chủ không trả kết quả xác thực.")

            if (body.userId <= 0 || body.email.isBlank()) {
                return OtpVerifyResult.Failure("Thông tin tài khoản xác thực không hợp lệ.")
            }

            OtpVerifyResult.Success(
                userId = body.userId.toString(),
                email = body.email,
                message = body.message
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            OtpVerifyResult.Failure(
                "Không thể kết nối máy chủ hoặc kết nối bị gián đoạn. Vui lòng kiểm tra mạng trước khi thử lại."
            )
        } catch (_: Exception) {
            OtpVerifyResult.Failure("Có lỗi khi xử lý xác thực OTP. Vui lòng thử lại.")
        }
    }

    override suspend fun resendRegistrationOtp(
        registrationId: String
    ): OtpResendResult {
        return try {
            val response = api.resendRegistrationOtp(
                OtpResendRequestDto(registrationId = registrationId.trim())
            )

            if (!response.isSuccessful) {
                val errBody = response.errorBody()?.string()
                val message = extractErrorMessage(errBody, "Gửi lại mã OTP không thành công.")
                return when (response.code()) {
                    400 -> {
                        val lower = message.lowercase()
                        when {
                            lower.contains("cho") || lower.contains("chờ") || lower.contains("doi") || lower.contains("đợi") || lower.contains("giay") || lower.contains("giây") -> {
                                val seconds = Regex("""(\d+)\s*(?:giay|giây|s)""").find(lower)?.groupValues?.get(1)?.toLongOrNull()
                                OtpResendResult.CooldownActive(message, seconds)
                            }
                            lower.contains("het han") || lower.contains("hết hạn") || lower.contains("khoa") || lower.contains("khóa") ->
                                OtpResendResult.ExpiredOrLocked(message)
                            else -> OtpResendResult.Failure(message, 400)
                        }
                    }
                    429 -> {
                        val lower = message.lowercase()
                        if (errBody != null && (lower.contains("cho") || lower.contains("chờ") || lower.contains("doi") || lower.contains("đợi") || lower.contains("giay") || lower.contains("giây"))) {
                            val seconds = Regex("""(\d+)\s*(?:giay|giây|s)""").find(lower)?.groupValues?.get(1)?.toLongOrNull()
                            OtpResendResult.CooldownActive(message, seconds)
                        } else {
                            OtpResendResult.Failure(
                                rateLimitMessage(response.headers()["Retry-After"]),
                                429
                            )
                        }
                    }
                    503 -> OtpResendResult.Failure(
                        extractErrorMessage(errBody, "Dịch vụ gửi mã OTP tạm thời không khả dụng. Vui lòng thử lại sau."),
                        503
                    )
                    in 500..599 -> OtpResendResult.Failure(
                        "Máy chủ đang gặp sự cố (${response.code()}). Vui lòng thử lại sau.",
                        response.code()
                    )
                    else -> OtpResendResult.Failure(message, response.code())
                }
            }

            val body = response.body()
                ?: return OtpResendResult.Failure("Máy chủ không trả kết quả gửi lại OTP.")

            if (body.registrationId.isBlank() || body.expiresInSeconds <= 0) {
                return OtpResendResult.Failure("Phản hồi gửi lại OTP không hợp lệ.")
            }

            OtpResendResult.Success(
                registrationId = body.registrationId,
                expiresInSeconds = body.expiresInSeconds,
                cooldownSeconds = body.cooldownSeconds,
                message = body.message
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            OtpResendResult.Failure(
                "Hết thời gian chờ khi gửi lại mã OTP. Vui lòng kiểm tra email xem đã nhận mã mới chưa trước khi yêu cầu lại."
            )
        } catch (_: IOException) {
            // Khi resend timeout/mất mạng, không giả định mã cũ còn hợp lệ; thông báo an toàn cho người dùng
            OtpResendResult.Failure(
                "Không thể kết nối máy chủ hoặc mất kết nối mạng khi gửi lại mã. Vui lòng kiểm tra email xem đã nhận mã mới chưa trước khi yêu cầu lại."
            )
        } catch (_: Exception) {
            OtpResendResult.Failure("Có lỗi khi gửi lại mã OTP. Vui lòng thử lại.")
        }
    }

    override suspend fun requestPasswordReset(
        email: String
    ): PasswordResetRequestResult {
        return try {
            val response = api.requestPasswordReset(
                PasswordResetRequestDto(email = email.trim().lowercase())
            )

            if (!response.isSuccessful) {
                val errBody = response.errorBody()?.string()
                return when (response.code()) {
                    400 -> PasswordResetRequestResult.Failure(
                        extractErrorMessage(errBody, "Yêu cầu đặt lại mật khẩu không hợp lệ."),
                        400
                    )
                    429 -> PasswordResetRequestResult.Failure(
                        rateLimitMessage(response.headers()["Retry-After"]),
                        429
                    )
                    503 -> PasswordResetRequestResult.Failure(
                        extractErrorMessage(errBody, "Dịch vụ gửi email tạm thời không khả dụng. Vui lòng thử lại sau."),
                        503
                    )
                    in 500..599 -> PasswordResetRequestResult.Failure(
                        "Máy chủ đang gặp sự cố (${response.code()}). Vui lòng thử lại sau.",
                        response.code()
                    )
                    else -> PasswordResetRequestResult.Failure(
                        extractErrorMessage(errBody, "Không thể gửi yêu cầu (${response.code()})."),
                        response.code()
                    )
                }
            }

            val body = response.body()
                ?: return PasswordResetRequestResult.Failure("Máy chủ không trả kết quả yêu cầu đặt lại mật khẩu.")

            if (body.resetId.isBlank() || body.expiresInSeconds <= 0) {
                return PasswordResetRequestResult.Failure("Phản hồi đặt lại mật khẩu từ máy chủ không hợp lệ.")
            }

            PasswordResetRequestResult.Success(
                resetId = body.resetId,
                expiresInSeconds = body.expiresInSeconds,
                cooldownSeconds = body.cooldownSeconds,
                message = body.message
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            PasswordResetRequestResult.Failure(
                "Hết thời gian chờ phản hồi từ máy chủ khi gửi mã OTP. Vui lòng kiểm tra hộp thư hoặc thử lại sau."
            )
        } catch (_: IOException) {
            PasswordResetRequestResult.Failure(
                "Không thể kết nối máy chủ hoặc kết nối bị gián đoạn. Vui lòng kiểm tra mạng trước khi thử lại."
            )
        } catch (_: Exception) {
            PasswordResetRequestResult.Failure("Có lỗi khi yêu cầu đặt lại mật khẩu. Vui lòng thử lại.")
        }
    }

    override suspend fun verifyPasswordResetOtp(
        resetId: String,
        otp: String
    ): PasswordResetVerifyResult {
        // Tuyệt đối không ghi OTP ra log, không tự tạo token/session, không tự động retry khi lỗi.
        return try {
            val response = api.verifyPasswordReset(
                PasswordResetVerifyRequestDto(
                    resetId = resetId.trim(),
                    otp = otp.trim()
                )
            )

            if (!response.isSuccessful) {
                val errBody = response.errorBody()?.string()
                val message = extractErrorMessage(errBody, "Mã xác thực không chính xác hoặc đã hết hạn.")
                return when (response.code()) {
                    400 -> {
                        val lower = message.lowercase()
                        when {
                            lower.contains("het han") || lower.contains("hết hạn") ->
                                PasswordResetVerifyResult.Expired(message)
                            lower.contains("khoa") || lower.contains("khóa") || lower.contains("vuot qua") || lower.contains("vượt quá") ->
                                PasswordResetVerifyResult.Locked(message)
                            lower.contains("khong chinh xac") || lower.contains("không chính xác") || lower.contains("lan thu") || lower.contains("lần thử") -> {
                                val remaining = Regex("""(\d+)\s+(?:lan|lần)""").find(lower)?.groupValues?.get(1)?.toIntOrNull()
                                PasswordResetVerifyResult.InvalidOtp(message, remaining)
                            }
                            else -> PasswordResetVerifyResult.Failure(message, 400)
                        }
                    }
                    429 -> PasswordResetVerifyResult.Failure(
                        rateLimitMessage(response.headers()["Retry-After"]),
                        429
                    )
                    in 500..599 -> PasswordResetVerifyResult.Failure(
                        "Máy chủ đang gặp sự cố (${response.code()}). Vui lòng thử lại sau.",
                        response.code()
                    )
                    else -> PasswordResetVerifyResult.Failure(message, response.code())
                }
            }

            val body = response.body()
                ?: return PasswordResetVerifyResult.Failure("Máy chủ không trả kết quả xác thực OTP.")

            if (body.resetToken.isBlank()) {
                return PasswordResetVerifyResult.Failure("Mã xác thực từ máy chủ không hợp lệ.")
            }

            PasswordResetVerifyResult.Success(
                resetToken = body.resetToken,
                message = body.message
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            PasswordResetVerifyResult.Failure(
                "Không thể kết nối máy chủ hoặc kết nối bị gián đoạn. Vui lòng kiểm tra mạng trước khi thử lại."
            )
        } catch (_: Exception) {
            PasswordResetVerifyResult.Failure("Có lỗi khi xác thực mã OTP. Vui lòng thử lại.")
        }
    }

    override suspend fun resendPasswordResetOtp(
        resetId: String
    ): PasswordResetResendResult {
        return try {
            val response = api.resendPasswordReset(
                PasswordResetResendRequestDto(resetId = resetId.trim())
            )

            if (!response.isSuccessful) {
                val errBody = response.errorBody()?.string()
                val message = extractErrorMessage(errBody, "Gửi lại mã xác thực không thành công.")
                return when (response.code()) {
                    400 -> {
                        val lower = message.lowercase()
                        when {
                            lower.contains("cho") || lower.contains("chờ") || lower.contains("doi") || lower.contains("đợi") || lower.contains("giay") || lower.contains("giây") -> {
                                val seconds = Regex("""(\d+)\s*(?:giay|giây|s)""").find(lower)?.groupValues?.get(1)?.toLongOrNull()
                                PasswordResetResendResult.CooldownActive(message, seconds)
                            }
                            lower.contains("het han") || lower.contains("hết hạn") || lower.contains("khoa") || lower.contains("khóa") ->
                                PasswordResetResendResult.ExpiredOrLocked(message)
                            else -> PasswordResetResendResult.Failure(message, 400)
                        }
                    }
                    429 -> {
                        val lower = message.lowercase()
                        if (errBody != null && (lower.contains("cho") || lower.contains("chờ") || lower.contains("doi") || lower.contains("đợi") || lower.contains("giay") || lower.contains("giây"))) {
                            val seconds = Regex("""(\d+)\s*(?:giay|giây|s)""").find(lower)?.groupValues?.get(1)?.toLongOrNull()
                            PasswordResetResendResult.CooldownActive(message, seconds)
                        } else {
                            PasswordResetResendResult.Failure(
                                rateLimitMessage(response.headers()["Retry-After"]),
                                429
                            )
                        }
                    }
                    503 -> PasswordResetResendResult.Failure(
                        extractErrorMessage(errBody, "Dịch vụ gửi email tạm thời không khả dụng. Vui lòng thử lại sau."),
                        503
                    )
                    in 500..599 -> PasswordResetResendResult.Failure(
                        "Máy chủ đang gặp sự cố (${response.code()}). Vui lòng thử lại sau.",
                        response.code()
                    )
                    else -> PasswordResetResendResult.Failure(message, response.code())
                }
            }

            val body = response.body()
                ?: return PasswordResetResendResult.Failure("Máy chủ không trả kết quả gửi lại mã OTP.")

            if (body.resetId.isBlank() || body.expiresInSeconds <= 0) {
                return PasswordResetResendResult.Failure("Phản hồi gửi lại mã OTP không hợp lệ.")
            }

            PasswordResetResendResult.Success(
                resetId = body.resetId,
                expiresInSeconds = body.expiresInSeconds,
                cooldownSeconds = body.cooldownSeconds,
                message = body.message
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            PasswordResetResendResult.Failure(
                "Hết thời gian chờ khi gửi lại mã xác thực. Vui lòng kiểm tra email xem đã nhận mã mới chưa trước khi yêu cầu lại."
            )
        } catch (_: IOException) {
            PasswordResetResendResult.Failure(
                "Không thể kết nối máy chủ hoặc mất kết nối mạng khi gửi lại mã. Vui lòng kiểm tra email xem đã nhận mã mới chưa trước khi yêu cầu lại."
            )
        } catch (_: Exception) {
            PasswordResetResendResult.Failure("Có lỗi khi gửi lại mã xác thực. Vui lòng thử lại.")
        }
    }

    override suspend fun confirmPasswordReset(
        resetId: String,
        resetToken: String,
        newPassword: String
    ): PasswordResetConfirmResult {
        // Tuyệt đối không ghi mật khẩu mới ra log, không tự động lưu mật khẩu.
        return try {
            val response = api.confirmPasswordReset(
                PasswordResetConfirmRequestDto(
                    resetId = resetId.trim(),
                    resetToken = resetToken.trim(),
                    newPassword = newPassword
                )
            )

            if (!response.isSuccessful) {
                val errBody = response.errorBody()?.string()
                val message = extractErrorMessage(errBody, "Đặt lại mật khẩu không thành công.")
                return when (response.code()) {
                    400 -> PasswordResetConfirmResult.Failure(message, 400)
                    429 -> PasswordResetConfirmResult.Failure(
                        rateLimitMessage(response.headers()["Retry-After"]),
                        429
                    )
                    in 500..599 -> PasswordResetConfirmResult.Failure(
                        "Máy chủ đang gặp sự cố (${response.code()}). Vui lòng thử lại sau.",
                        response.code()
                    )
                    else -> PasswordResetConfirmResult.Failure(message, response.code())
                }
            }

            val body = response.body()
                ?: return PasswordResetConfirmResult.Failure("Máy chủ không trả kết quả đặt lại mật khẩu.")

            PasswordResetConfirmResult.Success(
                message = body.message
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            PasswordResetConfirmResult.Failure(
                "Hết thời gian chờ phản hồi từ máy chủ khi cập nhật mật khẩu. Vui lòng thử đăng nhập bằng mật khẩu mới hoặc kiểm tra lại sau."
            )
        } catch (_: IOException) {
            PasswordResetConfirmResult.Failure(
                "Không thể kết nối máy chủ hoặc kết nối bị gián đoạn khi cập nhật mật khẩu. Vui lòng thử lại."
            )
        } catch (_: Exception) {
            PasswordResetConfirmResult.Failure("Có lỗi khi cập nhật mật khẩu mới. Vui lòng thử lại.")
        }
    }

    override suspend fun logout(): LogoutResult {
        // Xóa ngay trạng thái phiên cục bộ trước khi gọi máy chủ, bảo đảm dữ liệu tài khoản không tồn tại sau logout.
        val refreshToken = AuthSessionStore.clearForLogout()

        if (refreshToken.isNullOrBlank()) {
            return LogoutResult.LocalOnlyBackendUnsupported(
                "Đã đăng xuất trên thiết bị. Máy chủ đang ở chế độ JWT stateless nên chưa hỗ trợ thu hồi phiên từ xa."
            )
        }

        return try {
            val response = api.logout(LogoutRequestDto(refreshToken = refreshToken))
            if (response.isSuccessful) {
                LogoutResult.Revoked
            } else {
                response.errorBody()?.close()
                when (response.code()) {
                    401 -> LogoutResult.LocalClearedServerFailed(
                        "Đã đăng xuất trên thiết bị, nhưng phiên trên máy chủ đã hết hạn hoặc máy chủ không hỗ trợ thu hồi (401)."
                    )

                    429 -> LogoutResult.LocalClearedServerFailed(
                        "Đã đăng xuất trên thiết bị, nhưng máy chủ giới hạn tần suất (429). Chưa thu hồi được phiên phía máy chủ."
                    )

                    else -> LogoutResult.LocalClearedServerFailed(
                        "Đã đăng xuất trên thiết bị, nhưng máy chủ trả lỗi (${response.code()}) khi thu hồi phiên."
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            LogoutResult.LocalClearedServerFailed(
                "Đã đăng xuất trên thiết bị, nhưng mất kết nối mạng nên chưa thu hồi được phiên phía máy chủ."
            )
        } catch (_: Exception) {
            LogoutResult.LocalClearedServerFailed(
                "Đã đăng xuất trên thiết bị, nhưng có lỗi khi thu hồi phiên phía máy chủ."
            )
        }
    }

    suspend fun refreshSession(): SessionRefreshResult {
        val current = AuthSessionStore.snapshotOrNull()
            ?: return SessionRefreshResult.AuthenticationRequired
        return coordinator.refresh(current)
    }

    private fun rateLimitMessage(retryAfterHeader: String?): String {
        val seconds = retryAfterHeader?.trim()?.toLongOrNull()?.takeIf { it > 0 }
        return if (seconds != null) {
            "Bạn thao tác quá nhanh. Vui lòng thử lại sau ${seconds} giây."
        } else {
            "Bạn thao tác quá nhanh. Vui lòng thử lại sau."
        }
    }

    private fun extractErrorMessage(errorBody: String?, defaultMessage: String): String {
        if (errorBody.isNullOrBlank()) return defaultMessage
        return try {
            val root = JsonParser.parseString(errorBody).asJsonObject
            when {
                root.has("message") && !root.get("message").isJsonNull -> root.get("message").asString
                root.has("error") && !root.get("error").isJsonNull -> root.get("error").asString
                else -> defaultMessage
            }
        } catch (_: Exception) {
            defaultMessage
        }
    }
}
