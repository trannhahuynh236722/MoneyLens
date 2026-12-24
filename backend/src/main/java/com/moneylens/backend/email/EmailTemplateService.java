package com.moneylens.backend.email;

import java.time.Duration;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Service responsible for rendering email subjects and bodies for MoneyLens notifications.
 * Decoupled from authentication business logic and storage.
 */
public class EmailTemplateService {

    private static final Pattern OTP_PATTERN = Pattern.compile("^[0-9]{6}$");

    /**
     * Renders a registration OTP email.
     */
    public EmailMessage renderRegistrationOtp(EmailRecipient recipient, String otpCode, Duration ttl) {
        Objects.requireNonNull(recipient, "Recipient cannot be null");
        validateOtpCode(otpCode);
        validateTtl(ttl);

        long minutes = Math.max(1, ttl.toMinutes());
        String greeting = recipient.fullName() != null && !recipient.fullName().isBlank()
                ? "Xin chào " + recipient.fullName().trim() + ","
                : "Xin chào bạn,";

        String subject = "[MoneyLens] Mã xác thực đăng ký tài khoản";

        String textBody = String.format(
                "%s\n\n" +
                "Bạn đang thực hiện đăng ký tài khoản tại MoneyLens.\n" +
                "Mã xác thực (OTP) của bạn là: %s\n\n" +
                "Mã có hiệu lực trong vòng %d phút. Tuyệt đối không chia sẻ mã này với bất kỳ ai để bảo vệ an toàn cho tài khoản.\n\n" +
                "Nếu bạn không thực hiện yêu cầu này, vui lòng bỏ qua email.\n\n" +
                "Trân trọng,\nĐội ngũ MoneyLens",
                greeting, otpCode.trim(), minutes
        );

        return EmailMessage.of(recipient, EmailType.REGISTRATION_OTP, subject, textBody);
    }

    /**
     * Renders a password reset OTP email.
     */
    public EmailMessage renderPasswordResetOtp(EmailRecipient recipient, String otpCode, Duration ttl) {
        Objects.requireNonNull(recipient, "Recipient cannot be null");
        validateOtpCode(otpCode);
        validateTtl(ttl);

        long minutes = Math.max(1, ttl.toMinutes());
        String greeting = recipient.fullName() != null && !recipient.fullName().isBlank()
                ? "Xin chào " + recipient.fullName().trim() + ","
                : "Xin chào bạn,";

        String subject = "[MoneyLens] Yêu cầu đặt lại mật khẩu";

        String textBody = String.format(
                "%s\n\n" +
                "Chúng tôi nhận được yêu cầu đặt lại mật khẩu cho tài khoản MoneyLens của bạn.\n" +
                "Mã xác thực (OTP) của bạn là: %s\n\n" +
                "Mã có hiệu lực trong vòng %d phút. Không chia sẻ mã này với bất kỳ ai, kể cả nhân viên MoneyLens.\n\n" +
                "Nếu bạn không yêu cầu đặt lại mật khẩu, tài khoản của bạn vẫn an toàn và bạn có thể yên tâm bỏ qua email này.\n\n" +
                "Trân trọng,\nĐội ngũ MoneyLens",
                greeting, otpCode.trim(), minutes
        );

        return EmailMessage.of(recipient, EmailType.PASSWORD_RESET_OTP, subject, textBody);
    }

    /**
     * Renders a security alert email.
     */
    public EmailMessage renderSecurityAlert(EmailRecipient recipient, String alertTitle, String alertDescription) {
        Objects.requireNonNull(recipient, "Recipient cannot be null");
        Objects.requireNonNull(alertTitle, "Alert title cannot be null");
        Objects.requireNonNull(alertDescription, "Alert description cannot be null");

        String trimmedTitle = alertTitle.trim();
        String trimmedDescription = alertDescription.trim();

        if (trimmedTitle.isEmpty()) {
            throw new IllegalArgumentException("Alert title cannot be blank");
        }
        if (trimmedDescription.isEmpty()) {
            throw new IllegalArgumentException("Alert description cannot be blank");
        }

        String greeting = recipient.fullName() != null && !recipient.fullName().isBlank()
                ? "Xin chào " + recipient.fullName().trim() + ","
                : "Xin chào bạn,";

        String subject = "[MoneyLens] Cảnh báo bảo mật: " + trimmedTitle;

        String textBody = String.format(
                "%s\n\n" +
                "MoneyLens phát hiện một hoạt động bảo mật quan trọng liên quan đến tài khoản của bạn:\n\n" +
                "Hoạt động: %s\n" +
                "Chi tiết: %s\n\n" +
                "Nếu bạn không thực hiện hành động này, vui lòng đăng nhập để đổi mật khẩu ngay lập tức hoặc liên hệ đội ngũ hỗ trợ MoneyLens.\n\n" +
                "Trân trọng,\nĐội ngũ MoneyLens",
                greeting, trimmedTitle, trimmedDescription
        );

        return EmailMessage.of(recipient, EmailType.SECURITY_ALERT, subject, textBody);
    }

    private void validateOtpCode(String otpCode) {
        Objects.requireNonNull(otpCode, "OTP code cannot be null");
        String trimmed = otpCode.trim();
        if (!OTP_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("OTP code must be exactly 6 numeric digits");
        }
    }

    private void validateTtl(Duration ttl) {
        Objects.requireNonNull(ttl, "TTL cannot be null");
        if (ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("TTL must be positive");
        }
    }
}
