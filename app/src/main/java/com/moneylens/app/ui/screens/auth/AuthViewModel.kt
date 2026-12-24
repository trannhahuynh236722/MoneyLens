package com.moneylens.app.ui.screens.auth

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.moneylens.app.data.auth.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import kotlin.coroutines.EmptyCoroutineContext

data class OtpPendingState(
    val registrationId: String,
    val email: String,
    val expiresInSeconds: Long
)

data class OtpVerifiedUser(
    val userId: String,
    val email: String,
    val message: String
)

data class OtpResendSuccessState(
    val registrationId: String,
    val expiresInSeconds: Long,
    val cooldownSeconds: Long,
    val message: String
)

data class PasswordResetPendingState(
    val resetId: String,
    val email: String,
    val expiresInSeconds: Long,
    val cooldownSeconds: Long,
    val message: String
)

data class PasswordResetVerifiedState(
    val resetId: String,
    val resetToken: String,
    val message: String
)

data class PasswordResetSuccessState(
    val email: String,
    val message: String
)

class AuthViewModel @JvmOverloads constructor(
    private val repository: AuthRepository = RetrofitAuthRepository(),
    private val dispatcher: CoroutineDispatcher? = null,
    registrationMode: RegistrationMode = AuthConfiguration.registrationMode
) : ViewModel() {
    var registrationMode by mutableStateOf(registrationMode)

    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var authenticated by mutableStateOf(false)
        private set
    var registeredEmail by mutableStateOf<String?>(null)
        private set

    var otpPendingState by mutableStateOf<OtpPendingState?>(null)
        private set
    var verifiedUser by mutableStateOf<OtpVerifiedUser?>(null)
        private set
    var resendSuccessState by mutableStateOf<OtpResendSuccessState?>(null)
        private set
    var otpLocked by mutableStateOf(false)
        private set
    var otpExpired by mutableStateOf(false)
        private set
    var remainingAttempts by mutableStateOf<Int?>(null)
        private set

    var pwdResetPendingState by mutableStateOf<PasswordResetPendingState?>(null)
        private set
    var pwdResetVerifiedState by mutableStateOf<PasswordResetVerifiedState?>(null)
        private set
    var pwdResetSuccessState by mutableStateOf<PasswordResetSuccessState?>(null)
        private set
    var pwdResetResendState by mutableStateOf<OtpResendSuccessState?>(null)
        private set
    var pwdResetLocked by mutableStateOf(false)
        private set
    var pwdResetExpired by mutableStateOf(false)
        private set
    var pwdResetRemainingAttempts by mutableStateOf<Int?>(null)
        private set

    private var actionGeneration = 0L
    private var loggingOut = false

    fun dismissMessage() { message = null }
    fun showMessage(text: String) { message = text }
    fun consumeRegistered() { registeredEmail = null }
    fun consumeOtpPendingState() { otpPendingState = null }
    fun consumeVerifiedUser() { verifiedUser = null }
    fun consumeResendSuccessState() { resendSuccessState = null }
    fun resetOtpStatus() {
        otpLocked = false
        otpExpired = false
        remainingAttempts = null
    }

    fun consumePwdResetPendingState() { pwdResetPendingState = null }
    fun consumePwdResetVerifiedState() { pwdResetVerifiedState = null }
    fun consumePwdResetSuccessState() { pwdResetSuccessState = null }
    fun consumePwdResetResendState() { pwdResetResendState = null }
    fun resetPwdResetStatus() {
        pwdResetLocked = false
        pwdResetExpired = false
        pwdResetRemainingAttempts = null
    }

    var onLaunchGoogleSignIn: (() -> Unit)? = null

    fun social(provider: String, context: Context? = null) {
        if (provider.equals("Google", ignoreCase = true)) {
            val launcher = onLaunchGoogleSignIn
            if (launcher != null) {
                launcher()
            } else if (context != null) {
                launchGoogleSignIn(context)
            } else {
                message = "Đăng nhập Google chưa được cấu hình Client ID."
            }
        } else {
            message = "Đăng nhập $provider chưa được cấu hình."
        }
    }

    fun launchGoogleSignIn(context: Context) {
        if (busy) return
        if (!AuthConfiguration.isGoogleSignInConfigured) {
            message = "Đăng nhập Google chưa được cấu hình Client ID."
            return
        }
        val clientId = AuthConfiguration.googleServerClientId
        val gen = ++actionGeneration
        busy = true
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val credentialManager = CredentialManager.create(context)
                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(clientId)
                    .setAutoSelectEnabled(false)
                    .build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()

                val result = credentialManager.getCredential(context, request)
                if (gen != actionGeneration) return@launch
                val credential = result.credential
                if (credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                    val idToken = googleIdTokenCredential.idToken
                    val authResult = repository.loginWithGoogle(idToken)
                    if (gen != actionGeneration) return@launch
                    when (authResult) {
                        is AuthResult.Authenticated -> authenticated = true
                        is AuthResult.Registered -> registeredEmail = authResult.email
                        AuthResult.ResetRequested -> {}
                        is AuthResult.Failure -> message = authResult.message
                    }
                } else {
                    message = "Không nhận diện được phản hồi xác thực Google."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: GetCredentialCancellationException) {
                // User cancelled or dismissed sign-in prompt - silent exit
            } catch (_: androidx.credentials.exceptions.NoCredentialException) {
                if (gen == actionGeneration) {
                    message = "Không tìm thấy tài khoản Google phù hợp trên thiết bị."
                }
            } catch (_: GetCredentialException) {
                if (gen == actionGeneration) {
                    message = "Đăng nhập Google không thành công. Vui lòng thử lại."
                }
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    message = "Đã xảy ra lỗi khi đăng nhập Google. Vui lòng thử lại sau."
                }
            } finally {
                if (gen == actionGeneration) {
                    busy = false
                }
            }
        }
    }

    fun loginWithGoogle(idToken: String) {
        val error = if (idToken.isBlank()) "Google ID Token không hợp lệ." else null
        submit(error) { repository.loginWithGoogle(idToken.trim()) }
    }

    fun login(email: String, password: String, remember: Boolean) =
        submit(AuthValidation.login(email, password)) { repository.login(email.trim(), password, remember) }

    fun register(name: String, email: String, password: String, confirmation: String) {
        if (registrationMode == RegistrationMode.OTP) {
            requestOtp(name, email, password, confirmation)
        } else {
            registerLegacy(name, email, password, confirmation)
        }
    }

    fun registerLegacy(name: String, email: String, password: String, confirmation: String) =
        submit(AuthValidation.register(name, email, password, confirmation)) {
            repository.register(name.trim(), email.trim(), password)
        }

    fun requestOtp(name: String, email: String, password: String, confirmation: String) {
        if (busy) return
        val validationError = AuthValidation.register(name, email, password, confirmation)
        if (validationError != null) {
            message = validationError
            return
        }
        val gen = ++actionGeneration
        busy = true
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val result = repository.requestRegistrationOtp(name.trim(), email.trim(), password)
                if (gen != actionGeneration) return@launch
                when (result) {
                    is OtpRequestResult.Success -> {
                        resetOtpStatus()
                        otpPendingState = OtpPendingState(
                            registrationId = result.registrationId,
                            email = result.email,
                            expiresInSeconds = result.expiresInSeconds
                        )
                    }
                    is OtpRequestResult.Failure -> {
                        message = result.message
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    message = "Không thể kết nối máy chủ. Vui lòng kiểm tra mạng và thử lại."
                }
            } finally {
                if (gen == actionGeneration) {
                    busy = false
                }
            }
        }
    }

    fun verifyOtp(registrationId: String, otp: String) {
        if (busy) return
        val validationError = AuthValidation.otp(otp)
        if (validationError != null) {
            message = validationError
            return
        }
        val gen = ++actionGeneration
        busy = true
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val result = repository.verifyRegistrationOtp(registrationId.trim(), otp.trim())
                if (gen != actionGeneration) return@launch
                when (result) {
                    is OtpVerifyResult.Success -> {
                        resetOtpStatus()
                        verifiedUser = OtpVerifiedUser(
                            userId = result.userId,
                            email = result.email,
                            message = result.message
                        )
                    }
                    is OtpVerifyResult.InvalidOtp -> {
                        remainingAttempts = result.remainingAttempts
                        message = result.message
                    }
                    is OtpVerifyResult.Locked -> {
                        otpLocked = true
                        message = result.message
                    }
                    is OtpVerifyResult.Expired -> {
                        otpExpired = true
                        message = result.message
                    }
                    is OtpVerifyResult.Failure -> {
                        message = result.message
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    message = "Không thể kết nối máy chủ. Vui lòng kiểm tra mạng và thử lại."
                }
            } finally {
                if (gen == actionGeneration) {
                    busy = false
                }
            }
        }
    }

    fun resendOtp(registrationId: String) {
        if (busy) return
        if (registrationId.isBlank()) {
            message = "Yêu cầu đăng ký không hợp lệ."
            return
        }
        val gen = ++actionGeneration
        busy = true
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val result = repository.resendRegistrationOtp(registrationId.trim())
                if (gen != actionGeneration) return@launch
                when (result) {
                    is OtpResendResult.Success -> {
                        resetOtpStatus()
                        resendSuccessState = OtpResendSuccessState(
                            registrationId = result.registrationId,
                            expiresInSeconds = result.expiresInSeconds,
                            cooldownSeconds = result.cooldownSeconds,
                            message = result.message
                        )
                    }
                    is OtpResendResult.CooldownActive -> {
                        message = result.message
                    }
                    is OtpResendResult.ExpiredOrLocked -> {
                        otpExpired = true
                        message = result.message
                    }
                    is OtpResendResult.Failure -> {
                        message = result.message
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    message = "Không thể gửi lại mã OTP do sự cố kết nối. Vui lòng kiểm tra email hoặc thử lại sau."
                }
            } finally {
                if (gen == actionGeneration) {
                    busy = false
                }
            }
        }
    }

    fun reset(email: String) = requestPasswordReset(email)

    fun requestPasswordReset(email: String) {
        if (busy) return
        val validationError = AuthValidation.email(email)
        if (validationError != null) {
            message = validationError
            return
        }
        val gen = ++actionGeneration
        busy = true
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val result = repository.requestPasswordReset(email.trim())
                if (gen != actionGeneration) return@launch
                when (result) {
                    is PasswordResetRequestResult.Success -> {
                        resetPwdResetStatus()
                        pwdResetPendingState = PasswordResetPendingState(
                            resetId = result.resetId,
                            email = email.trim(),
                            expiresInSeconds = result.expiresInSeconds,
                            cooldownSeconds = result.cooldownSeconds,
                            message = result.message
                        )
                    }
                    is PasswordResetRequestResult.Failure -> {
                        message = result.message
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    message = "Không thể kết nối máy chủ. Vui lòng thử lại."
                }
            } finally {
                if (gen == actionGeneration) {
                    busy = false
                }
            }
        }
    }

    fun verifyPasswordResetOtp(resetId: String, otp: String) {
        if (busy || pwdResetLocked || pwdResetExpired) return
        val validationError = AuthValidation.otp(otp)
        if (validationError != null) {
            message = validationError
            return
        }
        val gen = ++actionGeneration
        busy = true
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val result = repository.verifyPasswordResetOtp(resetId.trim(), otp.trim())
                if (gen != actionGeneration) return@launch
                when (result) {
                    is PasswordResetVerifyResult.Success -> {
                        resetPwdResetStatus()
                        pwdResetVerifiedState = PasswordResetVerifiedState(
                            resetId = resetId.trim(),
                            resetToken = result.resetToken,
                            message = result.message
                        )
                    }
                    is PasswordResetVerifyResult.InvalidOtp -> {
                        pwdResetRemainingAttempts = result.remainingAttempts
                        message = result.message
                    }
                    is PasswordResetVerifyResult.Expired -> {
                        pwdResetExpired = true
                        message = result.message
                    }
                    is PasswordResetVerifyResult.Locked -> {
                        pwdResetLocked = true
                        message = result.message
                    }
                    is PasswordResetVerifyResult.Failure -> {
                        message = result.message
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    message = "Không thể kết nối máy chủ để xác thực OTP. Vui lòng thử lại."
                }
            } finally {
                if (gen == actionGeneration) {
                    busy = false
                }
            }
        }
    }

    fun resendPasswordResetOtp(resetId: String) {
        if (busy) return
        val gen = ++actionGeneration
        busy = true
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val result = repository.resendPasswordResetOtp(resetId.trim())
                if (gen != actionGeneration) return@launch
                when (result) {
                    is PasswordResetResendResult.Success -> {
                        resetPwdResetStatus()
                        pwdResetPendingState = pwdResetPendingState?.copy(
                            expiresInSeconds = result.expiresInSeconds,
                            cooldownSeconds = result.cooldownSeconds
                        )
                        pwdResetResendState = OtpResendSuccessState(
                            registrationId = result.resetId,
                            expiresInSeconds = result.expiresInSeconds,
                            cooldownSeconds = result.cooldownSeconds,
                            message = result.message
                        )
                    }
                    is PasswordResetResendResult.CooldownActive -> {
                        message = result.message
                    }
                    is PasswordResetResendResult.ExpiredOrLocked -> {
                        pwdResetExpired = true
                        message = result.message
                    }
                    is PasswordResetResendResult.Failure -> {
                        message = result.message
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    message = "Không thể gửi lại mã OTP do sự cố kết nối. Vui lòng kiểm tra email hoặc thử lại sau."
                }
            } finally {
                if (gen == actionGeneration) {
                    busy = false
                }
            }
        }
    }

    fun confirmPasswordReset(
        resetId: String,
        resetToken: String,
        newPassword: String,
        confirmation: String,
        email: String
    ) {
        if (busy) return
        val validationError = AuthValidation.newPassword(newPassword, confirmation)
        if (validationError != null) {
            message = validationError
            return
        }
        val gen = ++actionGeneration
        busy = true
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val result = repository.confirmPasswordReset(resetId.trim(), resetToken.trim(), newPassword)
                if (gen != actionGeneration) return@launch
                when (result) {
                    is PasswordResetConfirmResult.Success -> {
                        resetPwdResetStatus()
                        pwdResetSuccessState = PasswordResetSuccessState(
                            email = email.trim(),
                            message = result.message
                        )
                    }
                    is PasswordResetConfirmResult.Failure -> {
                        message = result.message
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    message = "Không thể kết nối máy chủ để đặt lại mật khẩu. Vui lòng thử lại."
                }
            } finally {
                if (gen == actionGeneration) {
                    busy = false
                }
            }
        }
    }

    fun logout() {
        if (loggingOut) return
        loggingOut = true
        val gen = ++actionGeneration
        busy = true
        authenticated = false
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val result = repository.logout()
                if (gen != actionGeneration) return@launch
                authenticated = false
                message = when (result) {
                    LogoutResult.Revoked -> "Đã đăng xuất tài khoản."
                    is LogoutResult.LocalOnlyBackendUnsupported -> result.message
                    is LogoutResult.LocalClearedServerFailed -> result.message
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    AuthSessionStore.clear()
                    authenticated = false
                    message = "Đã đăng xuất trên thiết bị, nhưng có lỗi khi thu hồi phiên trên máy chủ."
                }
            } finally {
                if (gen == actionGeneration) {
                    loggingOut = false
                    busy = false
                }
            }
        }
    }

    private fun submit(error: String?, action: suspend () -> AuthResult) {
        if (busy) return
        if (error != null) { message = error; return }
        val gen = ++actionGeneration
        busy = true
        viewModelScope.launch(dispatcher ?: EmptyCoroutineContext) {
            try {
                val result = action()
                if (gen != actionGeneration) return@launch
                when (result) {
                    is AuthResult.Authenticated -> authenticated = true
                    is AuthResult.Registered -> registeredEmail = result.email
                    AuthResult.ResetRequested -> message = "Nếu email đã đăng ký, bạn sẽ nhận hướng dẫn đặt lại mật khẩu."
                    is AuthResult.Failure -> message = result.message
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (gen == actionGeneration) {
                    message = "Không thể kết nối máy chủ. Vui lòng thử lại."
                }
            } finally {
                if (gen == actionGeneration) {
                    busy = false
                }
            }
        }
    }
}
