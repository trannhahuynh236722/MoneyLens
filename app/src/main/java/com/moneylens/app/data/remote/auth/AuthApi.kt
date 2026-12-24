package com.moneylens.app.data.remote.auth

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.POST

interface AuthApi {

    @POST("api/auth/login")
    suspend fun login(
        @Body request: LoginRequestDto
    ): Response<LoginResponseDto>

    @POST("api/auth/google")
    suspend fun loginWithGoogle(
        @Body request: GoogleLoginRequestDto
    ): Response<LoginResponseDto>

    @POST("api/auth/register")
    suspend fun register(
        @Body request: RegisterRequestDto
    ): Response<RegisterResponseDto>

    @POST("api/auth/register/request")
    suspend fun requestRegistrationOtp(
        @Body request: OtpRegisterRequestDto
    ): Response<OtpRegisterResponseDto>

    @POST("api/auth/register/verify")
    suspend fun verifyRegistrationOtp(
        @Body request: OtpVerifyRequestDto
    ): Response<OtpVerifyResponseDto>

    @POST("api/auth/register/resend")
    suspend fun resendRegistrationOtp(
        @Body request: OtpResendRequestDto
    ): Response<OtpResendResponseDto>

    @POST("api/auth/password-reset/request")
    suspend fun requestPasswordReset(
        @Body request: PasswordResetRequestDto
    ): Response<PasswordResetRequestResponseDto>

    @POST("api/auth/password-reset/verify")
    suspend fun verifyPasswordReset(
        @Body request: PasswordResetVerifyRequestDto
    ): Response<PasswordResetVerifyResponseDto>

    @POST("api/auth/password-reset/resend")
    suspend fun resendPasswordReset(
        @Body request: PasswordResetResendRequestDto
    ): Response<PasswordResetResendResponseDto>

    @POST("api/auth/password-reset/confirm")
    suspend fun confirmPasswordReset(
        @Body request: PasswordResetConfirmRequestDto
    ): Response<PasswordResetConfirmResponseDto>

    @POST("api/auth/refresh")
    suspend fun refresh(
        @Body request: RefreshRequestDto
    ): Response<RefreshResponseDto>

    @POST("api/auth/logout")
    suspend fun logout(
        @Body request: LogoutRequestDto
    ): Response<Unit>
}
