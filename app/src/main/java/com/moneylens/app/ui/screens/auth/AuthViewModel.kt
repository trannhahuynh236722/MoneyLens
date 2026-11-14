package com.moneylens.app.ui.screens.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneylens.app.data.auth.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class AuthViewModel(private val repository: AuthRepository = UnconfiguredAuthRepository()) : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var authenticated by mutableStateOf(false)
        private set

    fun dismissMessage() { message = null }
    fun social(provider: String) { message = "Đăng nhập $provider chưa được cấu hình." }
    fun login(email: String, password: String, remember: Boolean) =
        submit(AuthValidation.login(email, password)) { repository.login(email.trim(), password, remember) }
    fun register(name: String, email: String, password: String, confirmation: String) =
        submit(AuthValidation.register(name, email, password, confirmation)) {
            repository.register(name.trim(), email.trim(), password)
        }
    fun reset(email: String) = submit(AuthValidation.email(email)) { repository.requestPasswordReset(email.trim()) }

    private fun submit(error: String?, action: suspend () -> AuthResult) {
        if (busy) return
        if (error != null) { message = error; return }
        busy = true
        viewModelScope.launch {
            try {
                when (val result = action()) {
                    is AuthResult.Authenticated -> authenticated = true
                    AuthResult.ResetRequested -> message = "Nếu email đã đăng ký, bạn sẽ nhận hướng dẫn đặt lại mật khẩu."
                    is AuthResult.Failure -> message = result.message
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "Không thể kết nối máy chủ. Vui lòng thử lại."
            } finally { busy = false }
        }
    }
}
