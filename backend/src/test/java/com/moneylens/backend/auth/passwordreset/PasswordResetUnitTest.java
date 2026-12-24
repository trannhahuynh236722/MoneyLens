package com.moneylens.backend.auth.passwordreset;

import com.moneylens.backend.auth.dto.*;
import com.moneylens.backend.auth.otp.OtpCrypto;
import com.moneylens.backend.email.*;
import com.moneylens.backend.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PasswordResetUnitTest {

    private PasswordResetRepository repository;
    private UserRepository userRepository;
    private EmailSender emailSender;
    private EmailTemplateService emailTemplateService;
    private PasswordResetProperties properties;
    private Environment environment;
    private PlatformTransactionManager transactionManager;
    private TransactionStatus transactionStatus;
    private PasswordResetService service;

    private static final String EMAIL = "user@example.com";
    private static final String FULL_NAME = "Test User";
    private static final byte[] FIXED_SECRET = "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void setUp() {
        repository = mock(PasswordResetRepository.class);
        userRepository = mock(UserRepository.class);
        emailSender = mock(EmailSender.class);
        emailTemplateService = new EmailTemplateService();
        properties = new PasswordResetProperties(
                "01234567890123456789012345678901",
                Duration.ofMinutes(5),
                5,
                Duration.ofSeconds(60),
                3
        );
        environment = new MockEnvironment();
        transactionManager = mock(PlatformTransactionManager.class);
        transactionStatus = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);

        ObjectProvider sessionRevocationProvider = mock(ObjectProvider.class);
        ObjectProvider sessionModeProvider = mock(ObjectProvider.class);

        service = new PasswordResetService(
                repository,
                userRepository,
                emailSender,
                emailTemplateService,
                properties,
                environment,
                transactionManager,
                sessionRevocationProvider,
                sessionModeProvider
        );
    }

    @Test
    @DisplayName("Request reset with valid LOCAL user sends email and returns generic message")
    void testRequestResetValidLocalUser() {
        when(userRepository.findUserSummaryByEmail(EMAIL)).thenReturn(Optional.of(
                new UserRepository.UserSummary(10L, FULL_NAME, EMAIL, "LOCAL", "ACTIVE")
        ));

        var response = service.requestReset(new PasswordResetRequest(EMAIL));

        assertNotNull(response.resetId());
        assertEquals(300, response.expiresInSeconds());
        assertEquals(60, response.cooldownSeconds());
        assertTrue(response.message().contains("Nếu email tồn tại"));

        ArgumentCaptor<PasswordResetEntity> entityCaptor = ArgumentCaptor.forClass(PasswordResetEntity.class);
        verify(repository).insert(entityCaptor.capture());
        PasswordResetEntity inserted = entityCaptor.getValue();
        assertEquals(10L, inserted.userId());
        assertEquals(EMAIL, inserted.email());
        assertEquals("PENDING", inserted.status());
        assertEquals("PASSWORD_RESET_OTP", inserted.purpose());

        ArgumentCaptor<EmailMessage> messageCaptor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender).send(messageCaptor.capture());
        assertEquals(EmailType.PASSWORD_RESET_OTP, messageCaptor.getValue().type());
        assertEquals(EMAIL, messageCaptor.getValue().recipient().email());
    }

    @Test
    @DisplayName("Request reset with non-existent user returns generic message and does NOT send email")
    void testRequestResetNonExistentUser() {
        when(userRepository.findUserSummaryByEmail(EMAIL)).thenReturn(Optional.empty());

        var response = service.requestReset(new PasswordResetRequest(EMAIL));

        assertNotNull(response.resetId());
        assertTrue(response.message().contains("Nếu email tồn tại"));

        verify(repository, never()).insert(any());
        verify(emailSender, never()).send(any());
    }

    @Test
    @DisplayName("Request reset with GOOGLE-only user returns generic message and does NOT send email")
    void testRequestResetGoogleOnlyUser() {
        when(userRepository.findUserSummaryByEmail(EMAIL)).thenReturn(Optional.of(
                new UserRepository.UserSummary(20L, FULL_NAME, EMAIL, "GOOGLE", "ACTIVE")
        ));

        var response = service.requestReset(new PasswordResetRequest(EMAIL));

        assertNotNull(response.resetId());
        assertTrue(response.message().contains("Nếu email tồn tại"));

        verify(repository, never()).insert(any());
        verify(emailSender, never()).send(any());
    }

    @Test
    @DisplayName("Verify OTP with valid code marks VERIFIED and returns resetToken")
    void testVerifyOtpSuccess() {
        String resetId = "reset-123";
        String otp = "123456";
        byte[] hash = OtpCrypto.computeHmac(FIXED_SECRET, resetId, "PASSWORD_RESET_OTP", otp);

        PasswordResetEntity entity = new PasswordResetEntity(
                resetId, 10L, EMAIL, hash, "PASSWORD_RESET_OTP", "PENDING",
                0, 5, 0, 3, null,
                Instant.now(), Instant.now().plusSeconds(300), Instant.now().plusSeconds(60), null
        );

        when(repository.findById(resetId)).thenReturn(Optional.of(entity));
        when(repository.markVerifiedAtomic(eq(resetId), any(byte[].class))).thenReturn(true);

        var response = service.verifyOtp(new PasswordResetVerifyRequest(resetId, otp));

        assertEquals(resetId, response.resetId());
        assertNotNull(response.resetToken());
        assertTrue(response.message().contains("hợp lệ"));
        verify(repository).markVerifiedAtomic(eq(resetId), any(byte[].class));
    }

    @Test
    @DisplayName("Verify OTP with wrong code increments attempt and returns remaining")
    void testVerifyOtpWrongCode() {
        String resetId = "reset-123";
        String validOtp = "123456";
        byte[] hash = OtpCrypto.computeHmac(FIXED_SECRET, resetId, "PASSWORD_RESET_OTP", validOtp);

        PasswordResetEntity entity = new PasswordResetEntity(
                resetId, 10L, EMAIL, hash, "PASSWORD_RESET_OTP", "PENDING",
                0, 5, 0, 3, null,
                Instant.now(), Instant.now().plusSeconds(300), Instant.now().plusSeconds(60), null
        );

        when(repository.findById(resetId)).thenReturn(Optional.of(entity));
        when(repository.recordFailedAttemptAtomic(resetId)).thenReturn(
                new PasswordResetRepository.FailedAttemptResult(true, 1, 5, false)
        );

        var ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyOtp(new PasswordResetVerifyRequest(resetId, "999999"))
        );

        assertTrue(ex.getReason().contains("Bạn còn 4 lần thử"));
        verify(repository).recordFailedAttemptAtomic(resetId);
    }

    @Test
    @DisplayName("Verify OTP when expired throws Bad Request")
    void testVerifyOtpExpired() {
        String resetId = "reset-123";
        PasswordResetEntity entity = new PasswordResetEntity(
                resetId, 10L, EMAIL, new byte[32], "PASSWORD_RESET_OTP", "PENDING",
                0, 5, 0, 3, null,
                Instant.now().minusSeconds(600), Instant.now().minusSeconds(10), Instant.now().minusSeconds(500), null
        );

        when(repository.findById(resetId)).thenReturn(Optional.of(entity));

        var ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyOtp(new PasswordResetVerifyRequest(resetId, "123456"))
        );

        assertTrue(ex.getReason().contains("hết hạn"));
    }

    @Test
    @DisplayName("Confirm reset updates password hash, consumes request, and sends security alert")
    void testConfirmResetSuccess() throws NoSuchAlgorithmException {
        String resetId = "reset-123";
        String resetToken = "valid-token-uuid-123";
        byte[] tokenHash = MessageDigest.getInstance("SHA-256").digest(resetToken.getBytes(StandardCharsets.UTF_8));
        String newPassword = "NewPassword123!";

        PasswordResetEntity entity = new PasswordResetEntity(
                resetId, 10L, EMAIL, new byte[32], "PASSWORD_RESET_OTP", "VERIFIED",
                0, 5, 0, 3, tokenHash,
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(240), Instant.now(), null
        );

        when(repository.findById(resetId)).thenReturn(Optional.of(entity));
        when(repository.consumeAtomic(resetId, tokenHash)).thenReturn(true);
        when(userRepository.updatePasswordHash(eq(10L), anyString())).thenReturn(true);

        var response = service.confirmReset(new PasswordResetConfirmRequest(resetId, resetToken, newPassword));

        assertEquals("SUCCESS", response.status());
        assertTrue(response.message().contains("thành công"));

        verify(userRepository).updatePasswordHash(eq(10L), anyString());
        verify(repository).consumeAtomic(resetId, tokenHash);

        ArgumentCaptor<EmailMessage> alertCaptor = ArgumentCaptor.forClass(EmailMessage.class);
        verify(emailSender).send(alertCaptor.capture());
        assertEquals(EmailType.SECURITY_ALERT, alertCaptor.getValue().type());
    }

    @Test
    @DisplayName("Confirm reset fails if token hash does not match")
    void testConfirmResetWrongToken() throws NoSuchAlgorithmException {
        String resetId = "reset-123";
        String realToken = "real-token-uuid";
        byte[] tokenHash = MessageDigest.getInstance("SHA-256").digest(realToken.getBytes(StandardCharsets.UTF_8));

        PasswordResetEntity entity = new PasswordResetEntity(
                resetId, 10L, EMAIL, new byte[32], "PASSWORD_RESET_OTP", "VERIFIED",
                0, 5, 0, 3, tokenHash,
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(240), Instant.now(), null
        );

        when(repository.findById(resetId)).thenReturn(Optional.of(entity));

        var ex = assertThrows(ResponseStatusException.class, () ->
                service.confirmReset(new PasswordResetConfirmRequest(resetId, "attacker-fake-token", "NewPassword123!"))
        );

        assertTrue(ex.getReason().contains("không hợp lệ hoặc không khớp"));
        verify(userRepository, never()).updatePasswordHash(anyLong(), anyString());
    }

    @Test
    @DisplayName("Confirm reset fails if status is not VERIFIED (e.g. still PENDING)")
    void testConfirmResetStatusNotVerified() {
        String resetId = "reset-123";
        PasswordResetEntity entity = new PasswordResetEntity(
                resetId, 10L, EMAIL, new byte[32], "PASSWORD_RESET_OTP", "PENDING",
                0, 5, 0, 3, null,
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(240), Instant.now(), null
        );

        when(repository.findById(resetId)).thenReturn(Optional.of(entity));

        var ex = assertThrows(ResponseStatusException.class, () ->
                service.confirmReset(new PasswordResetConfirmRequest(resetId, "any-token", "NewPassword123!"))
        );

        assertTrue(ex.getReason().contains("chưa được xác thực"));
        verify(userRepository, never()).updatePasswordHash(anyLong(), anyString());
    }

    @Test
    @DisplayName("Confirm reset throws INTERNAL_SERVER_ERROR and does NOT send email if updatePasswordHash fails")
    void testConfirmResetFailsWhenPasswordUpdateFails() throws NoSuchAlgorithmException {
        String resetId = "reset-123";
        String resetToken = "valid-token-uuid-123";
        byte[] tokenHash = MessageDigest.getInstance("SHA-256").digest(resetToken.getBytes(StandardCharsets.UTF_8));
        String newPassword = "NewPassword123!";

        PasswordResetEntity entity = new PasswordResetEntity(
                resetId, 10L, EMAIL, new byte[32], "PASSWORD_RESET_OTP", "VERIFIED",
                0, 5, 0, 3, tokenHash,
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(240), Instant.now(), null
        );

        when(repository.findById(resetId)).thenReturn(Optional.of(entity));
        when(repository.consumeAtomic(resetId, tokenHash)).thenReturn(true);
        when(userRepository.updatePasswordHash(eq(10L), anyString())).thenReturn(false);

        var ex = assertThrows(ResponseStatusException.class, () ->
                service.confirmReset(new PasswordResetConfirmRequest(resetId, resetToken, newPassword))
        );

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Không thể cập nhật mật khẩu"));
        verify(emailSender, never()).send(any());
    }

    @Test
    @DisplayName("Confirm reset still returns SUCCESS even if security alert email delivery throws exception")
    void testConfirmResetSuccessEvenIfAlertFails() throws NoSuchAlgorithmException {
        String resetId = "reset-123";
        String resetToken = "valid-token-uuid-123";
        byte[] tokenHash = MessageDigest.getInstance("SHA-256").digest(resetToken.getBytes(StandardCharsets.UTF_8));
        String newPassword = "NewPassword123!";

        PasswordResetEntity entity = new PasswordResetEntity(
                resetId, 10L, EMAIL, new byte[32], "PASSWORD_RESET_OTP", "VERIFIED",
                0, 5, 0, 3, tokenHash,
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(240), Instant.now(), null
        );

        when(repository.findById(resetId)).thenReturn(Optional.of(entity));
        when(repository.consumeAtomic(resetId, tokenHash)).thenReturn(true);
        when(userRepository.updatePasswordHash(eq(10L), anyString())).thenReturn(true);
        doThrow(new RuntimeException("SMTP delivery failed")).when(emailSender).send(any());

        var response = service.confirmReset(new PasswordResetConfirmRequest(resetId, resetToken, newPassword));

        assertEquals("SUCCESS", response.status());
        verify(userRepository).updatePasswordHash(eq(10L), anyString());
    }

    @Test
    @DisplayName("Resend OTP expires pending reset when email delivery fails")
    void testResendOtpExpiresPendingWhenEmailFails() {
        String resetId = "reset-123";
        PasswordResetEntity entity = new PasswordResetEntity(
                resetId, 10L, EMAIL, new byte[32], "PASSWORD_RESET_OTP", "PENDING",
                0, 5, 0, 3, null,
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(240), Instant.now().minusSeconds(10), null
        );

        when(repository.findById(resetId)).thenReturn(Optional.of(entity));
        when(repository.updateOtpForResend(eq(resetId), any(byte[].class), any(Instant.class), any(Instant.class)))
                .thenReturn(true);
        doThrow(new RuntimeException("Mail server down")).when(emailSender).send(any());

        var ex = assertThrows(ResponseStatusException.class, () ->
                service.resendOtp(new PasswordResetResendRequest(resetId))
        );

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        verify(repository).expirePendingByEmail(EMAIL);
    }

    @Test
    @DisplayName("Initializing service without PlatformTransactionManager fails-closed")
    void testInitializationWithoutTransactionManagerFails() {
        assertThrows(NullPointerException.class, () ->
                new PasswordResetService(
                        repository,
                        userRepository,
                        emailSender,
                        emailTemplateService,
                        properties,
                        environment,
                        null,
                        mock(ObjectProvider.class),
                        mock(ObjectProvider.class)
                )
        );
    }
}
