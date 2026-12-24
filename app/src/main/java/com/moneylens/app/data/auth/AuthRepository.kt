package com.moneylens.app.data.auth

/** Implement with the Spring Boot API when its endpoints and session contract are available.
 * Credentials must never be persisted by the UI or written to logs.
 */
interface AuthRepository {
    suspend fun login(email: String, password: String, rememberSession: Boolean): AuthResult
    suspend fun loginWithGoogle(idToken: String): AuthResult
    suspend fun register(name: String, email: String, password: String): AuthResult
    suspend fun requestRegistrationOtp(name: String, email: String, password: String): OtpRequestResult
    suspend fun verifyRegistrationOtp(registrationId: String, otp: String): OtpVerifyResult
    suspend fun resendRegistrationOtp(registrationId: String): OtpResendResult
    suspend fun requestPasswordReset(email: String): PasswordResetRequestResult
    suspend fun verifyPasswordResetOtp(resetId: String, otp: String): PasswordResetVerifyResult
    suspend fun resendPasswordResetOtp(resetId: String): PasswordResetResendResult
    suspend fun confirmPasswordReset(resetId: String, resetToken: String, newPassword: String): PasswordResetConfirmResult
    suspend fun logout(): LogoutResult
}

enum class RegistrationMode {
    LEGACY,
    OTP
}

sealed interface OtpRequestResult {
    data class Success(val registrationId: String, val expiresInSeconds: Long, val email: String) : OtpRequestResult
    data class Failure(val message: String, val statusCode: Int? = null) : OtpRequestResult
}

sealed interface OtpVerifyResult {
    data class Success(val userId: String, val email: String, val message: String) : OtpVerifyResult
    data class InvalidOtp(val message: String, val remainingAttempts: Int? = null) : OtpVerifyResult
    data class Expired(val message: String) : OtpVerifyResult
    data class Locked(val message: String) : OtpVerifyResult
    data class Failure(val message: String, val statusCode: Int? = null) : OtpVerifyResult
}

sealed interface OtpResendResult {
    data class Success(val registrationId: String, val expiresInSeconds: Long, val cooldownSeconds: Long, val message: String) : OtpResendResult
    data class CooldownActive(val message: String, val cooldownSeconds: Long?) : OtpResendResult
    data class ExpiredOrLocked(val message: String) : OtpResendResult
    data class Failure(val message: String, val statusCode: Int? = null) : OtpResendResult
}

sealed interface PasswordResetRequestResult {
    data class Success(val resetId: String, val expiresInSeconds: Long, val cooldownSeconds: Long, val message: String) : PasswordResetRequestResult
    data class Failure(val message: String, val statusCode: Int? = null) : PasswordResetRequestResult
}

sealed interface PasswordResetVerifyResult {
    data class Success(val resetToken: String, val message: String) : PasswordResetVerifyResult
    data class InvalidOtp(val message: String, val remainingAttempts: Int? = null) : PasswordResetVerifyResult
    data class Expired(val message: String) : PasswordResetVerifyResult
    data class Locked(val message: String) : PasswordResetVerifyResult
    data class Failure(val message: String, val statusCode: Int? = null) : PasswordResetVerifyResult
}

sealed interface PasswordResetResendResult {
    data class Success(val resetId: String, val expiresInSeconds: Long, val cooldownSeconds: Long, val message: String) : PasswordResetResendResult
    data class CooldownActive(val message: String, val cooldownSeconds: Long?) : PasswordResetResendResult
    data class ExpiredOrLocked(val message: String) : PasswordResetResendResult
    data class Failure(val message: String, val statusCode: Int? = null) : PasswordResetResendResult
}

sealed interface PasswordResetConfirmResult {
    data class Success(val message: String) : PasswordResetConfirmResult
    data class Failure(val message: String, val statusCode: Int? = null) : PasswordResetConfirmResult
}

sealed interface AuthResult {
    data class Authenticated(val userId: String) : AuthResult
    data class Registered(val userId: String, val email: String) : AuthResult
    data object ResetRequested : AuthResult
    data class Failure(val message: String) : AuthResult
}

sealed interface LogoutResult {
    data object Revoked : LogoutResult
    data class LocalOnlyBackendUnsupported(val message: String) : LogoutResult
    data class LocalClearedServerFailed(val message: String) : LogoutResult
}

