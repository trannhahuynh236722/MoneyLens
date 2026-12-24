package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class PasswordResetResendRequestDto(
    @SerializedName("resetId")
    val resetId: String
)
