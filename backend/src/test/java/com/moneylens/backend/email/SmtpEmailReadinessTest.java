package com.moneylens.backend.email;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.moneylens.backend.auth.dto.*;
import com.moneylens.backend.auth.otp.*;
import com.moneylens.backend.auth.passwordreset.*;
import com.moneylens.backend.user.UserRepository;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import javax.sql.DataSource;
import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Isolated fake-SMTP readiness and security verification for MVP-04B7A.
 * Never opens external network connections and never sends real emails.
 */
class SmtpEmailReadinessTest {

    private static final Pattern OTP_EXTRACT_PATTERN =
            Pattern.compile("(?s).*Mã xác thực \\(OTP\\) của bạn là: ([0-9]{6}).*");

    private static final String TEST_SMTP_USER = "qa-smtp-user-secret-id";
    private static final String TEST_SMTP_PASS = "qa-smtp-pass-987654321!";
    private static final String TEST_FROM_EMAIL = "no-reply@moneylens.local";
    private static final String TEST_RECIPIENT_EMAIL = "qa.recipient.pii@moneylens.local";

    @TempDir
    Path tempDir;

    private EmailTemplateService templateService;
    private ListAppender<ILoggingEvent> logAppender;
    private Logger smtpLogger;

    @BeforeEach
    void setUp() {
        templateService = new EmailTemplateService();
        smtpLogger = (Logger) LoggerFactory.getLogger(SmtpEmailSender.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        smtpLogger.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        if (smtpLogger != null && logAppender != null) {
            smtpLogger.detachAppender(logAppender);
            logAppender.stop();
        }
    }

    // =========================================================================
    // 1. CONFIGURATION VALIDATION & FAIL-CLOSED TESTS
    // =========================================================================

    @Test
    void mainApplicationPropertiesDefaultsToDisabledEmailProvider() throws Exception {
        var props = new Properties();
        try (InputStream is = SmtpEmailReadinessTest.class.getClassLoader()
                .getResourceAsStream("application.properties")) {
            assertNotNull(is);
        }
        Path mainProps = Path.of("src", "main", "resources", "application.properties");
        var prodProps = new Properties();
        try (var reader = java.nio.file.Files.newBufferedReader(mainProps, StandardCharsets.UTF_8)) {
            prodProps.load(reader);
        }
        assertEquals("disabled", prodProps.getProperty("moneylens.email.provider"));
        assertEquals("false", prodProps.getProperty("moneylens.email.qa-enabled"));
        assertTrue(prodProps.getProperty("moneylens.email.smtp.host", "").contains("MONEYLENS_SMTP_HOST"));
        assertTrue(prodProps.getProperty("moneylens.email.smtp.password", "").contains("MONEYLENS_SMTP_PASSWORD"));
    }

    @Test
    void emailConfigWithSmtpRejectsIncompleteOrUnsafeConfig() {
        EmailConfig config = new EmailConfig();

        // Missing host
        MockEnvironment missingHost = baseSmtpEnv();
        missingHost.setProperty("moneylens.email.smtp.host", "");
        assertThrows(IllegalStateException.class, () ->
                config.emailSender("smtp", false, missingHost, emptyDataSourceProvider()));

        // Invalid port
        MockEnvironment badPort = baseSmtpEnv();
        badPort.setProperty("moneylens.email.smtp.port", "70000");
        assertThrows(IllegalStateException.class, () ->
                config.emailSender("smtp", false, badPort, emptyDataSourceProvider()));

        // Missing from-address
        MockEnvironment missingFrom = baseSmtpEnv();
        missingFrom.setProperty("moneylens.email.smtp.from-address", "");
        assertThrows(IllegalStateException.class, () ->
                config.emailSender("smtp", false, missingFrom, emptyDataSourceProvider()));

        // Malformed from-address does not echo bad input
        MockEnvironment badFrom = baseSmtpEnv();
        badFrom.setProperty("moneylens.email.smtp.from-address", "secret-bad-from@invalid");
        IllegalStateException badFromEx = assertThrows(IllegalStateException.class, () ->
                config.emailSender("smtp", false, badFrom, emptyDataSourceProvider()));
        assertFalse(badFromEx.getMessage().contains("secret-bad-from"));

        // auth=true without password
        MockEnvironment missingPass = baseSmtpEnv();
        missingPass.setProperty("moneylens.email.smtp.password", "");
        assertThrows(IllegalStateException.class, () ->
                config.emailSender("smtp", false, missingPass, emptyDataSourceProvider()));

        // Both starttls and ssl enabled
        MockEnvironment bothTls = baseSmtpEnv();
        bothTls.setProperty("moneylens.email.smtp.starttls", "true");
        bothTls.setProperty("moneylens.email.smtp.ssl", "true");
        assertThrows(IllegalStateException.class, () ->
                config.emailSender("smtp", false, bothTls, emptyDataSourceProvider()));

        // Neither starttls nor ssl without allow-insecure-plaintext
        MockEnvironment noTls = baseSmtpEnv();
        noTls.setProperty("moneylens.email.smtp.starttls", "false");
        noTls.setProperty("moneylens.email.smtp.ssl", "false");
        assertThrows(IllegalStateException.class, () ->
                config.emailSender("smtp", false, noTls, emptyDataSourceProvider()));

        // allow-insecure-plaintext=true on non-loopback host is rejected
        MockEnvironment remotePlaintext = baseSmtpEnv();
        remotePlaintext.setProperty("moneylens.email.smtp.host", "smtp.external.invalid");
        remotePlaintext.setProperty("moneylens.email.smtp.starttls", "false");
        remotePlaintext.setProperty("moneylens.email.smtp.ssl", "false");
        remotePlaintext.setProperty("moneylens.email.smtp.allow-insecure-plaintext", "true");
        assertThrows(IllegalStateException.class, () ->
                config.emailSender("smtp", false, remotePlaintext, emptyDataSourceProvider()));

        // Wildcard trust is rejected
        MockEnvironment wildcardTrust = baseSmtpEnv();
        wildcardTrust.setProperty("moneylens.email.smtp.ssl-trust", "*");
        assertThrows(IllegalStateException.class, () ->
                config.emailSender("smtp", false, wildcardTrust, emptyDataSourceProvider()));
    }

    @Test
    void smtpPropertiesToStringMasksCredentialsAndAddress() {
        SmtpEmailProperties props = validSmtpProperties(587);
        String rendered = props.toString();
        assertFalse(rendered.contains(TEST_SMTP_USER));
        assertFalse(rendered.contains(TEST_SMTP_PASS));
        assertFalse(rendered.contains(TEST_FROM_EMAIL));
        assertTrue(rendered.contains("***"));
    }

    // =========================================================================
    // 2. REAL JAKARTA MAIL PROTOCOL DELIVERY OVER FAKE SMTP (STARTTLS + AUTH)
    // =========================================================================

    @Test
    void smtpEmailSenderDeliversRegistrationAndResetOtpsOverStarttlsWithAuth() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            props.setStarttls(true);
            props.setSsl(false);
            props.setCheckServerIdentity(true);

            SmtpEmailSender sender = new SmtpEmailSender(props, tls.clientTrustFactory());

            EmailMessage regMsg = templateService.renderRegistrationOtp(
                    EmailRecipient.of(TEST_RECIPIENT_EMAIL, "Nguyễn Văn A"),
                    "482910",
                    Duration.ofMinutes(5)
            );
            EmailMessage resetMsg = templateService.renderPasswordResetOtp(
                    EmailRecipient.of(TEST_RECIPIENT_EMAIL, "Nguyễn Văn A"),
                    "739104",
                    Duration.ofMinutes(5)
            );

            sender.send(regMsg);
            sender.send(resetMsg);

            assertEquals(2, server.capturedMessages().size());
            assertEquals(TEST_SMTP_USER, server.lastAuthenticatedUser());
            assertEquals(TEST_SMTP_PASS, server.lastAuthenticatedPassword());
            assertTrue(server.wasTlsUpgraded());

            MimeMessage parsedReg = parseMime(server.capturedMessages().get(0).rawBytes());
            assertEquals("[MoneyLens] Mã xác thực đăng ký tài khoản", parsedReg.getSubject());
            assertEquals(TEST_FROM_EMAIL, ((InternetAddress) parsedReg.getFrom()[0]).getAddress());
            assertEquals("MoneyLens", ((InternetAddress) parsedReg.getFrom()[0]).getPersonal());
            assertEquals(TEST_RECIPIENT_EMAIL, ((InternetAddress) parsedReg.getAllRecipients()[0]).getAddress());
            String regBody = parsedReg.getContent().toString();
            assertEquals("482910", extractOtp(regBody));
            assertTrue(regBody.contains("5 phút"));

            MimeMessage parsedReset = parseMime(server.capturedMessages().get(1).rawBytes());
            assertEquals("[MoneyLens] Yêu cầu đặt lại mật khẩu", parsedReset.getSubject());
            assertEquals("739104", extractOtp(parsedReset.getContent().toString()));

            assertNoSecretsInLogs("482910", "739104");
        }
    }

    @Test
    void smtpEmailSenderDeliversRegistrationOtpEndToEndWithRegistrationOtpService() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            SmtpEmailSender sender = new SmtpEmailSender(props, tls.clientTrustFactory());

            PendingRegistrationRepository pendingRepo = mock(PendingRegistrationRepository.class);
            UserRepository userRepo = mock(UserRepository.class);
            when(userRepo.findLocalUserByEmail(TEST_RECIPIENT_EMAIL)).thenReturn(Optional.empty());

            AtomicReference<PendingRegistration> stored = new AtomicReference<>();
            doAnswer(inv -> {
                stored.set(inv.getArgument(0));
                return null;
            }).when(pendingRepo).insert(any());

            OtpProperties otpProps = new OtpProperties(
                    "01234567890123456789012345678901",
                    Duration.ofMinutes(5),
                    5,
                    Duration.ofSeconds(60),
                    3,
                    true
            );
            RegistrationOtpService regService = new RegistrationOtpService(
                    pendingRepo,
                    userRepo,
                    sender,
                    templateService,
                    otpProps,
                    new MockEnvironment()
            );

            OtpRegisterResponse registerResp = regService.requestRegistration(
                    new OtpRegisterRequest("Nguyen Van Test", TEST_RECIPIENT_EMAIL, "StrongPassword123!")
            );

            assertEquals(1, server.capturedMessages().size());
            MimeMessage mime = parseMime(server.capturedMessages().get(0).rawBytes());
            String deliveredOtp = extractOtp(mime.getContent().toString());
            assertNoSecretsInLogs(deliveredOtp);

            when(pendingRepo.findById(registerResp.registrationId())).thenReturn(Optional.of(stored.get()));
            when(pendingRepo.consumeAtomic(registerResp.registrationId())).thenReturn(true);
            when(userRepo.createLocalUser(eq("Nguyen Van Test"), eq(TEST_RECIPIENT_EMAIL), anyString()))
                    .thenReturn(101L);

            OtpVerifyResponse verifyResp = regService.verifyRegistration(
                    new OtpVerifyRequest(registerResp.registrationId(), deliveredOtp)
            );
            assertEquals("VERIFIED", verifyResp.status());
            assertEquals(101L, verifyResp.userId());
        }
    }

    @Test
    void smtpEmailSenderDeliversPasswordResetAndSecurityAlertEndToEnd() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            SmtpEmailSender sender = new SmtpEmailSender(props, tls.clientTrustFactory());

            PasswordResetRepository resetRepo = mock(PasswordResetRepository.class);
            UserRepository userRepo = mock(UserRepository.class);
            PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
            when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

            when(userRepo.findUserSummaryByEmail(TEST_RECIPIENT_EMAIL)).thenReturn(Optional.of(
                    new UserRepository.UserSummary(77L, "Reset User", TEST_RECIPIENT_EMAIL, "LOCAL", "ACTIVE")
            ));

            AtomicReference<PasswordResetEntity> stored = new AtomicReference<>();
            doAnswer(inv -> {
                stored.set(inv.getArgument(0));
                return null;
            }).when(resetRepo).insert(any());

            PasswordResetProperties resetProps = new PasswordResetProperties(
                    "01234567890123456789012345678901",
                    Duration.ofMinutes(5),
                    5,
                    Duration.ofSeconds(60),
                    3
            );

            @SuppressWarnings("unchecked")
            ObjectProvider<com.moneylens.backend.auth.session.SessionRevocationService> revProvider = mock(ObjectProvider.class);
            @SuppressWarnings("unchecked")
            ObjectProvider<com.moneylens.backend.auth.session.SessionMode> modeProvider = mock(ObjectProvider.class);

            PasswordResetService resetService = new PasswordResetService(
                    resetRepo, userRepo, sender, templateService, resetProps, new MockEnvironment(),
                    txManager, revProvider, modeProvider
            );

            var reqResp = resetService.requestReset(new PasswordResetRequest(TEST_RECIPIENT_EMAIL));
            assertEquals(1, server.capturedMessages().size());

            MimeMessage otpMime = parseMime(server.capturedMessages().get(0).rawBytes());
            String deliveredOtp = extractOtp(otpMime.getContent().toString());
            assertNoSecretsInLogs(deliveredOtp);

            when(resetRepo.findById(reqResp.resetId())).thenReturn(Optional.of(stored.get()));
            AtomicReference<byte[]> tokenHashRef = new AtomicReference<>();
            when(resetRepo.markVerifiedAtomic(eq(reqResp.resetId()), any())).thenAnswer(inv -> {
                tokenHashRef.set(inv.getArgument(1));
                return true;
            });

            var verifyResp = resetService.verifyOtp(new PasswordResetVerifyRequest(reqResp.resetId(), deliveredOtp));

            PasswordResetEntity current = stored.get();
            PasswordResetEntity verifiedEntity = new PasswordResetEntity(
                    current.resetId(), current.userId(), current.email(), current.otpHash(),
                    current.purpose(), "VERIFIED", current.attemptCount(), current.maxAttempts(),
                    current.resendCount(), current.maxResends(), tokenHashRef.get(),
                    current.createdAt(), current.expiresAt(), current.cooldownUntil(), null
            );
            when(resetRepo.findById(reqResp.resetId())).thenReturn(Optional.of(verifiedEntity));
            when(resetRepo.consumeAtomic(reqResp.resetId(), tokenHashRef.get())).thenReturn(true);
            when(userRepo.updatePasswordHash(eq(77L), anyString())).thenReturn(true);

            var confirmResp = resetService.confirmReset(new PasswordResetConfirmRequest(
                    reqResp.resetId(), verifyResp.resetToken(), "NewStrongPassword123!"
            ));
            assertEquals("SUCCESS", confirmResp.status());
            assertEquals(2, server.capturedMessages().size());

            MimeMessage alertMime = parseMime(server.capturedMessages().get(1).rawBytes());
            assertTrue(alertMime.getSubject().contains("Cảnh báo bảo mật"));
            assertNoSecretsInLogs(deliveredOtp);
        }
    }

    // =========================================================================
    // 3. FAILURE MODES, SINGLE-ATTEMPT DELIVERY & LEAK PREVENTION
    // =========================================================================

    @Test
    void smtpConnectionFailureThrows503ExpiresPendingAndNeverCreatesUser() throws Exception {
        int unusedPort;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            unusedPort = ss.getLocalPort();
        }

        SmtpEmailProperties props = validSmtpProperties(unusedPort);
        props.setConnectTimeoutMs(1000);
        SmtpEmailSender sender = new SmtpEmailSender(props);

        EmailMessage msg = templateService.renderRegistrationOtp(
                EmailRecipient.of(TEST_RECIPIENT_EMAIL), "135790", Duration.ofMinutes(5));
        EmailDeliveryException ex = assertThrows(EmailDeliveryException.class, () -> sender.send(msg));
        assertTrue(ex.getMessage().contains("CONNECTION_FAILED"));
        assertNull(ex.getCause());
        assertExceptionAndLogsClean(ex, "135790");

        PendingRegistrationRepository pendingRepo = mock(PendingRegistrationRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        when(userRepo.findLocalUserByEmail(TEST_RECIPIENT_EMAIL)).thenReturn(Optional.empty());
        RegistrationOtpService regService = new RegistrationOtpService(
                pendingRepo, userRepo, sender, templateService,
                new OtpProperties("01234567890123456789012345678901", Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3, true),
                new MockEnvironment()
        );

        ResponseStatusException httpEx = assertThrows(ResponseStatusException.class, () ->
                regService.requestRegistration(new OtpRegisterRequest("User", TEST_RECIPIENT_EMAIL, "StrongPassword123!")));
        assertEquals(503, httpEx.getStatusCode().value());
        verify(pendingRepo, times(2)).expirePendingByEmail(TEST_RECIPIENT_EMAIL);
        verify(userRepo, never()).createLocalUser(any(), any(), any());
    }

    @Test
    void smtpAuthenticationFailureThrowsAuthFailedWithoutLeakingCredentials() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.AUTH_FAIL, tls.serverContext())) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            SmtpEmailSender sender = new SmtpEmailSender(props, tls.clientTrustFactory());

            EmailMessage msg = templateService.renderPasswordResetOtp(
                    EmailRecipient.of(TEST_RECIPIENT_EMAIL), "246810", Duration.ofMinutes(5));
            EmailDeliveryException ex = assertThrows(EmailDeliveryException.class, () -> sender.send(msg));

            assertTrue(ex.getMessage().contains("AUTHENTICATION_FAILED"));
            assertNull(ex.getCause());
            assertExceptionAndLogsClean(ex, "246810");
            assertEquals(0, server.capturedMessages().size());
        }
    }

    @Test
    void smtpTlsFailureWhenStarttlsRejectedOrUntrustedCertificate() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();

        // Case A: Server refuses STARTTLS (454) while starttls=true (required)
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.STARTTLS_REJECTED, tls.serverContext())) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            SmtpEmailSender sender = new SmtpEmailSender(props, tls.clientTrustFactory());

            EmailMessage msg = templateService.renderRegistrationOtp(
                    EmailRecipient.of(TEST_RECIPIENT_EMAIL), "555666", Duration.ofMinutes(5));
            EmailDeliveryException ex = assertThrows(EmailDeliveryException.class, () -> sender.send(msg));

            assertTrue(ex.getMessage().contains("TLS_FAILED"));
            assertNull(ex.getCause());
            assertExceptionAndLogsClean(ex, "555666");
        }

        // Case B: Server presents self-signed certificate not trusted by default TrustManager
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            SmtpEmailSender defaultTrustSender = new SmtpEmailSender(props);

            EmailMessage msg = templateService.renderRegistrationOtp(
                    EmailRecipient.of(TEST_RECIPIENT_EMAIL), "777888", Duration.ofMinutes(5));
            EmailDeliveryException ex = assertThrows(EmailDeliveryException.class, () -> defaultTrustSender.send(msg));

            assertTrue(ex.getMessage().contains("TLS_FAILED"));
            assertNull(ex.getCause());
            assertExceptionAndLogsClean(ex, "777888");
        }
    }

    @Test
    void smtpTransientServerErrorIsNotRetriedAutomaticallyAndExpiresPendingReset() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.DATA_TEMP_FAIL, tls.serverContext())) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            SmtpEmailSender sender = new SmtpEmailSender(props, tls.clientTrustFactory());

            PasswordResetRepository resetRepo = mock(PasswordResetRepository.class);
            UserRepository userRepo = mock(UserRepository.class);
            PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
            when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
            when(userRepo.findUserSummaryByEmail(TEST_RECIPIENT_EMAIL)).thenReturn(Optional.of(
                    new UserRepository.UserSummary(77L, "Reset User", TEST_RECIPIENT_EMAIL, "LOCAL", "ACTIVE")
            ));

            @SuppressWarnings("unchecked")
            ObjectProvider<com.moneylens.backend.auth.session.SessionRevocationService> revProvider = mock(ObjectProvider.class);
            @SuppressWarnings("unchecked")
            ObjectProvider<com.moneylens.backend.auth.session.SessionMode> modeProvider = mock(ObjectProvider.class);

            PasswordResetService resetService = new PasswordResetService(
                    resetRepo, userRepo, sender, templateService,
                    new PasswordResetProperties("01234567890123456789012345678901", Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3),
                    new MockEnvironment(), txManager, revProvider, modeProvider
            );

            ResponseStatusException httpEx = assertThrows(ResponseStatusException.class, () ->
                    resetService.requestReset(new PasswordResetRequest(TEST_RECIPIENT_EMAIL)));
            assertEquals(503, httpEx.getStatusCode().value());
            assertEquals(1, server.connectionAttempts(), "Must never retry SMTP delivery automatically");
            verify(resetRepo, times(2)).expirePendingByEmail(TEST_RECIPIENT_EMAIL);
        }
    }

    @Test
    void smtpReadTimeoutFailsWithTimeoutCategory() throws Exception {
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.HANG_BANNER, null)) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            props.setStarttls(false);
            props.setSsl(false);
            props.setAllowInsecurePlaintext(true);
            props.setConnectTimeoutMs(1000);
            props.setReadTimeoutMs(300);
            props.setWriteTimeoutMs(1000);

            SmtpEmailSender sender = new SmtpEmailSender(props);
            EmailMessage msg = templateService.renderRegistrationOtp(
                    EmailRecipient.of(TEST_RECIPIENT_EMAIL), "901234", Duration.ofMinutes(5));
            EmailDeliveryException ex = assertThrows(EmailDeliveryException.class, () -> sender.send(msg));

            assertTrue(ex.getMessage().contains("TIMEOUT"));
            assertExceptionAndLogsClean(ex, "901234");
        }
    }

    @Test
    void disabledProviderBlocksRegistrationAndPasswordResetWith503AndExpiresPending() {
        EmailConfig config = new EmailConfig();
        EmailSender disabledSender = config.emailSender("disabled", false, new MockEnvironment(), emptyDataSourceProvider());
        assertInstanceOf(DisabledEmailSender.class, disabledSender);

        PendingRegistrationRepository pendingRepo = mock(PendingRegistrationRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        when(userRepo.findLocalUserByEmail(TEST_RECIPIENT_EMAIL)).thenReturn(Optional.empty());

        RegistrationOtpService regService = new RegistrationOtpService(
                pendingRepo, userRepo, disabledSender, templateService,
                new OtpProperties("01234567890123456789012345678901", Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3, true),
                new MockEnvironment()
        );
        ResponseStatusException regEx = assertThrows(ResponseStatusException.class, () ->
                regService.requestRegistration(new OtpRegisterRequest("User", TEST_RECIPIENT_EMAIL, "StrongPassword123!")));
        assertEquals(503, regEx.getStatusCode().value());
        verify(pendingRepo, times(2)).expirePendingByEmail(TEST_RECIPIENT_EMAIL);

        PasswordResetRepository resetRepo = mock(PasswordResetRepository.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(userRepo.findUserSummaryByEmail(TEST_RECIPIENT_EMAIL)).thenReturn(Optional.of(
                new UserRepository.UserSummary(77L, "Reset User", TEST_RECIPIENT_EMAIL, "LOCAL", "ACTIVE")
        ));
        @SuppressWarnings("unchecked")
        ObjectProvider<com.moneylens.backend.auth.session.SessionRevocationService> revProvider = mock(ObjectProvider.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<com.moneylens.backend.auth.session.SessionMode> modeProvider = mock(ObjectProvider.class);

        PasswordResetService resetService = new PasswordResetService(
                resetRepo, userRepo, disabledSender, templateService,
                new PasswordResetProperties("01234567890123456789012345678901", Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3),
                new MockEnvironment(), txManager, revProvider, modeProvider
        );
        ResponseStatusException resetEx = assertThrows(ResponseStatusException.class, () ->
                resetService.requestReset(new PasswordResetRequest(TEST_RECIPIENT_EMAIL)));
        assertEquals(503, resetEx.getStatusCode().value());
        verify(resetRepo, times(2)).expirePendingByEmail(TEST_RECIPIENT_EMAIL);
    }

    @Test
    void smtpImplicitSslDeliveryWorksWithAuth() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.IMPLICIT_SSL, tls.serverContext())) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            props.setStarttls(false);
            props.setSsl(true);
            props.setCheckServerIdentity(true);

            SmtpEmailSender sender = new SmtpEmailSender(props, tls.clientTrustFactory());
            EmailMessage msg = templateService.renderRegistrationOtp(
                    EmailRecipient.of(TEST_RECIPIENT_EMAIL, "SSL User"), "314159", Duration.ofMinutes(5));
            sender.send(msg);

            assertEquals(1, server.capturedMessages().size());
            MimeMessage parsed = parseMime(server.capturedMessages().get(0).rawBytes());
            assertEquals("314159", extractOtp(parsed.getContent().toString()));
            assertNoSecretsInLogs("314159");
        }
    }

    @Test
    void antiEnumerationDoesNotSendSmtpForDuplicateOrGoogleUser() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer server = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            server.start();

            SmtpEmailProperties props = validSmtpProperties(server.port());
            SmtpEmailSender sender = new SmtpEmailSender(props, tls.clientTrustFactory());

            PendingRegistrationRepository pendingRepo = mock(PendingRegistrationRepository.class);
            UserRepository userRepo = mock(UserRepository.class);
            when(userRepo.findLocalUserByEmail(TEST_RECIPIENT_EMAIL)).thenReturn(Optional.of(
                    new UserRepository.LocalUser(1L, "Existing", TEST_RECIPIENT_EMAIL, "hash", "ACTIVE")
            ));

            RegistrationOtpService regService = new RegistrationOtpService(
                    pendingRepo, userRepo, sender, templateService,
                    new OtpProperties("01234567890123456789012345678901", Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3, true),
                    new MockEnvironment()
            );
            regService.requestRegistration(new OtpRegisterRequest("Existing", TEST_RECIPIENT_EMAIL, "StrongPassword123!"));

            PasswordResetRepository resetRepo = mock(PasswordResetRepository.class);
            PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
            when(userRepo.findUserSummaryByEmail("google.user@moneylens.local")).thenReturn(Optional.of(
                    new UserRepository.UserSummary(2L, "Google User", "google.user@moneylens.local", "GOOGLE", "ACTIVE")
            ));
            @SuppressWarnings("unchecked")
            ObjectProvider<com.moneylens.backend.auth.session.SessionRevocationService> revProvider = mock(ObjectProvider.class);
            @SuppressWarnings("unchecked")
            ObjectProvider<com.moneylens.backend.auth.session.SessionMode> modeProvider = mock(ObjectProvider.class);

            PasswordResetService resetService = new PasswordResetService(
                    resetRepo, userRepo, sender, templateService,
                    new PasswordResetProperties("01234567890123456789012345678901", Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3),
                    new MockEnvironment(), txManager, revProvider, modeProvider
            );
            resetService.requestReset(new PasswordResetRequest("google.user@moneylens.local"));

            assertEquals(0, server.connectionAttempts());
            assertEquals(0, server.capturedMessages().size());
        }
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    private static MockEnvironment baseSmtpEnv() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.provider", "smtp");
        env.setProperty("moneylens.email.smtp.host", "127.0.0.1");
        env.setProperty("moneylens.email.smtp.port", "587");
        env.setProperty("moneylens.email.smtp.username", TEST_SMTP_USER);
        env.setProperty("moneylens.email.smtp.password", TEST_SMTP_PASS);
        env.setProperty("moneylens.email.smtp.from-address", TEST_FROM_EMAIL);
        env.setProperty("moneylens.email.smtp.from-name", "MoneyLens");
        env.setProperty("moneylens.email.smtp.auth", "true");
        env.setProperty("moneylens.email.smtp.starttls", "true");
        env.setProperty("moneylens.email.smtp.ssl", "false");
        return env;
    }

    private static SmtpEmailProperties validSmtpProperties(int port) {
        SmtpEmailProperties props = new SmtpEmailProperties();
        props.setHost("127.0.0.1");
        props.setPort(port);
        props.setUsername(TEST_SMTP_USER);
        props.setPassword(TEST_SMTP_PASS);
        props.setFromAddress(TEST_FROM_EMAIL);
        props.setFromName("MoneyLens");
        props.setAuth(true);
        props.setStarttls(true);
        props.setSsl(false);
        props.setCheckServerIdentity(true);
        props.setConnectTimeoutMs(3000);
        props.setReadTimeoutMs(3000);
        props.setWriteTimeoutMs(3000);
        return props;
    }

    private static ObjectProvider<DataSource> emptyDataSourceProvider() {
        return new ObjectProvider<>() {
            @Override public DataSource getObject(Object... args) { return null; }
            @Override public DataSource getIfAvailable() { return null; }
            @Override public DataSource getIfUnique() { return null; }
            @Override public DataSource getObject() { return null; }
        };
    }

    private static MimeMessage parseMime(byte[] rawBytes) throws Exception {
        Session session = Session.getInstance(new Properties());
        return new MimeMessage(session, new ByteArrayInputStream(rawBytes));
    }

    private static String extractOtp(String body) {
        Matcher m = OTP_EXTRACT_PATTERN.matcher(body);
        assertTrue(m.matches(), "Expected 6-digit OTP in email body");
        return m.group(1);
    }

    private void assertExceptionAndLogsClean(EmailDeliveryException ex, String otpCode) {
        String exMsg = ex.getMessage() != null ? ex.getMessage() : "";
        assertFalse(exMsg.contains(otpCode), "Exception message must not contain OTP");
        assertFalse(exMsg.contains(TEST_SMTP_PASS), "Exception message must not contain SMTP password");
        assertFalse(exMsg.contains(TEST_SMTP_USER), "Exception message must not contain SMTP username");
        assertFalse(exMsg.contains(TEST_RECIPIENT_EMAIL), "Exception message must not contain recipient email");
        assertNoSecretsInLogs(otpCode);
    }

    private void assertNoSecretsInLogs(String... otpCodes) {
        for (ILoggingEvent event : logAppender.list) {
            String msg = event.getFormattedMessage();
            assertFalse(msg.contains(TEST_SMTP_PASS), "Logs must not contain SMTP password");
            assertFalse(msg.contains(TEST_SMTP_USER), "Logs must not contain SMTP username");
            assertFalse(msg.contains(TEST_RECIPIENT_EMAIL), "Logs must not contain recipient email PII");
            for (String otp : otpCodes) {
                assertFalse(msg.contains(otp), "Logs must not contain plaintext OTP");
            }
        }
    }

    private TlsMaterial createLoopbackTlsMaterial() throws Exception {
        Path p12Path = tempDir.resolve("fake-smtp-loopback.p12");
        char[] storePass = "test-keystore-pass".toCharArray();
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();

        Process process = new ProcessBuilder(
                keytool,
                "-genkeypair",
                "-alias", "fakesmtp",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-validity", "1",
                "-storetype", "PKCS12",
                "-keystore", p12Path.toString(),
                "-storepass", new String(storePass),
                "-keypass", new String(storePass),
                "-dname", "CN=127.0.0.1,OU=QA,O=MoneyLens,C=VN",
                "-ext", "SAN=IP:127.0.0.1,DNS:localhost"
        ).redirectErrorStream(true).start();

        String toolOut = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = process.waitFor();
        assertEquals(0, exit, "keytool failed: " + toolOut);

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream is = java.nio.file.Files.newInputStream(p12Path)) {
            ks.load(is, storePass);
        }

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, storePass);

        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);

        SSLContext serverCtx = SSLContext.getInstance("TLS");
        serverCtx.init(kmf.getKeyManagers(), null, null);

        SSLContext clientCtx = SSLContext.getInstance("TLS");
        clientCtx.init(null, tmf.getTrustManagers(), null);

        return new TlsMaterial(serverCtx, clientCtx.getSocketFactory());
    }

    private record TlsMaterial(SSLContext serverContext, SSLSocketFactory clientTrustFactory) {}

    private enum FakeSmtpMode {
        STARTTLS_AUTH,
        IMPLICIT_SSL,
        AUTH_FAIL,
        STARTTLS_REJECTED,
        DATA_TEMP_FAIL,
        HANG_BANNER
    }

    private record CapturedSmtpMessage(String mailFrom, List<String> rcptTo, byte[] rawBytes) {}

    /**
     * Minimal loopback-only in-process SMTP server supporting STARTTLS, implicit SSL, AUTH PLAIN/LOGIN, and failure injection.
     */
    private static final class FakeSmtpServer implements Closeable {
        private final FakeSmtpMode mode;
        private final SSLContext sslContext;
        private final ServerSocket serverSocket;
        private final ExecutorService executor = Executors.newCachedThreadPool();
        private final List<CapturedSmtpMessage> captured = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger connections = new AtomicInteger();
        private volatile boolean running = true;
        private volatile boolean tlsUpgraded = false;
        private volatile String lastAuthUser;
        private volatile String lastAuthPass;

        FakeSmtpServer(FakeSmtpMode mode, SSLContext sslContext) throws IOException {
            this.mode = mode;
            this.sslContext = sslContext;
            if (mode == FakeSmtpMode.IMPLICIT_SSL && sslContext != null) {
                this.serverSocket = sslContext.getServerSocketFactory()
                        .createServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            } else {
                this.serverSocket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            }
        }

        void start() {
            executor.submit(() -> {
                while (running) {
                    try {
                        Socket client = serverSocket.accept();
                        connections.incrementAndGet();
                        executor.submit(() -> handleClient(client));
                    } catch (IOException ignored) {
                        if (!running) break;
                    }
                }
            });
        }

        int port() { return serverSocket.getLocalPort(); }
        List<CapturedSmtpMessage> capturedMessages() { return List.copyOf(captured); }
        int connectionAttempts() { return connections.get(); }
        boolean wasTlsUpgraded() { return tlsUpgraded; }
        String lastAuthenticatedUser() { return lastAuthUser; }
        String lastAuthenticatedPassword() { return lastAuthPass; }

        private void handleClient(Socket rawSocket) {
            Socket socket = rawSocket;
            try {
                if (mode == FakeSmtpMode.HANG_BANNER) {
                    Thread.sleep(2000);
                    return;
                }

                BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
                OutputStream out = socket.getOutputStream();
                writeLine(out, "220 127.0.0.1 MoneyLens FakeSMTP Ready");

                boolean tlsActive = (mode == FakeSmtpMode.IMPLICIT_SSL);
                boolean authenticated = false;
                String mailFrom = null;
                List<String> rcptList = new ArrayList<>();

                String line;
                while ((line = readLine(in)) != null) {
                    String upper = line.toUpperCase(Locale.ROOT);
                    if (upper.startsWith("EHLO ") || upper.startsWith("HELO ")) {
                        writeLine(out, "250-127.0.0.1 Hello");
                        if (!tlsActive && sslContext != null) {
                            writeLine(out, "250-STARTTLS");
                        }
                        if (tlsActive) {
                            writeLine(out, "250-AUTH PLAIN LOGIN");
                        }
                        writeLine(out, "250 SIZE 10485760");
                    } else if (upper.equals("STARTTLS")) {
                        if (mode == FakeSmtpMode.STARTTLS_REJECTED || sslContext == null) {
                            writeLine(out, "454 4.7.0 TLS not available");
                            continue;
                        }
                        writeLine(out, "220 2.0.0 Ready to start TLS");
                        SSLSocket sslSocket = (SSLSocket) sslContext.getSocketFactory()
                                .createSocket(socket, "127.0.0.1", socket.getPort(), true);
                        sslSocket.setUseClientMode(false);
                        sslSocket.startHandshake();
                        socket = sslSocket;
                        in = new BufferedInputStream(socket.getInputStream());
                        out = socket.getOutputStream();
                        tlsActive = true;
                        tlsUpgraded = true;
                    } else if (upper.startsWith("AUTH PLAIN")) {
                        String b64 = line.length() > 10 ? line.substring(10).trim() : "";
                        if (b64.isEmpty()) {
                            writeLine(out, "334 ");
                            b64 = readLine(in);
                        }
                        byte[] decoded = Base64.getDecoder().decode(b64.trim());
                        String[] parts = new String(decoded, StandardCharsets.UTF_8).split("\u0000", -1);
                        lastAuthUser = parts.length >= 2 ? parts[1] : "";
                        lastAuthPass = parts.length >= 3 ? parts[2] : "";
                        if (mode == FakeSmtpMode.AUTH_FAIL) {
                            writeLine(out, "535 5.7.8 Authentication credentials invalid");
                        } else {
                            authenticated = true;
                            writeLine(out, "235 2.7.0 Authentication successful");
                        }
                    } else if (upper.equals("AUTH LOGIN")) {
                        writeLine(out, "334 VXNlcm5hbWU6");
                        lastAuthUser = new String(Base64.getDecoder().decode(readLine(in).trim()), StandardCharsets.UTF_8);
                        writeLine(out, "334 UGFzc3dvcmQ6");
                        lastAuthPass = new String(Base64.getDecoder().decode(readLine(in).trim()), StandardCharsets.UTF_8);
                        if (mode == FakeSmtpMode.AUTH_FAIL) {
                            writeLine(out, "535 5.7.8 Authentication credentials invalid");
                        } else {
                            authenticated = true;
                            writeLine(out, "235 2.7.0 Authentication successful");
                        }
                    } else if (upper.startsWith("MAIL FROM:")) {
                        if (!authenticated) {
                            writeLine(out, "530 5.7.0 Authentication required");
                        } else {
                            mailFrom = line.substring(10).trim();
                            writeLine(out, "250 2.1.0 OK");
                        }
                    } else if (upper.startsWith("RCPT TO:")) {
                        rcptList.add(line.substring(8).trim());
                        writeLine(out, "250 2.1.5 OK");
                    } else if (upper.equals("DATA")) {
                        writeLine(out, "354 End data with <CR><LF>.<CR><LF>");
                        ByteArrayOutputStream rawMsg = new ByteArrayOutputStream();
                        String dataLine;
                        while ((dataLine = readLine(in)) != null) {
                            if (".".equals(dataLine)) {
                                break;
                            }
                            if (dataLine.startsWith("..")) {
                                dataLine = dataLine.substring(1);
                            }
                            rawMsg.write(dataLine.getBytes(StandardCharsets.ISO_8859_1));
                            rawMsg.write('\r');
                            rawMsg.write('\n');
                        }
                        if (mode == FakeSmtpMode.DATA_TEMP_FAIL) {
                            writeLine(out, "451 4.3.0 Temporary local problem");
                        } else {
                            captured.add(new CapturedSmtpMessage(mailFrom, List.copyOf(rcptList), rawMsg.toByteArray()));
                            mailFrom = null;
                            rcptList.clear();
                            writeLine(out, "250 2.0.0 OK queued");
                        }
                    } else if (upper.equals("QUIT")) {
                        writeLine(out, "221 2.0.0 Bye");
                        break;
                    } else if (upper.equals("RSET")) {
                        mailFrom = null;
                        rcptList.clear();
                        writeLine(out, "250 2.0.0 OK");
                    } else {
                        writeLine(out, "502 5.5.1 Command not implemented");
                    }
                }
            } catch (Exception ignored) {
            } finally {
                try { socket.close(); } catch (IOException ignored) {}
            }
        }

        private static void writeLine(OutputStream out, String line) throws IOException {
            out.write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int prev = -1;
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\n') {
                    byte[] bytes = buf.toByteArray();
                    int len = bytes.length;
                    if (prev == '\r' && len > 0) {
                        len--;
                    }
                    return new String(bytes, 0, len, StandardCharsets.ISO_8859_1);
                }
                buf.write(b);
                prev = b;
            }
            return buf.size() == 0 ? null : buf.toString(StandardCharsets.ISO_8859_1);
        }

        @Override
        public void close() throws IOException {
            running = false;
            serverSocket.close();
            executor.shutdownNow();
        }
    }
}
