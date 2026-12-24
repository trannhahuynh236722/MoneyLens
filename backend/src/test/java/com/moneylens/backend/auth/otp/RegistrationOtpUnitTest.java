package com.moneylens.backend.auth.otp;

import com.moneylens.backend.auth.dto.*;
import com.moneylens.backend.email.*;
import com.moneylens.backend.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RegistrationOtpUnitTest {

    private PendingRegistrationRepository pendingRepository;
    private UserRepository userRepository;
    private EmailSender emailSender;
    private EmailTemplateService emailTemplateService;
    private OtpProperties otpProperties;
    private Environment environment;
    private RegistrationOtpService service;

    private static final String FULL_NAME = "Nguyen Van QA";
    private static final String EMAIL = "qa-user@example.com";
    private static final String PASSWORD = "SecurePassword123!";
    private static final byte[] FIXED_SECRET = "01234567890123456789012345678901".getBytes();

    @BeforeEach
    void setUp() {
        pendingRepository = mock(PendingRegistrationRepository.class);
        userRepository = mock(UserRepository.class);
        emailSender = mock(EmailSender.class);
        emailTemplateService = new EmailTemplateService();
        otpProperties = new OtpProperties(
                "01234567890123456789012345678901",
                Duration.ofMinutes(5),
                5,
                Duration.ofSeconds(60),
                3
        );
        environment = new MockEnvironment();

        service = new RegistrationOtpService(
                pendingRepository,
                userRepository,
                emailSender,
                emailTemplateService,
                otpProperties,
                environment
        );
    }

    @Test
    void requestRegistration_Success() {
        when(userRepository.findLocalUserByEmail(EMAIL)).thenReturn(Optional.empty());

        OtpRegisterRequest req = new OtpRegisterRequest(FULL_NAME, EMAIL, PASSWORD);
        OtpRegisterResponse resp = service.requestRegistration(req);

        assertNotNull(resp);
        assertNotNull(resp.registrationId());
        assertEquals(300, resp.expiresInSeconds());
        assertTrue(resp.message().contains("Ma xac thuc da duoc gui"));

        verify(pendingRepository).expirePendingByEmail(EMAIL);
        ArgumentCaptor<PendingRegistration> pendingCaptor = ArgumentCaptor.forClass(PendingRegistration.class);
        verify(pendingRepository).insert(pendingCaptor.capture());

        PendingRegistration saved = pendingCaptor.getValue();
        assertEquals(resp.registrationId(), saved.registrationId());
        assertEquals(EMAIL, saved.email());
        assertEquals(FULL_NAME, saved.fullName());
        assertEquals("PENDING", saved.status());
        assertEquals(0, saved.attemptCount());
        assertEquals(5, saved.maxAttempts());
        assertEquals(32, saved.otpHash().length);

        ArgumentCaptor<EmailMessage> emailCaptor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender).send(emailCaptor.capture());
        EmailMessage sent = emailCaptor.getValue();
        assertEquals(EMAIL, sent.recipient().email());
        assertEquals(EmailType.REGISTRATION_OTP, sent.type());
        assertTrue(sent.textBody().matches("(?s).*Mã xác thực \\(OTP\\) của bạn là: [0-9]{6}.*"));
    }

    @Test
    void requestRegistration_DuplicateEmail_AntiEnumeration() {
        when(userRepository.findLocalUserByEmail(EMAIL)).thenReturn(Optional.of(
                new UserRepository.LocalUser(1L, FULL_NAME, EMAIL, "hash", "ACTIVE")
        ));

        OtpRegisterRequest req = new OtpRegisterRequest(FULL_NAME, EMAIL, PASSWORD);
        OtpRegisterResponse resp = service.requestRegistration(req);

        assertNotNull(resp);
        assertNotNull(resp.registrationId());
        assertEquals(300, resp.expiresInSeconds());
        assertTrue(resp.message().contains("Ma xac thuc da duoc gui"));

        // Must NOT save to pending repository and must NOT send email
        verify(pendingRepository, never()).insert(any());
        verify(emailSender, never()).send(any());
    }

    @Test
    void requestRegistration_BlankFullName_ThrowsBadRequest() {
        OtpRegisterRequest req = new OtpRegisterRequest("   ", EMAIL, PASSWORD);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.requestRegistration(req));
        assertEquals(400, ex.getStatusCode().value());
    }

    @Test
    void requestRegistration_PasswordExceeds72Bytes_ThrowsBadRequest() {
        String longPassword = "x".repeat(73);
        OtpRegisterRequest req = new OtpRegisterRequest(FULL_NAME, EMAIL, longPassword);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.requestRegistration(req));
        assertEquals(400, ex.getStatusCode().value());
    }

    @Test
    void requestRegistration_DatabaseInsertFails_EmailNeverSent() {
        when(userRepository.findLocalUserByEmail(EMAIL)).thenReturn(Optional.empty());
        doThrow(new RuntimeException("DB connection error")).when(pendingRepository).insert(any());

        OtpRegisterRequest req = new OtpRegisterRequest(FULL_NAME, EMAIL, PASSWORD);
        assertThrows(RuntimeException.class, () -> service.requestRegistration(req));

        // Critical guarantee: If DB commit fails, email must NEVER be sent
        verify(emailSender, never()).send(any());
    }

    @Test
    void requestRegistration_EmailDeliveryFailure_ExpiresPendingAndThrows503() {
        when(userRepository.findLocalUserByEmail(EMAIL)).thenReturn(Optional.empty());
        doThrow(new EmailDeliveryException("SMTP server down")).when(emailSender).send(any());

        OtpRegisterRequest req = new OtpRegisterRequest(FULL_NAME, EMAIL, PASSWORD);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.requestRegistration(req));
        assertEquals(503, ex.getStatusCode().value());
        verify(pendingRepository, times(2)).expirePendingByEmail(EMAIL);
    }

    @Test
    void verifyRegistration_Success() {
        String regId = "test-uuid-1234-5678-9012-345678901234";
        String otp = "123456";
        byte[] otpHash = OtpCrypto.computeHmac(FIXED_SECRET, regId, "REGISTRATION_OTP", otp);

        PendingRegistration pending = new PendingRegistration(
                regId, EMAIL, FULL_NAME, "pw-hash", otpHash, "REGISTRATION_OTP",
                "PENDING", 0, 5, 0, 3,
                Instant.now().minusSeconds(10), Instant.now().plusSeconds(290),
                Instant.now().plusSeconds(50), null
        );

        when(pendingRepository.findById(regId)).thenReturn(Optional.of(pending));
        when(pendingRepository.consumeAtomic(regId)).thenReturn(true);
        when(userRepository.createLocalUser(FULL_NAME, EMAIL, "pw-hash")).thenReturn(101L);

        OtpVerifyRequest verifyReq = new OtpVerifyRequest(regId, otp);
        OtpVerifyResponse resp = service.verifyRegistration(verifyReq);

        assertNotNull(resp);
        assertEquals("VERIFIED", resp.status());
        assertEquals(101L, resp.userId());
        assertEquals(EMAIL, resp.email());
        verify(pendingRepository).consumeAtomic(regId);
        verify(userRepository).createLocalUser(FULL_NAME, EMAIL, "pw-hash");
    }

    @Test
    void verifyRegistration_WrongOtp_IncrementsAttemptCount() {
        String regId = "test-uuid-1234-5678-9012-345678901234";
        String otp = "123456";
        byte[] otpHash = OtpCrypto.computeHmac(FIXED_SECRET, regId, "REGISTRATION_OTP", otp);

        PendingRegistration pending = new PendingRegistration(
                regId, EMAIL, FULL_NAME, "pw-hash", otpHash, "REGISTRATION_OTP",
                "PENDING", 2, 5, 0, 3,
                Instant.now().minusSeconds(10), Instant.now().plusSeconds(290),
                Instant.now().plusSeconds(50), null
        );

        when(pendingRepository.findById(regId)).thenReturn(Optional.of(pending));
        when(pendingRepository.recordFailedAttemptAtomic(regId))
                .thenReturn(new PendingRegistrationRepository.FailedAttemptResult(true, 3, 5, false));

        OtpVerifyRequest verifyReq = new OtpVerifyRequest(regId, "999999");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.verifyRegistration(verifyReq));
        assertEquals(400, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Ban con 2 lan thu"));

        verify(pendingRepository).recordFailedAttemptAtomic(regId);
        verify(userRepository, never()).createLocalUser(any(), any(), any());
    }

    @Test
    void verifyRegistration_MaxAttemptsExceeded_LocksRequest() {
        String regId = "test-uuid-1234-5678-9012-345678901234";
        String otp = "123456";
        byte[] otpHash = OtpCrypto.computeHmac(FIXED_SECRET, regId, "REGISTRATION_OTP", otp);

        PendingRegistration pending = new PendingRegistration(
                regId, EMAIL, FULL_NAME, "pw-hash", otpHash, "REGISTRATION_OTP",
                "PENDING", 4, 5, 0, 3,
                Instant.now().minusSeconds(10), Instant.now().plusSeconds(290),
                Instant.now().plusSeconds(50), null
        );

        when(pendingRepository.findById(regId)).thenReturn(Optional.of(pending));
        when(pendingRepository.recordFailedAttemptAtomic(regId))
                .thenReturn(new PendingRegistrationRepository.FailedAttemptResult(true, 5, 5, true));

        OtpVerifyRequest verifyReq = new OtpVerifyRequest(regId, "999999");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.verifyRegistration(verifyReq));
        assertEquals(400, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("bi khoa do vuot qua so lan thu"));

        verify(pendingRepository).recordFailedAttemptAtomic(regId);
    }

    @Test
    void verifyRegistration_ExpiredOtp_ThrowsBadRequest() {
        String regId = "test-uuid-1234-5678-9012-345678901234";
        String otp = "123456";
        byte[] otpHash = OtpCrypto.computeHmac(FIXED_SECRET, regId, "REGISTRATION_OTP", otp);

        PendingRegistration pending = new PendingRegistration(
                regId, EMAIL, FULL_NAME, "pw-hash", otpHash, "REGISTRATION_OTP",
                "PENDING", 0, 5, 0, 3,
                Instant.now().minusSeconds(310), Instant.now().minusSeconds(10),
                Instant.now().minusSeconds(250), null
        );

        when(pendingRepository.findById(regId)).thenReturn(Optional.of(pending));

        OtpVerifyRequest verifyReq = new OtpVerifyRequest(regId, otp);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.verifyRegistration(verifyReq));
        assertEquals(400, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("da het han"));
    }

    @Test
    void verifyRegistration_ReplayAttack_AlreadyConsumed_ThrowsBadRequest() {
        String regId = "test-uuid-1234-5678-9012-345678901234";
        String otp = "123456";
        byte[] otpHash = OtpCrypto.computeHmac(FIXED_SECRET, regId, "REGISTRATION_OTP", otp);

        PendingRegistration pending = new PendingRegistration(
                regId, EMAIL, FULL_NAME, "pw-hash", otpHash, "REGISTRATION_OTP",
                "PENDING", 0, 5, 0, 3,
                Instant.now().minusSeconds(10), Instant.now().plusSeconds(290),
                Instant.now().plusSeconds(50), null
        );

        when(pendingRepository.findById(regId)).thenReturn(Optional.of(pending));
        // Atomic consume fails because another concurrent thread won the race
        when(pendingRepository.consumeAtomic(regId)).thenReturn(false);

        OtpVerifyRequest verifyReq = new OtpVerifyRequest(regId, otp);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.verifyRegistration(verifyReq));
        assertEquals(400, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("da duoc su dung"));

        verify(userRepository, never()).createLocalUser(any(), any(), any());
    }

    @Test
    void resendOtp_Success() {
        String regId = "test-uuid-1234-5678-9012-345678901234";
        byte[] oldOtpHash = OtpCrypto.computeHmac(FIXED_SECRET, regId, "REGISTRATION_OTP", "111111");

        PendingRegistration pending = new PendingRegistration(
                regId, EMAIL, FULL_NAME, "pw-hash", oldOtpHash, "REGISTRATION_OTP",
                "PENDING", 3, 5, 0, 3,
                Instant.now().minusSeconds(70), Instant.now().plusSeconds(230),
                Instant.now().minusSeconds(10), null // Cooldown expired 10s ago
        );

        when(pendingRepository.findById(regId)).thenReturn(Optional.of(pending));
        when(pendingRepository.updateForResendAtomic(eq(regId), any(byte[].class), any(Instant.class), any(Instant.class), eq(0)))
                .thenReturn(true);

        OtpResendRequest resendReq = new OtpResendRequest(regId);
        OtpResendResponse resp = service.resendOtp(resendReq);

        assertNotNull(resp);
        assertEquals(regId, resp.registrationId());
        assertEquals(300, resp.expiresInSeconds());
        assertEquals(60, resp.cooldownSeconds());

        verify(pendingRepository).updateForResendAtomic(eq(regId), any(byte[].class), any(Instant.class), any(Instant.class), eq(0));
        verify(emailSender).send(any(EmailMessage.class));
    }

    @Test
    void resendOtp_ConcurrentRace_AtomicUpdateFails_Throws429() {
        String regId = "test-uuid-1234-5678-9012-345678901234";
        byte[] oldOtpHash = OtpCrypto.computeHmac(FIXED_SECRET, regId, "REGISTRATION_OTP", "111111");

        PendingRegistration pending = new PendingRegistration(
                regId, EMAIL, FULL_NAME, "pw-hash", oldOtpHash, "REGISTRATION_OTP",
                "PENDING", 0, 5, 1, 3,
                Instant.now().minusSeconds(70), Instant.now().plusSeconds(230),
                Instant.now().minusSeconds(10), null
        );

        when(pendingRepository.findById(regId)).thenReturn(Optional.of(pending));
        // Another thread won the atomic update race
        when(pendingRepository.updateForResendAtomic(eq(regId), any(byte[].class), any(Instant.class), any(Instant.class), eq(1)))
                .thenReturn(false);

        OtpResendRequest resendReq = new OtpResendRequest(regId);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.resendOtp(resendReq));
        assertEquals(429, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("dang duoc xu ly"));
        verify(emailSender, never()).send(any());
    }

    @Test
    void resendOtp_CooldownNotMet_Throws429() {
        String regId = "test-uuid-1234-5678-9012-345678901234";
        byte[] oldOtpHash = OtpCrypto.computeHmac(FIXED_SECRET, regId, "REGISTRATION_OTP", "111111");

        PendingRegistration pending = new PendingRegistration(
                regId, EMAIL, FULL_NAME, "pw-hash", oldOtpHash, "REGISTRATION_OTP",
                "PENDING", 0, 5, 0, 3,
                Instant.now().minusSeconds(10), Instant.now().plusSeconds(290),
                Instant.now().plusSeconds(50), null // Cooldown still has 50s remaining
        );

        when(pendingRepository.findById(regId)).thenReturn(Optional.of(pending));

        OtpResendRequest resendReq = new OtpResendRequest(regId);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.resendOtp(resendReq));
        assertEquals(429, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Vui long doi"));
    }

    @Test
    void resendOtp_MaxResendsExceeded_ThrowsBadRequest() {
        String regId = "test-uuid-1234-5678-9012-345678901234";
        byte[] oldOtpHash = OtpCrypto.computeHmac(FIXED_SECRET, regId, "REGISTRATION_OTP", "111111");

        PendingRegistration pending = new PendingRegistration(
                regId, EMAIL, FULL_NAME, "pw-hash", oldOtpHash, "REGISTRATION_OTP",
                "PENDING", 0, 5, 3, 3, // Already 3 resends out of max 3
                Instant.now().minusSeconds(70), Instant.now().plusSeconds(230),
                Instant.now().minusSeconds(10), null
        );

        when(pendingRepository.findById(regId)).thenReturn(Optional.of(pending));

        OtpResendRequest resendReq = new OtpResendRequest(regId);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.resendOtp(resendReq));
        assertEquals(400, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Da vuot qua so lan gui lai"));
    }

    @Test
    void otpCrypto_6DigitGeneration_ProducesValidNumericStrings() {
        for (int i = 0; i < 500; i++) {
            String otp = OtpCrypto.generate6DigitOtp();
            assertEquals(6, otp.length());
            assertTrue(otp.matches("^[0-9]{6}$"));
        }
    }

    @Test
    void otpCrypto_HmacValidation_MatchesStrictly() {
        String regId = "test-id";
        String purpose = "REGISTRATION_OTP";
        String otp = "654321";

        byte[] hmac = OtpCrypto.computeHmac(FIXED_SECRET, regId, purpose, otp);
        assertEquals(32, hmac.length);

        assertTrue(OtpCrypto.verifyHmac(FIXED_SECRET, regId, purpose, otp, hmac));
        assertFalse(OtpCrypto.verifyHmac(FIXED_SECRET, regId, purpose, "654320", hmac));
        assertFalse(OtpCrypto.verifyHmac(FIXED_SECRET, "other-id", purpose, otp, hmac));
        assertFalse(OtpCrypto.verifyHmac(FIXED_SECRET, regId, "OTHER_PURPOSE", otp, hmac));
    }

    @Test
    void otpProperties_ProductionProfile_WithoutSecret_FailsClosed() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("production");

        OtpProperties propsWithoutSecret = new OtpProperties(
                null,
                Duration.ofMinutes(5),
                5,
                Duration.ofSeconds(60),
                3,
                false
        );

        assertThrows(IllegalStateException.class, () -> propsWithoutSecret.resolveSecret(prodEnv));
    }

    @Test
    void otpProperties_DefaultProfile_WithoutSecret_FailsClosed() {
        MockEnvironment defaultEnv = new MockEnvironment();

        OtpProperties propsWithoutSecret = new OtpProperties(
                null,
                Duration.ofMinutes(5),
                5,
                Duration.ofSeconds(60),
                3,
                false
        );

        assertThrows(IllegalStateException.class, () -> propsWithoutSecret.resolveSecret(defaultEnv));
    }

    @Test
    void otpProperties_CustomProfile_WithoutSecret_FailsClosed() {
        MockEnvironment customEnv = new MockEnvironment();
        customEnv.setActiveProfiles("staging");

        OtpProperties propsWithoutSecret = new OtpProperties(
                "",
                Duration.ofMinutes(5),
                5,
                Duration.ofSeconds(60),
                3,
                false
        );

        assertThrows(IllegalStateException.class, () -> propsWithoutSecret.resolveSecret(customEnv));
    }

    @Test
    void otpProperties_TargetingPort3306_WithoutSecret_FailsClosed() {
        MockEnvironment qaFlagEnv = new MockEnvironment();
        qaFlagEnv.setProperty("moneylens.email.qa-enabled", "true");
        qaFlagEnv.setProperty("spring.datasource.url", "jdbc:mariadb://127.0.0.1:3306/moneylens_qa_test");

        OtpProperties propsWithoutSecret = new OtpProperties(
                null,
                Duration.ofMinutes(5),
                5,
                Duration.ofSeconds(60),
                3,
                false
        );

        assertThrows(IllegalStateException.class, () -> propsWithoutSecret.resolveSecret(qaFlagEnv));
    }

    @Test
    void otpProperties_TargetingMoneylensDb_WithoutSecret_FailsClosed() {
        MockEnvironment qaFlagEnv = new MockEnvironment();
        qaFlagEnv.setProperty("moneylens.mariadb.qa", "true");
        qaFlagEnv.setProperty("spring.datasource.url", "jdbc:mariadb://127.0.0.1:54321/moneylens_db");

        OtpProperties propsWithoutSecret = new OtpProperties(
                null,
                Duration.ofMinutes(5),
                5,
                Duration.ofSeconds(60),
                3,
                false
        );

        assertThrows(IllegalStateException.class, () -> propsWithoutSecret.resolveSecret(qaFlagEnv));
    }

    @Test
    void otpProperties_EvenInQaEnvironment_WithoutSecret_FailsClosed() {
        MockEnvironment validQaEnv = new MockEnvironment();
        validQaEnv.setProperty("moneylens.email.qa-enabled", "true");
        validQaEnv.setProperty("spring.datasource.url", "jdbc:mariadb://127.0.0.1:50001/moneylens_qa_12345678901234567890123456789012");

        OtpProperties propsWithoutSecret = new OtpProperties(
                null,
                Duration.ofMinutes(5),
                5,
                Duration.ofSeconds(60),
                3,
                false
        );

        assertThrows(IllegalStateException.class, () -> propsWithoutSecret.resolveSecret(validQaEnv));
    }

    @Test
    void authController_WhenOtpRequired_AndOtpServiceNull_FailsClosedWith503() {
        com.moneylens.backend.auth.AuthService authService = mock(com.moneylens.backend.auth.AuthService.class);
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.auth.registration.mode", "otp_required");

        com.moneylens.backend.auth.AuthController controller =
                new com.moneylens.backend.auth.AuthController(authService, null, env);

        RegisterRequest req = new RegisterRequest("Old Client User", "old-client@example.com", "Password123!");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> controller.register(req));

        assertEquals(503, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Registration service unavailable"));
        verify(authService, never()).register(any());
    }

    @Test
    void authController_WhenOtpRequired_AndOtpServicePresent_RejectsLegacyRegisterWith403() {
        com.moneylens.backend.auth.AuthService authService = mock(com.moneylens.backend.auth.AuthService.class);
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.auth.registration.mode", "otp_required");

        com.moneylens.backend.auth.AuthController controller =
                new com.moneylens.backend.auth.AuthController(authService, service, env);

        RegisterRequest req = new RegisterRequest("Old Client User", "old-client@example.com", "Password123!");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> controller.register(req));

        assertEquals(403, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Direct unverified registration is disabled"));
        verify(authService, never()).register(any());
    }

    @Test
    void authController_WhenLegacyMode_AllowsDirectRegistration() {
        com.moneylens.backend.auth.AuthService authService = mock(com.moneylens.backend.auth.AuthService.class);
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.auth.registration.mode", "legacy");

        com.moneylens.backend.auth.AuthController controller =
                new com.moneylens.backend.auth.AuthController(authService, service, env);

        RegisterRequest req = new RegisterRequest("Legacy User", "legacy@example.com", "Password123!");
        when(authService.register(req)).thenReturn(new RegisterResponse(1L, "Legacy User", "legacy@example.com"));

        var response = controller.register(req);
        assertEquals(201, response.getStatusCode().value());
        assertEquals("legacy@example.com", response.getBody().email());
        verify(authService).register(req);
    }

    @Test
    void otpProperties_ConfiguredSecretUnder32Bytes_ThrowsIllegalStateException() {
        MockEnvironment env = new MockEnvironment();
        OtpProperties shortSecretProps = new OtpProperties(
                "too-short-secret",
                Duration.ofMinutes(5),
                5,
                Duration.ofSeconds(60),
                3,
                false
        );

        assertThrows(IllegalStateException.class, () -> shortSecretProps.resolveSecret(env));
    }

    @Test
    void otpProperties_ConfiguredSecret_ConsistentAcrossSimulatedRestart() {
        String configuredSecret = "this-is-a-valid-32-byte-secret-for-hmac-sha256-test";
        MockEnvironment envBeforeRestart = new MockEnvironment();
        MockEnvironment envAfterRestart = new MockEnvironment();

        OtpProperties props1 = new OtpProperties(configuredSecret, Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3, false);
        OtpProperties props2 = new OtpProperties(configuredSecret, Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3, false);

        byte[] secret1 = props1.resolveSecret(envBeforeRestart);
        byte[] secret2 = props2.resolveSecret(envAfterRestart);

        assertArrayEquals(secret1, secret2);

        // Verification computed with secret1 passes with secret2
        byte[] hmac = OtpCrypto.computeHmac(secret1, "reg-1", "REGISTRATION_OTP", "123456");
        assertTrue(OtpCrypto.verifyHmac(secret2, "reg-1", "REGISTRATION_OTP", "123456", hmac));
    }

    @Test
    void isVerifiedRegistrationRequired_ReflectsConfiguration() {
        MockEnvironment legacyEnv = new MockEnvironment();
        RegistrationOtpService legacyService = new RegistrationOtpService(
                pendingRepository, userRepository, emailSender, emailTemplateService,
                new OtpProperties("01234567890123456789012345678901", Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3, false),
                legacyEnv
        );
        assertFalse(legacyService.isVerifiedRegistrationRequired());

        RegistrationOtpService requiredServiceByProp = new RegistrationOtpService(
                pendingRepository, userRepository, emailSender, emailTemplateService,
                new OtpProperties("01234567890123456789012345678901", Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3, true),
                legacyEnv
        );
        assertTrue(requiredServiceByProp.isVerifiedRegistrationRequired());

        MockEnvironment otpModeEnv = new MockEnvironment();
        otpModeEnv.setProperty("moneylens.auth.registration.mode", "otp_required");
        RegistrationOtpService requiredServiceByMode = new RegistrationOtpService(
                pendingRepository, userRepository, emailSender, emailTemplateService,
                new OtpProperties("01234567890123456789012345678901", Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3, false),
                otpModeEnv
        );
        assertTrue(requiredServiceByMode.isVerifiedRegistrationRequired());
    }
}
