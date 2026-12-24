package com.moneylens.app.data.remote.auth

data class GoogleLoginRequestDto(
    val idToken: String
) {
    override fun toString(): String = "GoogleLoginRequestDto(idToken=[PROTECTED])"
}
