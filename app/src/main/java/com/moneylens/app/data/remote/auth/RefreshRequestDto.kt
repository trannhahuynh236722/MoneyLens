package com.moneylens.app.data.remote.auth

data class RefreshRequestDto(
    val refreshToken: String
) {
    override fun toString(): String = "RefreshRequestDto[redacted]"
}
