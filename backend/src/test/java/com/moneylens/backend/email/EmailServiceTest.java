package com.moneylens.backend.email;

import com.moneylens.backend.email.qa.InMemoryEmailSender;
import com.moneylens.backend.email.qa.QaEmailGuard;
import com.moneylens.backend.qa.NoDatabaseDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmailServiceTest {

    private EmailTemplateService templateService;
    private InMemoryEmailSender qaSender;

    @BeforeEach
    void setUp() {
        System.clearProperty("spring.profiles.active");
        templateService = new EmailTemplateService();

        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");
        env.setProperty("spring.datasource.url", "jdbc:moneylens-qa-disabled:");

        var token = QaEmailGuard.authorize(env, new NoDatabaseDataSource());
        qaSender = new InMemoryEmailSender(token);
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(QaEmailGuard.QA_PROPERTY);
        System.clearProperty("spring.profiles.active");
        System.clearProperty("spring.datasource.url");
        if (qaSender != null) {
            qaSender.clear();
        }
    }

    private static ObjectProvider<DataSource> providerOf(DataSource ds) {
        return new ObjectProvider<>() {
            @Override public DataSource getObject(Object... args) { return ds; }
            @Override public DataSource getIfAvailable() { return ds; }
            @Override public DataSource getIfUnique() { return ds; }
            @Override public DataSource getObject() { return ds; }
        };
    }

    // =========================================================================
    // 1. REGISTRATION OTP TEMPLATE TESTS
    // =========================================================================

    @Test
    void registrationOtpTemplateRendersCorrectly() {
        EmailRecipient recipient = EmailRecipient.of("user@example.com", "Nguyen Van A");
        Duration ttl = Duration.ofMinutes(10);
        String otp = "123456";

        EmailMessage message = templateService.renderRegistrationOtp(recipient, otp, ttl);

        assertNotNull(message);
        assertEquals(EmailType.REGISTRATION_OTP, message.type());
        assertEquals(recipient, message.recipient());
        assertTrue(message.subject().contains("đăng ký tài khoản"));
        assertTrue(message.textBody().contains("Nguyen Van A"));
        assertTrue(message.textBody().contains("123456"));
        assertTrue(message.textBody().contains("10 phút"));
        assertTrue(message.textBody().contains("Tuyệt đối không chia sẻ"));
    }

    @Test
    void registrationOtpTemplateSupportsAnonymousRecipient() {
        EmailRecipient recipient = EmailRecipient.of("user@example.com");
        EmailMessage message = templateService.renderRegistrationOtp(recipient, "654321", Duration.ofMinutes(5));

        assertTrue(message.textBody().contains("Xin chào bạn,"));
        assertTrue(message.textBody().contains("654321"));
        assertTrue(message.textBody().contains("5 phút"));
    }

    @Test
    void registrationOtpTemplateRejectsInvalidOtpCodes() {
        EmailRecipient recipient = EmailRecipient.of("user@example.com");
        Duration ttl = Duration.ofMinutes(10);

        // Less than 6 digits
        assertThrows(IllegalArgumentException.class, () ->
                templateService.renderRegistrationOtp(recipient, "12345", ttl));
        // More than 6 digits
        assertThrows(IllegalArgumentException.class, () ->
                templateService.renderRegistrationOtp(recipient, "1234567", ttl));
        // Non-digits
        assertThrows(IllegalArgumentException.class, () ->
                templateService.renderRegistrationOtp(recipient, "abcdef", ttl));
        // Null
        assertThrows(NullPointerException.class, () ->
                templateService.renderRegistrationOtp(recipient, null, ttl));
    }

    @Test
    void registrationOtpTemplateRejectsNegativeOrZeroTtl() {
        EmailRecipient recipient = EmailRecipient.of("user@example.com");

        assertThrows(IllegalArgumentException.class, () ->
                templateService.renderRegistrationOtp(recipient, "123456", Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () ->
                templateService.renderRegistrationOtp(recipient, "123456", Duration.ofMinutes(-1)));
    }

    // =========================================================================
    // 2. PASSWORD RESET OTP TEMPLATE TESTS
    // =========================================================================

    @Test
    void passwordResetOtpTemplateRendersCorrectly() {
        EmailRecipient recipient = EmailRecipient.of("reset@example.com", "Tran Van B");
        Duration ttl = Duration.ofMinutes(15);
        String otp = "987654";

        EmailMessage message = templateService.renderPasswordResetOtp(recipient, otp, ttl);

        assertNotNull(message);
        assertEquals(EmailType.PASSWORD_RESET_OTP, message.type());
        assertEquals(recipient, message.recipient());
        assertTrue(message.subject().contains("Yêu cầu đặt lại mật khẩu"));
        assertTrue(message.textBody().contains("Tran Van B"));
        assertTrue(message.textBody().contains("987654"));
        assertTrue(message.textBody().contains("15 phút"));
        assertTrue(message.textBody().contains("Không chia sẻ mã này với bất kỳ ai"));
    }

    // =========================================================================
    // 3. SECURITY ALERT TEMPLATE TESTS
    // =========================================================================

    @Test
    void securityAlertTemplateRendersCorrectly() {
        EmailRecipient recipient = EmailRecipient.of("security@example.com", "Le Thi C");
        String title = "Đăng nhập từ thiết bị lạ";
        String detail = "IP: 192.168.1.100, Thiết bị: Pixel 8 Pro tại TP.HCM";

        EmailMessage message = templateService.renderSecurityAlert(recipient, title, detail);

        assertNotNull(message);
        assertEquals(EmailType.SECURITY_ALERT, message.type());
        assertTrue(message.subject().contains("Đăng nhập từ thiết bị lạ"));
        assertTrue(message.textBody().contains("Le Thi C"));
        assertTrue(message.textBody().contains(detail));
    }

    @Test
    void securityAlertTemplateRejectsBlankFields() {
        EmailRecipient recipient = EmailRecipient.of("security@example.com");

        assertThrows(IllegalArgumentException.class, () ->
                templateService.renderSecurityAlert(recipient, "", "detail"));
        assertThrows(IllegalArgumentException.class, () ->
                templateService.renderSecurityAlert(recipient, "title", "   "));
    }

    // =========================================================================
    // 4. QA INBOX IN-MEMORY RETENTION & THREAD-SAFETY TESTS
    // =========================================================================

    @Test
    void qaInboxRetainsMessagesInMemoryAndSupportsQueries() {
        EmailRecipient r1 = EmailRecipient.of("user1@example.com");
        EmailRecipient r2 = EmailRecipient.of("user2@example.com");

        EmailMessage m1 = templateService.renderRegistrationOtp(r1, "111111", Duration.ofMinutes(5));
        EmailMessage m2 = templateService.renderPasswordResetOtp(r1, "222222", Duration.ofMinutes(5));
        EmailMessage m3 = templateService.renderRegistrationOtp(r2, "333333", Duration.ofMinutes(5));

        qaSender.send(m1);
        qaSender.send(m2);
        qaSender.send(m3);

        assertEquals(3, qaSender.count());
        assertEquals(2, qaSender.getMessagesFor("user1@example.com").size());
        assertEquals(1, qaSender.getMessagesFor("user2@example.com").size());
        assertEquals(0, qaSender.getMessagesFor("unknown@example.com").size());

        var latestR1Reset = qaSender.findLatestFor("user1@example.com", EmailType.PASSWORD_RESET_OTP);
        assertTrue(latestR1Reset.isPresent());
        assertTrue(latestR1Reset.get().textBody().contains("222222"));

        qaSender.clear();
        assertEquals(0, qaSender.count());
        assertTrue(qaSender.getMessages().isEmpty());
    }

    @Test
    void qaInboxIsThreadSafeUnderConcurrentDelivery() throws Exception {
        int threadCount = 10;
        int messagesPerThread = 20;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);

        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            executor.submit(() -> {
                try {
                    for (int j = 0; j < messagesPerThread; j++) {
                        EmailRecipient recipient = EmailRecipient.of("thread" + threadId + "@example.com");
                        EmailMessage msg = templateService.renderRegistrationOtp(
                                recipient, "123456", Duration.ofMinutes(5));
                        qaSender.send(msg);
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        executor.shutdown();

        assertEquals(threadCount * messagesPerThread, qaSender.count());
    }

    // =========================================================================
    // 5. NO NETWORK DELIVERY IN QA
    // =========================================================================

    @Test
    void qaSenderDoesNotOpenNetworkConnections() {
        EmailRecipient recipient = EmailRecipient.of("offline@example.com");
        EmailMessage message = templateService.renderRegistrationOtp(recipient, "999888", Duration.ofMinutes(10));

        assertDoesNotThrow(() -> qaSender.send(message));
        assertEquals(1, qaSender.count());
    }

    // =========================================================================
    // 6. SECRET PROTECTION & LEAK PREVENTION IN MESSAGES
    // =========================================================================

    @Test
    void emailMessageRejectsSensitiveTokenKeywords() {
        EmailRecipient recipient = EmailRecipient.of("leak@example.com");

        // Cannot sneak in a Bearer token
        assertThrows(IllegalArgumentException.class, () ->
                EmailMessage.of(recipient, EmailType.SECURITY_ALERT, "Alert", "Bearer eyJhbGci..."));

        // Cannot sneak in password_hash
        assertThrows(IllegalArgumentException.class, () ->
                EmailMessage.of(recipient, EmailType.SECURITY_ALERT, "Alert", "Your password_hash is $2a$12..."));

        // Cannot sneak in refresh_token
        assertThrows(IllegalArgumentException.class, () ->
                EmailMessage.of(recipient, EmailType.SECURITY_ALERT, "Alert", "Token: refresh_token_secret"));
    }

    // =========================================================================
    // 7. QA MOCK GUARD: CONSTRUCTOR BYPASS ELIMINATION
    // =========================================================================

    @Test
    void inMemoryEmailSenderHasNoPublicConstructorBypass() {
        var constructors = InMemoryEmailSender.class.getConstructors();
        assertEquals(1, constructors.length, "Must only have exactly 1 public constructor");
        assertEquals(QaEmailGuard.QaAuthorizationToken.class, constructors[0].getParameterTypes()[0],
                "The only constructor must require QaAuthorizationToken");
        assertThrows(NullPointerException.class, () -> new InMemoryEmailSender(null));
    }

    // =========================================================================
    // 8. QA MOCK GUARD: REAL ISOLATION EVIDENCE & DATASOURCE VERIFICATION
    // =========================================================================

    @Test
    void appNameContainingQaWithUnsafeDatasourceMustBeRejected() {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");
        env.setProperty("spring.application.name", "moneylens-backend-qa");
        env.setProperty("spring.datasource.url", "jdbc:mariadb://127.0.0.1:3306/moneylens_test");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                config.emailSender("qa-in-memory", true, env, providerOf(null)));
        assertTrue(ex.getMessage().contains("port 3306"));
    }

    @Test
    void isolatedFlagWithUnknownOrNullDatasourceMustBeRejected() {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");
        env.setProperty("moneylens.qa.isolated", "true");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                config.emailSender("qa-in-memory", true, env, providerOf(null)));
        assertTrue(ex.getMessage().contains("requires a verified isolated QA datasource"));
    }

    @Test
    void datasourceSpoofingNoDatabaseDataSourceMustBeRejected() {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");

        // A mock DataSource that does not throw the authentic NoDatabaseDataSource exception
        DataSource spoofed = mock(DataSource.class);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                config.emailSender("qa-in-memory", true, env, providerOf(spoofed)));
        assertTrue(ex.getMessage().contains("failing closed")
                || ex.getMessage().contains("requires a verified isolated QA datasource"));
    }

    @Test
    void datasourceWithUndeterminedDestinationMustFailClosed() throws Exception {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");

        DataSource arbitrary = mock(DataSource.class);
        when(arbitrary.getConnection()).thenThrow(new SQLException("Network connection failed; destination unknown"));

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                config.emailSender("qa-in-memory", true, env, providerOf(arbitrary)));
        assertTrue(ex.getMessage().contains("failing closed"));
    }

    @Test
    void datasourceTargetingMoneylensDbViaMetadataMustBeRejected() throws Exception {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");

        DataSource ds = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);

        when(ds.getConnection()).thenReturn(conn);
        when(conn.getMetaData()).thenReturn(meta);
        when(meta.getURL()).thenReturn("jdbc:mariadb://localhost:54321/moneylens_db");
        when(conn.getCatalog()).thenReturn("moneylens_db");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                config.emailSender("qa-in-memory", true, env, providerOf(ds)));
        assertTrue(ex.getMessage().contains("moneylens_db"));
    }

    @Test
    void datasourceTargetingNonQaSchemaViaMetadataMustBeRejected() throws Exception {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");

        DataSource ds = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);

        when(ds.getConnection()).thenReturn(conn);
        when(conn.getMetaData()).thenReturn(meta);
        when(meta.getURL()).thenReturn("jdbc:mariadb://localhost:54321/arbitrary_schema");
        when(conn.getCatalog()).thenReturn("arbitrary_schema");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                config.emailSender("qa-in-memory", true, env, providerOf(ds)));
        assertTrue(ex.getMessage().contains("not a verified disposable QA schema"));
    }

    @Test
    void datasourceTargetingValidQaSchemaViaMetadataIsAccepted() throws Exception {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");

        DataSource ds = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);

        String validQaSchema = "moneylens_qa_0123456789abcdef0123456789abcdef";
        when(ds.getConnection()).thenReturn(conn);
        when(conn.getMetaData()).thenReturn(meta);
        when(meta.getURL()).thenReturn("jdbc:mariadb://localhost:54321/" + validQaSchema);
        when(conn.getCatalog()).thenReturn(validQaSchema);

        EmailSender sender = config.emailSender("qa-in-memory", true, env, providerOf(ds));
        assertInstanceOf(InMemoryEmailSender.class, sender);
    }

    @Test
    void emailConfigRejectsQaMockWhenActiveProfileIsProduction() {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("production");
        env.setProperty("moneylens.email.qa-enabled", "true");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                config.emailSender("qa-in-memory", true, env, providerOf(new NoDatabaseDataSource())));
        assertTrue(ex.getMessage().contains("strictly prohibited in production profiles"));
    }

    @Test
    void emailConfigRejectsQaMockWhenProductionProfileSuppliedViaEnvironmentProperty() {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("spring.profiles.active", "prod");
        env.setProperty("moneylens.email.qa-enabled", "true");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                config.emailSender("qa-in-memory", true, env, providerOf(new NoDatabaseDataSource())));
        assertTrue(ex.getMessage().contains("strictly prohibited in production profiles"));
    }

    @Test
    void emailConfigDoesNotMutateGlobalSystemProperties() {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");
        env.setProperty("spring.datasource.url", "jdbc:moneylens-qa-disabled:");

        System.clearProperty(QaEmailGuard.QA_PROPERTY);

        assertDoesNotThrow(() ->
                config.emailSender("qa-in-memory", true, env, providerOf(new NoDatabaseDataSource())));

        // Verification: EmailConfig must never set system properties globally!
        assertNull(System.getProperty(QaEmailGuard.QA_PROPERTY));
    }

    @Test
    void validIsolatedTestDatasourceAllowsMockEmail() {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();
        env.setProperty("moneylens.email.qa-enabled", "true");
        env.setProperty("spring.datasource.url", "jdbc:moneylens-qa-disabled:");

        EmailSender sender = config.emailSender("qa-in-memory", true, env, providerOf(new NoDatabaseDataSource()));
        assertInstanceOf(InMemoryEmailSender.class, sender);

        EmailRecipient recipient = EmailRecipient.of("qa@example.com");
        EmailMessage message = templateService.renderRegistrationOtp(recipient, "123456", Duration.ofMinutes(5));
        assertDoesNotThrow(() -> sender.send(message));
    }

    // =========================================================================
    // 9. MISSING PROVIDER DOES NOT REPORT SUCCESS (FAIL-CLOSED)
    // =========================================================================

    @Test
    void disabledEmailSenderThrowsExceptionOnSend() {
        DisabledEmailSender sender = new DisabledEmailSender();
        EmailRecipient recipient = EmailRecipient.of("test@example.com");
        EmailMessage message = templateService.renderRegistrationOtp(recipient, "123456", Duration.ofMinutes(10));

        EmailDeliveryException ex = assertThrows(EmailDeliveryException.class, () -> sender.send(message));
        assertTrue(ex.getMessage().contains("disabled"));
    }

    @Test
    void emailConfigDefaultsToDisabledSenderWhenProviderIsDisabledOrEmpty() {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();

        EmailSender defaultSender = config.emailSender("disabled", false, env, providerOf(null));
        assertInstanceOf(DisabledEmailSender.class, defaultSender);

        EmailSender nullSender = config.emailSender(null, false, env, providerOf(null));
        assertInstanceOf(DisabledEmailSender.class, nullSender);

        EmailSender emptySender = config.emailSender("   ", false, env, providerOf(null));
        assertInstanceOf(DisabledEmailSender.class, emptySender);
    }

    @Test
    void emailConfigRejectsUnknownProvider() {
        EmailConfig config = new EmailConfig();
        MockEnvironment env = new MockEnvironment();

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                config.emailSender("unknown-vendor", false, env, providerOf(null)));
        assertTrue(ex.getMessage().contains("Unknown or unsupported email provider"));
    }

    // =========================================================================
    // 10. RECIPIENT VALIDATION & PII PROTECTION TESTS
    // =========================================================================

    @Test
    void recipientValidatesEmailFormatAndLengthWithoutLeakingEmailInException() {
        assertDoesNotThrow(() -> EmailRecipient.of("valid.user+1@sub.domain.com", "Name"));

        // Malformed emails must fail with generic message without echoing the bad input
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> EmailRecipient.of("bad-secret-data@invalid"));
        assertEquals("Invalid email format", ex.getMessage());
        assertFalse(ex.getMessage().contains("bad-secret-data"));

        assertThrows(IllegalArgumentException.class, () -> EmailRecipient.of("user@"));
        assertThrows(IllegalArgumentException.class, () -> EmailRecipient.of("@domain.com"));
        assertThrows(NullPointerException.class, () -> EmailRecipient.of(null));

        // Exceeds 150 chars
        String longEmail = "a".repeat(140) + "@example.com";
        IllegalArgumentException exLong = assertThrows(IllegalArgumentException.class,
                () -> EmailRecipient.of(longEmail));
        assertEquals("Email address exceeds maximum length of 150 characters", exLong.getMessage());

        // Exceeds 120 chars name
        String longName = "a".repeat(121);
        IllegalArgumentException exName = assertThrows(IllegalArgumentException.class,
                () -> EmailRecipient.of("valid@example.com", longName));
        assertEquals("Recipient name exceeds maximum length of 120 characters", exName.getMessage());
    }
}
