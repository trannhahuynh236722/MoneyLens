package com.moneylens.backend.email;

import com.moneylens.backend.email.qa.InMemoryEmailSender;
import com.moneylens.backend.email.qa.QaEmailGuard;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;

import javax.sql.DataSource;
import java.util.Locale;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({SmtpEmailProperties.class, ResendEmailProperties.class})
public class EmailConfig {

    @Bean
    @ConditionalOnMissingBean(EmailSender.class)
    public EmailSender emailSender(
            @Value("${moneylens.email.provider:disabled}") String provider,
            @Value("${moneylens.email.qa-enabled:false}") boolean qaEnabled,
            Environment env,
            ObjectProvider<DataSource> dataSourceProvider
    ) {
        String effectiveProvider = resolveEffectiveProvider(provider, env);
        String normalized = effectiveProvider == null ? "disabled" : effectiveProvider.trim().toLowerCase(Locale.ROOT);

        if ("qa-in-memory".equals(normalized)) {
            // Validate environment and obtain unforgeable token without mutating any global System properties
            QaEmailGuard.QaAuthorizationToken token =
                    QaEmailGuard.authorize(env, dataSourceProvider.getIfAvailable());
            return new InMemoryEmailSender(token);
        }

        if ("smtp".equals(normalized) || "gmail".equals(normalized) || "gmail-smtp".equals(normalized)) {
            SmtpEmailProperties smtpProperties = SmtpEmailProperties.fromEnvironment(env);
            return new SmtpEmailSender(smtpProperties);
        }

        if ("resend".equals(normalized)) {
            ResendEmailProperties resendProperties = ResendEmailProperties.fromEnvironment(env);
            return new ResendEmailSender(resendProperties);
        }

        if ("disabled".equals(normalized) || normalized.isEmpty()) {
            return new DisabledEmailSender(
                    "No email delivery provider is configured (MAIL_PROVIDER / moneylens.email.provider=disabled). " +
                    "Outgoing email delivery is disabled."
            );
        }

        throw new IllegalArgumentException("Unknown or unsupported email provider: " + effectiveProvider);
    }

    private static String resolveEffectiveProvider(String provider, Environment env) {
        if (hasInlinedTestOverride(env, "moneylens.email.provider")) {
            return provider;
        }
        if (provider != null && !provider.isBlank() && !"disabled".equalsIgnoreCase(provider.trim())) {
            return provider;
        }
        if (env != null) {
            String mailProvider = env.getProperty("MAIL_PROVIDER");
            if (mailProvider != null && !mailProvider.isBlank()) {
                return mailProvider;
            }
        }
        return provider;
    }

    private static boolean hasInlinedTestOverride(Environment env, String key) {
        if (!(env instanceof ConfigurableEnvironment configurable)) {
            return false;
        }
        for (PropertySource<?> source : configurable.getPropertySources()) {
            String name = source.getName();
            if ((name.contains("Inlined Test Properties") || name.contains("TestPropertySource"))
                    && source.containsProperty(key)) {
                return true;
            }
        }
        return false;
    }

    @Bean
    @ConditionalOnMissingBean(EmailTemplateService.class)
    public EmailTemplateService emailTemplateService() {
        return new EmailTemplateService();
    }
}
