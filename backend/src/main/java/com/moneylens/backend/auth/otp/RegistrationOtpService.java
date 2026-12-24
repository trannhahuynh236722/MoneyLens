package com.moneylens.backend.auth.otp;

import com.moneylens.backend.auth.dto.*;
import com.moneylens.backend.auth.ratelimit.EmailOtpRateLimiter;
import com.moneylens.backend.auth.security.Utf8PasswordValidator;
import com.moneylens.backend.email.EmailMessage;
import com.moneylens.backend.email.EmailRecipient;
import com.moneylens.backend.email.EmailSender;
import com.moneylens.backend.email.EmailTemplateService;
import com.moneylens.backend.user.UserRepository;
import org.springframework.core.env.Environment;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

@Service
public class RegistrationOtpService {

    private final PendingRegistrationRepository pendingRepository;
    private final UserRepository userRepository;
    private final EmailSender emailSender;
    private final EmailTemplateService emailTemplateService;
    private final OtpProperties otpProperties;
    private final Environment environment;
    private final TransactionTemplate transactionTemplate;
    private final EmailOtpRateLimiter emailOtpRateLimiter;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder(12);

    public RegistrationOtpService(
            PendingRegistrationRepository pendingRepository,
            UserRepository userRepository,
            EmailSender emailSender,
            EmailTemplateService emailTemplateService,
            OtpProperties otpProperties,
            Environment environment
    ) {
        this(pendingRepository, userRepository, emailSender, emailTemplateService, otpProperties, environment, null, null);
    }

    public RegistrationOtpService(
            PendingRegistrationRepository pendingRepository,
            UserRepository userRepository,
            EmailSender emailSender,
            EmailTemplateService emailTemplateService,
            OtpProperties otpProperties,
            Environment environment,
            PlatformTransactionManager transactionManager
    ) {
        this(pendingRepository, userRepository, emailSender, emailTemplateService, otpProperties, environment, transactionManager, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public RegistrationOtpService(
            PendingRegistrationRepository pendingRepository,
            UserRepository userRepository,
            EmailSender emailSender,
            EmailTemplateService emailTemplateService,
            OtpProperties otpProperties,
            Environment environment,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            PlatformTransactionManager transactionManager,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            EmailOtpRateLimiter emailOtpRateLimiter
    ) {
        this.pendingRepository = pendingRepository;
        this.userRepository = userRepository;
        this.emailSender = emailSender;
        this.emailTemplateService = emailTemplateService;
        this.otpProperties = otpProperties;
        this.environment = environment;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
        this.emailOtpRateLimiter = emailOtpRateLimiter;
    }

    private void executeInTransaction(Consumer<TransactionStatus> action) {
        if (transactionTemplate != null) {
            transactionTemplate.executeWithoutResult(action::accept);
        } else {
            action.accept(null);
        }
    }

    private <T> T executeInTransactionResult(Function<TransactionStatus, T> action) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(action::apply);
        } else {
            return action.apply(null);
        }
    }

    public boolean isVerifiedRegistrationRequired() {
        if (otpProperties.requireVerifiedRegistration()) {
            return true;
        }
        if (environment != null) {
            String mode = environment.getProperty("moneylens.auth.registration.mode");
            return "otp_required".equalsIgnoreCase(mode) || "otp".equalsIgnoreCase(mode);
        }
        return false;
    }

    public OtpRegisterResponse requestRegistration(OtpRegisterRequest request) {
        String fullName = request.fullName().trim();
        String email = request.email().trim().toLowerCase(Locale.ROOT);

        if (fullName.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ho ten khong duoc de trong");
        }
        if (Utf8PasswordValidator.exceedsLimit(request.password())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mat khau qua dai");
        }

        if (emailOtpRateLimiter != null) {
            emailOtpRateLimiter.checkAndAcquire(email, "REGISTRATION_OTP");
        }

        // Anti-enumeration: Check if local user already exists
        var existingUser = userRepository.findLocalUserByEmail(email);
        if (existingUser.isPresent()) {
            // Return synthetic response without sending OTP to prevent enumeration
            String syntheticId = UUID.randomUUID().toString();
            return new OtpRegisterResponse(
                    syntheticId,
                    otpProperties.ttl().toSeconds(),
                    "Ma xac thuc da duoc gui den email cua ban neu email hop le."
            );
        }

        String registrationId = UUID.randomUUID().toString();
        String passwordHash = passwordEncoder.encode(request.password());
        String otpCode = OtpCrypto.generate6DigitOtp();

        byte[] secret = otpProperties.resolveSecret(environment);
        byte[] otpHash = OtpCrypto.computeHmac(secret, registrationId, "REGISTRATION_OTP", otpCode);

        Instant now = Instant.now();
        Instant expiresAt = now.plus(otpProperties.ttl());
        Instant cooldownUntil = now.plus(otpProperties.cooldown());

        PendingRegistration pending = new PendingRegistration(
                registrationId,
                email,
                fullName,
                passwordHash,
                otpHash,
                "REGISTRATION_OTP",
                "PENDING",
                0,
                otpProperties.maxAttempts(),
                0,
                otpProperties.maxResends(),
                now,
                expiresAt,
                cooldownUntil,
                null
        );

        // 1. Durably commit pending registration to DB before email delivery
        executeInTransaction(status -> {
            pendingRepository.expirePendingByEmail(email);
            pendingRepository.insert(pending);
        });

        // 2. Database commit succeeded. Attempt email delivery
        try {
            EmailMessage message = emailTemplateService.renderRegistrationOtp(
                    EmailRecipient.of(email, fullName),
                    otpCode,
                    otpProperties.ttl()
            );
            emailSender.send(message);
        } catch (Exception deliveryEx) {
            // Delivery failed: explicitly invalidate pending registration so unusable OTP is never active
            // No automatic retry when delivery state is uncertain
            executeInTransaction(status -> pendingRepository.expirePendingByEmail(email));
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Khong the gui email xac thuc. Vui long thu lai sau.");
        }

        return new OtpRegisterResponse(
                registrationId,
                otpProperties.ttl().toSeconds(),
                "Ma xac thuc da duoc gui den email cua ban neu email hop le."
        );
    }

