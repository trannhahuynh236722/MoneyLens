package com.moneylens.app.data.remote.auth

data class RegisterResponseDto(
    val userId: Long,
    val fullName: String,
    val email: String
)
