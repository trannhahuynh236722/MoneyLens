package com.moneylens.backend.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Fail startup before reporting readiness if the configured DataSource cannot connect. */
@Component
public class DatabaseConnectionCheck implements ApplicationRunner {
    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(DatabaseConnectionCheck.class);
    private final JdbcTemplate jdbcTemplate;
    private final org.springframework.core.env.ConfigurableEnvironment environment;

    public DatabaseConnectionCheck(JdbcTemplate jdbcTemplate,
            org.springframework.core.env.ConfigurableEnvironment environment) {
        this.jdbcTemplate = jdbcTemplate;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        // Inspect the actual JVM and bound pool, never print secrets or their hashes.
        var dataSource = jdbcTemplate.getDataSource();
        if (dataSource instanceof com.zaxxer.hikari.HikariDataSource pool) {
            String inheritedPassword = System.getenv("MONEYLENS_DB_PASSWORD");
            log.info("Database configuration: passwordEnvPresent={}, poolPasswordMatchesEnv={}",
                    inheritedPassword != null && !inheritedPassword.isEmpty(),
                    inheritedPassword != null && inheritedPassword.equals(pool.getPassword()));
        }
        for (String key : java.util.List.of("spring.datasource.url",
                "spring.datasource.username", "spring.datasource.password")) {
            // Skip the aggregate adapter so this identifies the originating property source.
            for (var source : environment.getPropertySources()) {
                if (!"configurationProperties".equals(source.getName()) && source.containsProperty(key)) {
                    log.info("Database property {} supplied by {}", key, source.getName());
                    break;
                }
            }
        }
        try {
            // Read-only: never initializes tables or modifies user data.
            jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            log.info("Database connection verified successfully; startup readiness check passed.");
        } catch (org.springframework.jdbc.CannotGetJdbcConnectionException ex) {
            log.error("Database connection failed; backend is NOT ready. Compare the JVM configuration "
                    + "sources and poolPasswordMatchesEnv above with the successful CLI/test terminal.");
            throw ex;
        }
    }
}
