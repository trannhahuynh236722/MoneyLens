package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class OtpResendRequestDto(
    @SerializedName("registrationId")
    val registrationId: String
)
