package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class OtpRegisterResponseDto(
    @SerializedName("registrationId")
    val registrationId: String,

    @SerializedName("expiresInSeconds")
    val expiresInSeconds: Long,

    @SerializedName("message")
    val message: String
)
