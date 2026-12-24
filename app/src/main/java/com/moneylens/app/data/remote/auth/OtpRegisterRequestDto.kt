package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class OtpRegisterRequestDto(
    @SerializedName("fullName")
    val fullName: String,

    @SerializedName("email")
    val email: String,

    @SerializedName("password")
    val password: String
)
