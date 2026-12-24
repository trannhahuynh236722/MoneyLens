package com.moneylens.backend.auth;

import com.moneylens.backend.auth.dto.RegisterRequest;
import com.moneylens.backend.auth.dto.RegisterResponse;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import com.moneylens.backend.auth.dto.GoogleLoginRequest;
import com.moneylens.backend.auth.dto.LoginRequest;
import com.moneylens.backend.auth.dto.LoginResponse;
import com.moneylens.backend.auth.dto.LogoutRequest;
import com.moneylens.backend.auth.dto.RefreshRequest;
import com.moneylens.backend.auth.dto.RefreshResponse;
import com.moneylens.backend.auth.dto.OtpRegisterRequest;
import com.moneylens.backend.auth.dto.OtpRegisterResponse;
import com.moneylens.backend.auth.dto.OtpVerifyRequest;
import com.moneylens.backend.auth.dto.OtpVerifyResponse;
import com.moneylens.backend.auth.dto.OtpResendRequest;
import com.moneylens.backend.auth.dto.OtpResendResponse;
import com.moneylens.backend.auth.dto.PasswordResetRequest;
import com.moneylens.backend.auth.dto.PasswordResetRequestResponse;
import com.moneylens.backend.auth.dto.PasswordResetVerifyRequest;
import com.moneylens.backend.auth.dto.PasswordResetVerifyResponse;
import com.moneylens.backend.auth.dto.PasswordResetResendRequest;
import com.moneylens.backend.auth.dto.PasswordResetResendResponse;
import com.moneylens.backend.auth.dto.PasswordResetConfirmRequest;
import com.moneylens.backend.auth.dto.PasswordResetConfirmResponse;
import com.moneylens.backend.auth.otp.RegistrationOtpService;
import com.moneylens.backend.auth.passwordreset.PasswordResetService;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final RegistrationOtpService registrationOtpService;
    private final PasswordResetService passwordResetService;
    private final org.springframework.core.env.Environment environment;

    public AuthController(AuthService authService) {
        this(authService, null, null, null);
    }

    public AuthController(AuthService authService, RegistrationOtpService registrationOtpService) {
        this(authService, registrationOtpService, null, null);
    }

    public AuthController(
            AuthService authService,
            RegistrationOtpService registrationOtpService,
            org.springframework.core.env.Environment environment
    ) {
        this(authService, registrationOtpService, null, environment);
    }

    public AuthController(
            AuthService authService,
            RegistrationOtpService registrationOtpService,
            PasswordResetService passwordResetService
    ) {
        this(authService, registrationOtpService, passwordResetService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AuthController(
            AuthService authService,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            RegistrationOtpService registrationOtpService,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            PasswordResetService passwordResetService,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            org.springframework.core.env.Environment environment
    ) {
        this.authService = authService;
        this.registrationOtpService = registrationOtpService;
        this.passwordResetService = passwordResetService;
        this.environment = environment;
    }

    public boolean isOtpRequired() {
        if (registrationOtpService != null && registrationOtpService.isVerifiedRegistrationRequired()) {
            return true;
        }
        if (environment != null) {
            String mode = environment.getProperty("moneylens.auth.registration.mode");
            if ("otp_required".equalsIgnoreCase(mode) || "otp".equalsIgnoreCase(mode)) {
                return true;
            }
            return Boolean.parseBoolean(environment.getProperty("moneylens.auth.otp.require-verified-registration", "false"));
        }
        return false;
    }

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(
            @Valid @RequestBody RegisterRequest request
    ) {
        if (isOtpRequired()) {
            if (registrationOtpService == null) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Registration service unavailable. Verified registration is required but OTP service is not configured."
                );
            }
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Direct unverified registration is disabled. Please verify your email via /api/auth/register/request"
            );
        }

        RegisterResponse response =
                authService.register(request);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @PostMapping("/register/request")
    public ResponseEntity<OtpRegisterResponse> registerRequest(
            @Valid @RequestBody OtpRegisterRequest request
    ) {
        if (registrationOtpService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Registration OTP service not available");
        }
        OtpRegisterResponse response = registrationOtpService.requestRegistration(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/register/verify")
    public ResponseEntity<OtpVerifyResponse> registerVerify(
            @Valid @RequestBody OtpVerifyRequest request
    ) {
        if (registrationOtpService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Registration OTP service not available");
        }
        OtpVerifyResponse response = registrationOtpService.verifyRegistration(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/register/resend")
    public ResponseEntity<OtpResendResponse> registerResend(
            @Valid @RequestBody OtpResendRequest request
    ) {
        if (registrationOtpService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Registration OTP service not available");
        }
        OtpResendResponse response = registrationOtpService.resendOtp(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request
    ) {
        LoginResponse response = authService.login(request);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @PostMapping("/google")
    public ResponseEntity<LoginResponse> loginWithGoogle(
            @Valid @RequestBody GoogleLoginRequest request
    ) {
        LoginResponse response = authService.loginWithGoogle(request);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @PostMapping("/refresh")
    public ResponseEntity<RefreshResponse> refresh(
            @Valid @RequestBody RefreshRequest request
    ) {
        RefreshResponse response = authService.refresh(request);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @Valid @RequestBody LogoutRequest request
    ) {
        authService.logout(request);

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(
            @AuthenticationPrincipal Jwt jwt
    ) {
        authService.logoutAll(jwt);

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    @PostMapping("/password-reset/request")
    public ResponseEntity<PasswordResetRequestResponse> passwordResetRequest(
            @Valid @RequestBody PasswordResetRequest request
    ) {
        if (passwordResetService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Password reset service not available");
        }
        PasswordResetRequestResponse response = passwordResetService.requestReset(request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @PostMapping("/password-reset/verify")
    public ResponseEntity<PasswordResetVerifyResponse> passwordResetVerify(
            @Valid @RequestBody PasswordResetVerifyRequest request
    ) {
        if (passwordResetService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Password reset service not available");
        }
        PasswordResetVerifyResponse response = passwordResetService.verifyOtp(request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @PostMapping("/password-reset/resend")
    public ResponseEntity<PasswordResetResendResponse> passwordResetResend(
            @Valid @RequestBody PasswordResetResendRequest request
    ) {
        if (passwordResetService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Password reset service not available");
        }
        PasswordResetResendResponse response = passwordResetService.resendOtp(request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @PostMapping("/password-reset/confirm")
    public ResponseEntity<PasswordResetConfirmResponse> passwordResetConfirm(
            @Valid @RequestBody PasswordResetConfirmRequest request
    ) {
        if (passwordResetService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Password reset service not available");
        }
        PasswordResetConfirmResponse response = passwordResetService.confirmReset(request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }
}
