package com.moneylens.backend.email;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocketFactory;
import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;

/**
 * Production-ready SMTP implementation of {@link EmailSender} backed by Jakarta Mail.
 * Enforces fail-closed TLS/auth validation, bounded timeouts, single-attempt delivery (no retries),
 * and strict zero-leak logging/error reporting (never logs or propagates OTPs, credentials, or PII).
 */
public class SmtpEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);

    private final JavaMailSender mailSender;
    private final String fromAddress;
    private final String fromName;

    public SmtpEmailSender(SmtpEmailProperties properties) {
        this(properties, (SSLSocketFactory) null);
    }

    SmtpEmailSender(SmtpEmailProperties properties, SSLSocketFactory customSslSocketFactory) {
        Objects.requireNonNull(properties, "SmtpEmailProperties cannot be null");
        properties.validateForSmtp();
        this.fromAddress = properties.getFromAddress().trim();
        this.fromName = properties.getFromName() != null ? properties.getFromName().trim() : "";
        this.mailSender = buildJavaMailSender(properties, customSslSocketFactory);
    }

    SmtpEmailSender(SmtpEmailProperties properties, JavaMailSender customMailSender) {
        Objects.requireNonNull(properties, "SmtpEmailProperties cannot be null");
        properties.validateForSmtp();
        this.fromAddress = properties.getFromAddress().trim();
        this.fromName = properties.getFromName() != null ? properties.getFromName().trim() : "";
        this.mailSender = Objects.requireNonNull(customMailSender, "JavaMailSender cannot be null");
    }

    private static JavaMailSenderImpl buildJavaMailSender(
            SmtpEmailProperties properties,
            SSLSocketFactory customSslSocketFactory
    ) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(properties.getHost().trim());
        sender.setPort(properties.getPort());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());

        if (properties.isAuth()) {
            sender.setUsername(properties.getUsername());
            sender.setPassword(properties.getPassword());
        }

        Properties javaMailProps = new Properties();
        javaMailProps.put("mail.transport.protocol", "smtp");
        javaMailProps.put("mail.smtp.auth", String.valueOf(properties.isAuth()));
        javaMailProps.put("mail.smtp.starttls.enable", String.valueOf(properties.isStarttls()));
        javaMailProps.put("mail.smtp.starttls.required", String.valueOf(properties.isStarttls()));
        javaMailProps.put("mail.smtp.ssl.enable", String.valueOf(properties.isSsl()));
        javaMailProps.put("mail.smtp.ssl.checkserveridentity", String.valueOf(properties.isCheckServerIdentity()));
        javaMailProps.put("mail.smtp.connectiontimeout", String.valueOf(properties.getConnectTimeoutMs()));
        javaMailProps.put("mail.smtp.timeout", String.valueOf(properties.getReadTimeoutMs()));
        javaMailProps.put("mail.smtp.writetimeout", String.valueOf(properties.getWriteTimeoutMs()));
        javaMailProps.put("mail.smtp.quitwait", "false");
        javaMailProps.put("mail.debug", "false");

        if (properties.getSslTrust() != null && !properties.getSslTrust().isBlank()) {
            javaMailProps.put("mail.smtp.ssl.trust", properties.getSslTrust().trim());
        }
        if (customSslSocketFactory != null) {
            javaMailProps.put("mail.smtp.ssl.socketFactory", customSslSocketFactory);
        }

        sender.setJavaMailProperties(javaMailProps);
        return sender;
    }

    @Override
    public void send(EmailMessage message) {
        Objects.requireNonNull(message, "Email message cannot be null");
        validateHeaderSafety(message);

        try {
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            boolean hasHtml = message.htmlBody() != null && !message.htmlBody().isBlank();
            MimeMessageHelper helper = new MimeMessageHelper(
                    mimeMessage,
                    hasHtml,
                    StandardCharsets.UTF_8.name()
            );

            if (!fromName.isEmpty()) {
                helper.setFrom(new InternetAddress(fromAddress, fromName, StandardCharsets.UTF_8.name()));
            } else {
                helper.setFrom(fromAddress);
            }

            EmailRecipient recipient = message.recipient();
            if (recipient.fullName() != null && !recipient.fullName().isBlank()) {
                helper.setTo(new InternetAddress(recipient.email(), recipient.fullName(), StandardCharsets.UTF_8.name()));
            } else {
                helper.setTo(recipient.email());
            }

            helper.setSubject(message.subject());
            if (hasHtml) {
                helper.setText(message.textBody(), message.htmlBody());
            } else {
                helper.setText(message.textBody(), false);
            }

            // Single-attempt delivery: callers own idempotency/state expiry on failure; never retry implicitly.
            mailSender.send(mimeMessage);
            log.info("SMTP email dispatched: type={}", message.type());
        } catch (MessagingException | UnsupportedEncodingException | RuntimeException ex) {
            String category = classifyFailure(ex);
            log.warn("SMTP email delivery failed: type={}, category={}", message.type(), category);
            // Intentionally do NOT attach raw exception/cause to avoid leaking credentials, PII, or server echoes.
            throw new EmailDeliveryException("SMTP email delivery failed: " + category);
        }
    }

    private static void validateHeaderSafety(EmailMessage message) {
        if (containsLineBreak(message.subject())) {
            throw new EmailDeliveryException("Invalid email subject header");
        }
        String recipientName = message.recipient().fullName();
        if (recipientName != null && containsLineBreak(recipientName)) {
            throw new EmailDeliveryException("Invalid email recipient header");
        }
    }

    private static boolean containsLineBreak(String value) {
        return value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0;
    }

    private static String classifyFailure(Throwable throwable) {
        if (throwable instanceof MailAuthenticationException) {
            return "AUTHENTICATION_FAILED";
        }

        boolean sawTlsHint = false;
        boolean sawAuthHint = false;
        boolean sawTimeoutHint = false;
        boolean sawExplicitConnect = false;
        boolean sawSocketOrMailConnect = false;

        Throwable current = throwable;
        int depth = 0;
        while (current != null && depth < 16) {
            if (current instanceof AuthenticationFailedException) {
                return "AUTHENTICATION_FAILED";
            }
            if (current instanceof SSLException || current instanceof CertificateException) {
                return "TLS_FAILED";
            }
            if (current instanceof SocketTimeoutException) {
                return "TIMEOUT";
            }
            if (current instanceof ConnectException || current instanceof UnknownHostException) {
                sawExplicitConnect = true;
            } else if (current instanceof SocketException) {
                sawSocketOrMailConnect = true;
            }

            String className = current.getClass().getName().toLowerCase(Locale.ROOT);
            if (className.contains("mailconnectexception")) {
                sawSocketOrMailConnect = true;
            }

            String msg = current.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("starttls") || lower.contains("ssl") || lower.contains("tls")
                        || lower.contains("certificate") || lower.contains("handshake")) {
                    sawTlsHint = true;
                }
                if (lower.contains("535") || lower.contains("authentication failed") || lower.contains("invalid credentials")) {
                    sawAuthHint = true;
                }
                if (lower.contains("timed out")) {
                    sawTimeoutHint = true;
                }
            }

            current = current.getCause();
            depth++;
        }

        if (sawAuthHint) {
            return "AUTHENTICATION_FAILED";
        }
        if (sawTlsHint) {
            return "TLS_FAILED";
        }
        if (sawExplicitConnect) {
            return "CONNECTION_FAILED";
        }
        if (sawTimeoutHint) {
            return "TIMEOUT";
        }
        if (sawSocketOrMailConnect) {
            return "CONNECTION_FAILED";
        }
        return "DELIVERY_FAILED";
    }
}
