
package com.moneylens.app.data.remote.auth

data class LoginResponseDto(
    val userId: Long,
    val fullName: String,
    val email: String,
    val accessToken: String,
    val tokenType: String,
    val expiresIn: Long,
    val refreshToken: String? = null,
    val refreshExpiresIn: Long? = null
) {
    override fun toString(): String =
        "LoginResponseDto(userId=$userId, email=$email, tokens=[redacted])"
}
