package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class PasswordResetVerifyResponseDto(
    @SerializedName("resetToken")
    val resetToken: String,

    @SerializedName("message")
    val message: String
)
