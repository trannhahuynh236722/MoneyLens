package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class PasswordResetRequestResponseDto(
    @SerializedName("resetId")
    val resetId: String,

    @SerializedName("expiresInSeconds")
    val expiresInSeconds: Long,

    @SerializedName("cooldownSeconds")
    val cooldownSeconds: Long,

    @SerializedName("message")
    val message: String
)
