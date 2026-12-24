package com.moneylens.app.data.remote.auth

data class RegisterRequestDto(
    val fullName: String,
    val email: String,
    val password: String
) {
    override fun toString(): String =
        "RegisterRequestDto(fullName=$fullName, email=$email, password=[redacted])"
}
