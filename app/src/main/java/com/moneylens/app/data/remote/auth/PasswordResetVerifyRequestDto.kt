package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class PasswordResetVerifyRequestDto(
    @SerializedName("resetId")
    val resetId: String,

    @SerializedName("otp")
    val otp: String
)