/** Deliberately creates neither accounts nor sessions until a backend is configured. */
class UnconfiguredAuthRepository : AuthRepository {
    override suspend fun login(email: String, password: String, rememberSession: Boolean) =
        AuthResult.Failure("Đăng nhập chưa được kết nối máy chủ. Bạn vẫn có thể sử dụng dữ liệu cục bộ.")
    override suspend fun loginWithGoogle(idToken: String) =
        AuthResult.Failure("Đăng nhập Google chưa được kết nối máy chủ.")
    override suspend fun register(name: String, email: String, password: String) =
        AuthResult.Failure("Đăng ký chưa được kết nối máy chủ. Chưa có tài khoản nào được tạo.")
    override suspend fun requestRegistrationOtp(name: String, email: String, password: String) =
        OtpRequestResult.Failure("Đăng ký OTP chưa được kết nối máy chủ.")
    override suspend fun verifyRegistrationOtp(registrationId: String, otp: String) =
        OtpVerifyResult.Failure("Xác thực OTP chưa được kết nối máy chủ.")
    override suspend fun resendRegistrationOtp(registrationId: String) =
        OtpResendResult.Failure("Gửi lại OTP chưa được kết nối máy chủ.")
    override suspend fun requestPasswordReset(email: String) =
        PasswordResetRequestResult.Failure("Khôi phục mật khẩu chưa được kết nối máy chủ. Chưa có email nào được gửi.")
    override suspend fun verifyPasswordResetOtp(resetId: String, otp: String) =
        PasswordResetVerifyResult.Failure("Xác thực OTP chưa được kết nối máy chủ.")
    override suspend fun resendPasswordResetOtp(resetId: String) =
        PasswordResetResendResult.Failure("Gửi lại OTP chưa được kết nối máy chủ.")
    override suspend fun confirmPasswordReset(resetId: String, resetToken: String, newPassword: String) =
        PasswordResetConfirmResult.Failure("Đặt lại mật khẩu chưa được kết nối máy chủ.")
    override suspend fun logout(): LogoutResult {
        AuthSessionStore.clear()
        return LogoutResult.LocalOnlyBackendUnsupported(
            "Đã đăng xuất trên thiết bị. Máy chủ chưa được cấu hình thu hồi phiên."
        )
    }
}

object AuthValidation {

    private val emailRegex =
        Regex("""^[^\s@]+@[^\s@]+\.[^\s@]+$""")

    fun email(value: String): String? {
        val normalizedEmail = value.trim()

        return if (emailRegex.matches(normalizedEmail)) {
            null
        } else {
            "Vui lòng nhập email hợp lệ."
        }
    }

    fun login(
        email: String,
        password: String
    ): String? {
        return email(email)
            ?: if (password.isBlank()) {
                "Vui lòng nhập mật khẩu."
            } else {
                null
            }
    }

    fun register(
        name: String,
        email: String,
        password: String,
        confirmation: String
    ): String? {
        val normalizedName = name.trim()
        val normalizedEmail = email.trim()
        return when {
            normalizedName.isEmpty() ->
                "Vui lòng nhập họ và tên."

            normalizedName.length > 120 ->
                "Họ và tên tối đa 120 ký tự."

            email(normalizedEmail) != null ->
                email(normalizedEmail)

            normalizedEmail.length > 150 ->
                "Email tối đa 150 ký tự."

            password.length < 8 ->
                "Mật khẩu cần ít nhất 8 ký tự."

            password.toByteArray(Charsets.UTF_8).size > 72 ->
                "Mật khẩu không được vượt quá 72 byte UTF-8."

            password != confirmation ->
                "Mật khẩu xác nhận không khớp."

            else -> null
        }
    }

    fun otp(value: String): String? {
        val trimmed = value.trim()
        return when {
            trimmed.isEmpty() -> "Vui lòng nhập mã OTP."
            trimmed.length != 6 || !trimmed.all { it.isDigit() } -> "Mã OTP phải gồm 6 chữ số."
            else -> null
        }
    }

    fun newPassword(password: String, confirmation: String): String? {
        return when {
            password.isEmpty() -> "Vui lòng nhập mật khẩu mới."
            password.length < 8 -> "Mật khẩu cần ít nhất 8 ký tự."
            password.toByteArray(Charsets.UTF_8).size > 72 -> "Mật khẩu không được vượt quá 72 byte UTF-8."
            password != confirmation -> "Mật khẩu xác nhận không khớp."
            else -> null
        }
    }
}