    @Transactional
    public OtpVerifyResponse verifyRegistration(OtpVerifyRequest request) {
        String registrationId = request.registrationId().trim();
        String otp = request.otp().trim();

        var pendingOpt = pendingRepository.findById(registrationId);
        if (pendingOpt.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ma xac thuc khong hop le hoac da het han");
        }

        PendingRegistration pending = pendingOpt.get();

        if (!"PENDING".equals(pending.status())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yeu cau dang ky khong o trang thai hop le");
        }

        if (Instant.now().isAfter(pending.expiresAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ma xac thuc da het han");
        }

        if (pending.attemptCount() >= pending.maxAttempts()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yeu cau da bi khoa do vuot qua so lan thu");
        }

        byte[] secret = otpProperties.resolveSecret(environment);
        boolean matches = OtpCrypto.verifyHmac(secret, registrationId, "REGISTRATION_OTP", otp, pending.otpHash());

        if (!matches) {
            var attemptResult = pendingRepository.recordFailedAttemptAtomic(registrationId);
            if (attemptResult.locked() || attemptResult.attemptCount() >= attemptResult.maxAttempts()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ma xac thuc khong chinh xac. Yeu cau da bi khoa do vuot qua so lan thu.");
            }
            int remaining = Math.max(0, attemptResult.maxAttempts() - attemptResult.attemptCount());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ma xac thuc khong chinh xac. Ban con " + remaining + " lan thu.");
        }

        // Atomic consume to prevent concurrent duplicate verification
        boolean consumed = pendingRepository.consumeAtomic(registrationId);
        if (!consumed) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yeu cau xac thuc khong hop le hoac da duoc su dung");
        }

        try {
            long userId = userRepository.createLocalUser(
                    pending.fullName(),
                    pending.email(),
                    pending.passwordHash()
            );

            return new OtpVerifyResponse(
                    "VERIFIED",
                    "Tai khoan da duoc tao thanh cong. Vui long dang nhap.",
                    userId,
                    pending.email()
            );
        } catch (DuplicateKeyException dupEx) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email da duoc su dung");
        }
    }

    public OtpResendResponse resendOtp(OtpResendRequest request) {
        String registrationId = request.registrationId().trim();

        var pendingOpt = pendingRepository.findById(registrationId);
        if (pendingOpt.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yeu cau khong hop le");
        }

        PendingRegistration pending = pendingOpt.get();

        if (!"PENDING".equals(pending.status())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yeu cau khong o trang thai hop le");
        }

        Instant now = Instant.now();
        if (now.isAfter(pending.expiresAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Yeu cau dang ky da het han. Vui long dang ky lai.");
        }

        if (now.isBefore(pending.cooldownUntil())) {
            long remainingSeconds = Duration.between(now, pending.cooldownUntil()).toSeconds() + 1;
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Vui long doi " + remainingSeconds + " giay truoc khi yeu cau gui lai ma");
        }

        if (pending.resendCount() >= pending.maxResends()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Da vuot qua so lan gui lai ma xac thuc");
        }

        if (emailOtpRateLimiter != null) {
            emailOtpRateLimiter.checkAndAcquire(pending.email(), "REGISTRATION_OTP");
        }

        String newOtpCode = OtpCrypto.generate6DigitOtp();
        byte[] secret = otpProperties.resolveSecret(environment);
        byte[] newOtpHash = OtpCrypto.computeHmac(secret, registrationId, "REGISTRATION_OTP", newOtpCode);

        Instant newExpiresAt = now.plus(otpProperties.ttl());
        Instant newCooldownUntil = now.plus(otpProperties.cooldown());

        // 1. Atomic database update committed BEFORE email delivery
        boolean updated = Boolean.TRUE.equals(executeInTransactionResult(status ->
                pendingRepository.updateForResendAtomic(
                        registrationId,
                        newOtpHash,
                        newExpiresAt,
                        newCooldownUntil,
                        pending.resendCount()
                )
        ));
        if (!updated) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Yeu cau gui lai khong hop le hoac dang duoc xu ly");
        }

        // 2. Database commit succeeded. Attempt email delivery
        try {
            EmailMessage message = emailTemplateService.renderRegistrationOtp(
                    EmailRecipient.of(pending.email(), pending.fullName()),
                    newOtpCode,
                    otpProperties.ttl()
            );
            emailSender.send(message);
        } catch (Exception deliveryEx) {
            // Delivery failed: expire pending registration so unreceived OTP is never active; no automatic retry
            executeInTransaction(status -> pendingRepository.expirePendingByEmail(pending.email()));
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Khong the gui email xac thuc. Vui long thu lai sau.");
        }

        return new OtpResendResponse(
                registrationId,
                otpProperties.ttl().toSeconds(),
                otpProperties.cooldown().toSeconds(),
                "Ma xac thuc moi da duoc gui den email cua ban."
        );
    }
}
