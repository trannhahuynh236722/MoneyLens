package com.moneylens.app.data.remote.auth

data class LogoutRequestDto(
    val refreshToken: String
) {
    override fun toString(): String = "LogoutRequestDto[redacted]"
}
