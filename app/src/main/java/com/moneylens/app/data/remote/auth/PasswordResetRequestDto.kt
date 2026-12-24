package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class PasswordResetRequestDto(
    @SerializedName("email")
    val email: String
)
