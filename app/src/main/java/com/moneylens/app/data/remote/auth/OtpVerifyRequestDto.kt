package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class OtpVerifyRequestDto(
    @SerializedName("registrationId")
    val registrationId: String,

    @SerializedName("otp")
    val otp: String
)
