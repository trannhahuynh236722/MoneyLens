package com.moneylens.app.data.auth

import com.moneylens.app.BuildConfig

object AuthConfiguration {
    /**
     * Chế độ đăng ký được xác định theo cấu hình build (BuildConfig.REGISTRATION_MODE)
     * để đảm bảo an toàn, không mặc định bật OTP ở production khi Backend chưa hỗ trợ.
     */
    val configuredRegistrationMode: RegistrationMode by lazy {
        when (BuildConfig.REGISTRATION_MODE.uppercase()) {
            "OTP" -> RegistrationMode.OTP
            else -> RegistrationMode.LEGACY
        }
    }

    /**
     * Chế độ đăng ký hoạt động hiện tại. Mặc định đọc từ [configuredRegistrationMode].
     * Chỉ cho phép ghi đè trong môi trường kiểm thử (Test / QA Harness) có kiểm soát.
     */
    @Volatile
    private var testOverrideMode: RegistrationMode? = null

    @Volatile
    private var testOverrideGoogleClientId: String? = null

    var registrationMode: RegistrationMode
        get() = testOverrideMode ?: configuredRegistrationMode
        internal set(value) {
            if (BuildConfig.DEBUG) {
                testOverrideMode = value
            }
        }

    val googleServerClientId: String
        get() = testOverrideGoogleClientId ?: BuildConfig.GOOGLE_SERVER_CLIENT_ID

    val isGoogleSignInConfigured: Boolean
        get() = googleServerClientId.isNotBlank() && !isPlaceholderClientId(googleServerClientId)

    private fun isPlaceholderClientId(id: String): Boolean {
        val lower = id.trim().lowercase()
        return lower.contains("placeholder") || lower.contains("your-client-id") || lower.contains("example.com")
    }

    fun setGoogleClientIdForTesting(clientId: String?) {
        testOverrideGoogleClientId = clientId
    }

    fun resetForTesting() {
        testOverrideMode = null
        testOverrideGoogleClientId = null
    }
}
