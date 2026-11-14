package com.moneylens.app.data.auth

/** Implement with the Spring Boot API when its endpoints and session contract are available.
 * Credentials must never be persisted by the UI or written to logs.
 */
interface AuthRepository {
    suspend fun login(email: String, password: String, rememberSession: Boolean): AuthResult
    suspend fun register(name: String, email: String, password: String): AuthResult
    suspend fun requestPasswordReset(email: String): AuthResult
}

sealed interface AuthResult {
    data class Authenticated(val userId: String) : AuthResult
    data object ResetRequested : AuthResult
    data class Failure(val message: String) : AuthResult
}

/** Deliberately creates neither accounts nor sessions until a backend is configured. */
class UnconfiguredAuthRepository : AuthRepository {
    override suspend fun login(email: String, password: String, rememberSession: Boolean) =
        AuthResult.Failure("Đăng nhập chưa được kết nối máy chủ. Bạn vẫn có thể sử dụng dữ liệu cục bộ.")
    override suspend fun register(name: String, email: String, password: String) =
        AuthResult.Failure("Đăng ký chưa được kết nối máy chủ. Chưa có tài khoản nào được tạo.")
    override suspend fun requestPasswordReset(email: String) =
        AuthResult.Failure("Khôi phục mật khẩu chưa được kết nối máy chủ. Chưa có email nào được gửi.")
}

object AuthValidation {
    fun email(value: String): String? =
        if (Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$").matches(value.trim())) null
        else "Vui lòng nhập email hợp lệ."
    fun login(email: String, password: String): String? =
        email(email) ?: if (password.isBlank()) "Vui lòng nhập mật khẩu." else null
    fun register(name: String, email: String, password: String, confirmation: String): String? =
        when {
            name.isBlank() -> "Vui lòng nhập họ và tên."
            email(email) != null -> email(email)
            password.length < 8 -> "Mật khẩu cần ít nhất 8 ký tự."
            password != confirmation -> "Mật khẩu xác nhận không khớp."
            else -> null
        }
}
