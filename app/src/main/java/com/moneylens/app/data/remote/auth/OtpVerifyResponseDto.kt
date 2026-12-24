package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class OtpVerifyResponseDto(
    @SerializedName("status")
    val status: String,

    @SerializedName("message")
    val message: String,

    @SerializedName("userId")
    val userId: Long,

    @SerializedName("email")
    val email: String
)
