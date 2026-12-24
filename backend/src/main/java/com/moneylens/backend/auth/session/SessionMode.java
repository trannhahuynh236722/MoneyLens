package com.moneylens.backend.auth.session;

import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Flag alone cannot enable sessions against an ordinary/XAMPP datasource. */
public record SessionMode(boolean enabled) {
    @Configuration(proxyBeanMethods = false)
    public static class Config {
        @Bean SessionMode sessionMode(
                @Value("${moneylens.auth.session-qa-enabled:false}") boolean enabled,
                ObjectProvider<DataSource> dataSource) {
            if (enabled && !(dataSource.getObject() instanceof SessionQaDataSource))
                throw new IllegalStateException("Session mode requires a guarded QA datasource");
            return new SessionMode(enabled);
        }
    }
}
