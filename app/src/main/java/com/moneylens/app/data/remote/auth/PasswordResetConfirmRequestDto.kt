package com.moneylens.app.data.remote.auth

import com.google.gson.annotations.SerializedName

data class PasswordResetConfirmRequestDto(
    @SerializedName("resetId")
    val resetId: String,

    @SerializedName("resetToken")
    val resetToken: String,

    @SerializedName("newPassword")
    val newPassword: String
)
