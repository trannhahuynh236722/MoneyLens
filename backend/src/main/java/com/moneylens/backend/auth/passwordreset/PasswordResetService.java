package com.moneylens.backend.auth.passwordreset;

import com.moneylens.backend.auth.dto.*;
import com.moneylens.backend.auth.otp.OtpCrypto;
import com.moneylens.backend.auth.ratelimit.EmailOtpRateLimiter;
import com.moneylens.backend.auth.security.Utf8PasswordValidator;
import com.moneylens.backend.auth.session.SessionMode;
import com.moneylens.backend.auth.session.SessionRevocationService;
import com.moneylens.backend.email.EmailMessage;
import com.moneylens.backend.email.EmailRecipient;
import com.moneylens.backend.email.EmailSender;
import com.moneylens.backend.email.EmailTemplateService;
import com.moneylens.backend.user.UserRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class PasswordResetService {

    private static final String GENERIC_REQUEST_MESSAGE =
            "Nếu email tồn tại trong hệ thống, mã xác thực đã được gửi đến hộp thư của bạn.";

    private final PasswordResetRepository repository;
    private final UserRepository userRepository;
    private final EmailSender emailSender;
    private final EmailTemplateService emailTemplateService;
    private final PasswordResetProperties properties;
    private final Environment environment;
    private final TransactionTemplate transactionTemplate;
    private final ObjectProvider<SessionRevocationService> sessionRevocationServiceProvider;
    private final ObjectProvider<SessionMode> sessionModeProvider;
    private final EmailOtpRateLimiter emailOtpRateLimiter;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder(12);

    public PasswordResetService(
            PasswordResetRepository repository,
            UserRepository userRepository,
            EmailSender emailSender,
            EmailTemplateService emailTemplateService,
            PasswordResetProperties properties,
            Environment environment,
            PlatformTransactionManager transactionManager,
            ObjectProvider<SessionRevocationService> sessionRevocationServiceProvider,
            ObjectProvider<SessionMode> sessionModeProvider
    ) {
        this(repository, userRepository, emailSender, emailTemplateService, properties, environment,
                transactionManager, sessionRevocationServiceProvider, sessionModeProvider, null);
    }

    @Autowired
    public PasswordResetService(
            PasswordResetRepository repository,
            UserRepository userRepository,
            EmailSender emailSender,
            EmailTemplateService emailTemplateService,
            PasswordResetProperties properties,
            Environment environment,
            PlatformTransactionManager transactionManager,
            ObjectProvider<SessionRevocationService> sessionRevocationServiceProvider,
            ObjectProvider<SessionMode> sessionModeProvider,
            @Autowired(required = false)
            EmailOtpRateLimiter emailOtpRateLimiter
    ) {
        this.repository = Objects.requireNonNull(repository, "repository cannot be null");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository cannot be null");
        this.emailSender = Objects.requireNonNull(emailSender, "emailSender cannot be null");
        this.emailTemplateService = Objects.requireNonNull(emailTemplateService, "emailTemplateService cannot be null");
        this.properties = Objects.requireNonNull(properties, "properties cannot be null");
        this.environment = Objects.requireNonNull(environment, "environment cannot be null");
        Objects.requireNonNull(transactionManager, "transactionManager cannot be null");
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.sessionRevocationServiceProvider = sessionRevocationServiceProvider;
        this.sessionModeProvider = sessionModeProvider;
        this.emailOtpRateLimiter = emailOtpRateLimiter;
    }

    public PasswordResetRequestResponse requestReset(PasswordResetRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);

        if (emailOtpRateLimiter != null) {
            emailOtpRateLimiter.checkAndAcquire(normalizedEmail, "PASSWORD_RESET_OTP");
        }

        Optional<UserRepository.UserSummary> userOpt = userRepository.findUserSummaryByEmail(normalizedEmail);

        // Anti-enumeration: if user doesn't exist, is not LOCAL, or not ACTIVE, return identical generic response
        if (userOpt.isEmpty()
                || !"LOCAL".equalsIgnoreCase(userOpt.get().authProvider())
                || !"ACTIVE".equalsIgnoreCase(userOpt.get().accountStatus())) {
            return new PasswordResetRequestResponse(
                    UUID.randomUUID().toString(),
                    properties.ttl().toSeconds(),
                    properties.cooldown().toSeconds(),
                    GENERIC_REQUEST_MESSAGE
            );
        }

        UserRepository.UserSummary user = userOpt.get();
        String resetId = UUID.randomUUID().toString();
        String otpCode = OtpCrypto.generate6DigitOtp();

        byte[] secret = properties.resolveSecret(environment);
        byte[] otpHash = OtpCrypto.computeHmac(secret, resetId, "PASSWORD_RESET_OTP", otpCode);

        Instant now = Instant.now();
        Instant expiresAt = now.plus(properties.ttl());
        Instant cooldownUntil = now.plus(properties.cooldown());

        PasswordResetEntity entity = new PasswordResetEntity(
                resetId,
                user.userId(),
                normalizedEmail,
                otpHash,
                "PASSWORD_RESET_OTP",
                "PENDING",
                0,
                properties.maxAttempts(),
                0,
                properties.maxResends(),
                null,
                now,
                expiresAt,
                cooldownUntil,
                null
        );

        transactionTemplate.executeWithoutResult(status -> {
            repository.expirePendingByEmail(normalizedEmail);
            repository.insert(entity);
        });

        try {
            EmailMessage message = emailTemplateService.renderPasswordResetOtp(
                    EmailRecipient.of(normalizedEmail, user.fullName()),
                    otpCode,
                    properties.ttl()
            );
            emailSender.send(message);
        } catch (Exception deliveryEx) {
            // Expire immediately on delivery failure
            repository.expirePendingByEmail(normalizedEmail);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Không thể gửi email xác thực. Vui lòng thử lại sau.");
        }

        return new PasswordResetRequestResponse(
                resetId,
                properties.ttl().toSeconds(),
                properties.cooldown().toSeconds(),
                GENERIC_REQUEST_MESSAGE
        );
    }

    public PasswordResetVerifyResponse verifyOtp(PasswordResetVerifyRequest request) {
        String resetId = request.resetId().trim();
        String otp = request.otp().trim();

        var entityOpt = repository.findById(resetId);
        if (entityOpt.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã xác thực không chính xác hoặc yêu cầu đã hết hạn.");
        }

        PasswordResetEntity entity = entityOpt.get();

        if (!"PENDING".equals(entity.status())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu không ở trạng thái hợp lệ để xác thực.");
        }

        Instant now = Instant.now();
        if (now.isAfter(entity.expiresAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu đặt lại mật khẩu đã hết hạn. Vui lòng gửi lại yêu cầu mới.");
        }

        if (entity.attemptCount() >= entity.maxAttempts()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu đã bị khóa do vượt quá số lần thử tối đa. Vui lòng gửi lại yêu cầu mới.");
        }

        byte[] secret = properties.resolveSecret(environment);
        boolean matches = OtpCrypto.verifyHmac(secret, resetId, "PASSWORD_RESET_OTP", otp, entity.otpHash());

        if (!matches) {
            var attemptResult = repository.recordFailedAttemptAtomic(resetId);
            if (attemptResult.locked() || attemptResult.attemptCount() >= attemptResult.maxAttempts()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã xác thực không chính xác. Yêu cầu đã bị khóa do vượt quá số lần thử.");
            }
            int remaining = Math.max(0, attemptResult.maxAttempts() - attemptResult.attemptCount());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã xác thực không chính xác. Bạn còn " + remaining + " lần thử.");
        }

        String resetToken = UUID.randomUUID().toString();
        byte[] tokenHash = sha256(resetToken);

        boolean marked = repository.markVerifiedAtomic(resetId, tokenHash);
        if (!marked) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu xác thực không hợp lệ hoặc đã được sử dụng.");
        }

        return new PasswordResetVerifyResponse(
                resetId,
                resetToken,
                "Mã xác thực hợp lệ. Vui lòng nhập mật khẩu mới."
        );
    }

    public PasswordResetResendResponse resendOtp(PasswordResetResendRequest request) {
        String resetId = request.resetId().trim();

        var entityOpt = repository.findById(resetId);
        if (entityOpt.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu không hợp lệ");
        }

        PasswordResetEntity entity = entityOpt.get();

        if (!"PENDING".equals(entity.status())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu không ở trạng thái hợp lệ để gửi lại mã.");
        }

        Instant now = Instant.now();
        if (now.isAfter(entity.expiresAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu đã hết hạn. Vui lòng gửi lại yêu cầu mới.");
        }

        if (now.isBefore(entity.cooldownUntil())) {
            long remainingSeconds = Duration.between(now, entity.cooldownUntil()).toSeconds() + 1;
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Vui lòng đợi " + remainingSeconds + " giây trước khi yêu cầu gửi lại mã.");
        }

        if (entity.resendCount() >= entity.maxResends()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Đã vượt quá số lần gửi lại mã tối đa. Vui lòng thử lại sau.");
        }

        if (emailOtpRateLimiter != null) {
            emailOtpRateLimiter.checkAndAcquire(entity.email(), "PASSWORD_RESET_OTP");
        }

        String newOtpCode = OtpCrypto.generate6DigitOtp();
        byte[] secret = properties.resolveSecret(environment);
        byte[] newOtpHash = OtpCrypto.computeHmac(secret, resetId, "PASSWORD_RESET_OTP", newOtpCode);

        Instant newExpiresAt = now.plus(properties.ttl());
        Instant newCooldownUntil = now.plus(properties.cooldown());

        boolean updated = repository.updateOtpForResend(resetId, newOtpHash, newCooldownUntil, newExpiresAt);
        if (!updated) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không thể gửi lại mã vào thời điểm này.");
        }

        Optional<UserRepository.UserSummary> userOpt = entity.userId() != null
                ? userRepository.findUserSummaryByEmail(entity.email())
                : Optional.empty();

        String fullName = userOpt.map(UserRepository.UserSummary::fullName).orElse("Bạn");

        try {
            EmailMessage message = emailTemplateService.renderPasswordResetOtp(
                    EmailRecipient.of(entity.email(), fullName),
                    newOtpCode,
                    properties.ttl()
            );
            emailSender.send(message);
        } catch (Exception deliveryEx) {
            // Delivery failed: immediately expire the pending reset so neither old nor new un-received OTP can be used
            repository.expirePendingByEmail(entity.email());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Không thể gửi email xác thực mới. Vui lòng thử lại sau.");
        }

        return new PasswordResetResendResponse(
                resetId,
                properties.ttl().toSeconds(),
                properties.cooldown().toSeconds(),
                "Mã xác thực mới đã được gửi đến email của bạn."
        );
    }

    public PasswordResetConfirmResponse confirmReset(PasswordResetConfirmRequest request) {
        String resetId = request.resetId().trim();
        String resetToken = request.resetToken().trim();
        String newPassword = request.newPassword();

        if (newPassword == null || newPassword.length() < 8 || Utf8PasswordValidator.exceedsLimit(newPassword)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mật khẩu không hợp lệ. Phải từ 8 ký tự trở lên và không quá 72 bytes UTF-8.");
        }

        var entityOpt = repository.findById(resetId);
        if (entityOpt.isEmpty() || entityOpt.get().userId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu đặt lại mật khẩu không hợp lệ.");
        }

        PasswordResetEntity entity = entityOpt.get();

        if (!"VERIFIED".equals(entity.status())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu chưa được xác thực mã OTP hoặc đã hoàn tất.");
        }

        Instant now = Instant.now();
        if (now.isAfter(entity.expiresAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu đặt lại mật khẩu đã hết hạn. Vui lòng thực hiện lại từ đầu.");
        }

        byte[] tokenHash = sha256(resetToken);
        if (!MessageDigest.isEqual(tokenHash, entity.resetTokenHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã xác thực không hợp lệ hoặc không khớp.");
        }

        String newPasswordHash = passwordEncoder.encode(newPassword);

        // Atomic consume AND password hash update in a single transaction (fail-closed)
        transactionTemplate.executeWithoutResult(status -> {
            boolean consumed = repository.consumeAtomic(resetId, entity.resetTokenHash());
            if (!consumed) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yêu cầu đã được sử dụng hoặc đã thay đổi.");
            }

            boolean updated = userRepository.updatePasswordHash(entity.userId(), newPasswordHash);
            if (!updated) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Không thể cập nhật mật khẩu. Vui lòng thử lại.");
            }
        });

        // Send security alert email ONLY AFTER the transaction has successfully committed
        try {
            EmailRecipient recipient = EmailRecipient.of(entity.email(), null);
            EmailMessage alert = emailTemplateService.renderSecurityAlert(
                    recipient,
                    "Mật khẩu tài khoản đã được thay đổi",
                    "Mật khẩu tài khoản MoneyLens của bạn vừa được đặt lại thành công. Nếu không phải bạn thực hiện, vui lòng liên hệ ngay với chúng tôi."
            );
            emailSender.send(alert);
        } catch (Exception deliveryEx) {
            // Delivery failure of informational security alert does not rollback the committed password change
        }

        return new PasswordResetConfirmResponse(
                "SUCCESS",
                "Đặt lại mật khẩu thành công. Vui lòng đăng nhập bằng mật khẩu mới."
        );
    }

    private static byte[] sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return digest.digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }
}
