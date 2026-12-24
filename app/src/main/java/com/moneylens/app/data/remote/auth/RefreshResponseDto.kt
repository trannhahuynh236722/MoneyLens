package com.moneylens.app.data.remote.auth

data class RefreshResponseDto(
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String,
    val expiresIn: Long,
    val refreshExpiresIn: Long
) {
    override fun toString(): String =
        "RefreshResponseDto(tokenType=$tokenType, expiresIn=$expiresIn, tokens=[redacted])"
}
