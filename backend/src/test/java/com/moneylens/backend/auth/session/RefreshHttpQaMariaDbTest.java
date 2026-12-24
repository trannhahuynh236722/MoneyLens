package com.moneylens.backend.auth.session;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.moneylens.backend.auth.AuthController;
import com.moneylens.backend.auth.AuthService;
import com.moneylens.backend.auth.JwtService;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitConfig;
import com.moneylens.backend.auth.security.AuthExceptionHandler;
import com.moneylens.backend.auth.security.AuthRequestBodyAdvice;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.qa.QaMariaDbSupport;
import com.moneylens.backend.user.UserRepository;
import jakarta.servlet.Filter;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@EnabledIfSystemProperty(named = "moneylens.refresh.http.qa", matches = "true")
class RefreshHttpQaMariaDbTest {
    static final String SCHEMA = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final MariaDBContainer DB = new MariaDBContainer(QaMariaDbSupport.IMAGE) {
        @Override public Connection createConnection(String queryString) throws SQLException {
            verifyTarget();
            return super.createConnection(queryString);
        }
        @Override protected void waitUntilContainerStarted() {
            try { verifyTarget(); } catch (SQLException ex) { throw new IllegalStateException(ex); }
            super.waitUntilContainerStarted();
        }
    }.withCommand("--sql-mode=" + QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(SCHEMA).withUsername("qa_refresh")
            .withPassword(UUID.randomUUID().toString()).withReuse(false);

    static final AtomicBoolean unavailable = new AtomicBoolean();
    static SessionQaDataSource source;
    static JdbcTemplate jdbc;
    static AnnotationConfigWebApplicationContext context;
    static MockMvc mvc;
    static String hash;
    static final ObjectMapper JSON = new ObjectMapper();

    static void verifyTarget() throws SQLException {
        if (!DB.isRunning() || !DB.getDockerImageName().equals(QaMariaDbSupport.IMAGE)
                || !DB.getContainerInfo().getConfig().getImage().equals(QaMariaDbSupport.IMAGE)
                || !SCHEMA.matches("moneylens_qa_[0-9a-f]{32}")) {
            throw new SQLException("Unverified QA container");
        }
        QaMariaDbSupport.validateTarget(DB.getJdbcUrl(), DB.getHost(), DB.getMappedPort(3306), SCHEMA);
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({AuthController.class, AuthService.class, UserRepository.class, JwtService.class,
            JwtConfig.class, SecurityConfig.class, SessionFoundationConfig.class, SessionMode.Config.class,
            AuthRateLimitConfig.class, AuthRequestBodyAdvice.class, AuthExceptionHandler.class})
    static class Config {
        @Bean DataSource dataSource() { return source; }
        @Bean JdbcTemplate jdbcTemplate(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean DataSourceTransactionManager transactionManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }
        @Bean Probe probe() { return new Probe(); }
    }

    @RestController
    static class Probe {
        @GetMapping("/qa/protected")
        String protectedResource() { return "ok"; }
    }

    @BeforeAll
    static void init() {
        source = new SessionQaDataSource() {
            @Override protected Connection openVerifiedConnection() throws SQLException {
                verifyTarget();
                if (unavailable.get()) throw new SQLException("Synthetic QA outage");
                return QaMariaDbSupport.connect(DB, SCHEMA);
            }
        };
        jdbc = new JdbcTemplate(source);
        new ResourceDatabasePopulator(
                new ClassPathResource("qa/auth-users-contract.sql"),
                new ClassPathResource("qa/session-login-schema.sql")).execute(source);
        hash = new BCryptPasswordEncoder(4).encode("QaPassword123!");
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                "moneylens.auth.session-qa-enabled=true",
                "moneylens.auth.rate-limit.refresh-limit=50",
                "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "moneylens.jwt.issuer=moneylens-backend",
                "moneylens.jwt.access-token-minutes=30");
        context.register(Config.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterAll
    static void close() {
        if (context != null) context.close();
    }

    @BeforeEach
    void clean() {
        unavailable.set(false);
        jdbc.update("DELETE FROM auth_refresh_tokens");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO users(user_id,full_name,email,password_hash) VALUES (1,'QA','qa@example.com',?)",
                hash);
    }

    private JsonNode loginViaHttp() throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .contentType("application/json")
                        .content("{\"email\":\"qa@example.com\",\"password\":\"QaPassword123!\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    private MvcResult postRefresh(String refreshToken) throws Exception {
        return mvc.perform(post("/api/auth/refresh")
                        .contentType("application/json")
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andReturn();
    }

    private void assertSanitized401(MvcResult res, String secret) throws Exception {
        assertEquals(401, res.getResponse().getStatus());
        String cacheControl = res.getResponse().getHeader("Cache-Control");
        assertNotNull(cacheControl);
        assertTrue(cacheControl.contains("no-store"), cacheControl);
        String body = res.getResponse().getContentAsString();
        JsonNode json = JSON.readTree(body);
        assertEquals(401, json.get("status").asInt());
        assertEquals("Unauthorized", json.get("error").asText());
        assertEquals("/api/auth/refresh", json.get("path").asText());
        for (String forbidden : List.of("message", "trace", "exception", "errors", "accessToken", "refreshToken")) {
            assertFalse(json.has(forbidden), forbidden);
        }
        if (secret != null) {
            assertFalse(body.contains(secret));
        }
    }

    @Test
    void refreshRotatesTokenIssuesSidJwtAndRetiresOldToken() throws Exception {
        JsonNode login = loginViaHttp();
        String oldAccess = login.get("accessToken").asText();
        String oldRefresh = login.get("refreshToken").asText();
        String oldSid = context.getBean(JwtDecoder.class).decode(oldAccess).getClaimAsString("sid");

        // Call refresh WITHOUT Authorization Bearer header.
        MvcResult refreshed = mvc.perform(post("/api/auth/refresh")
                        .contentType("application/json")
                        .content("{\"refreshToken\":\"" + oldRefresh + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(1800))
                .andExpect(jsonPath("$.refreshExpiresIn").value(604800))
                .andReturn();

        JsonNode body = JSON.readTree(refreshed.getResponse().getContentAsString());
        assertEquals(5, body.size());
        String newAccess = body.get("accessToken").asText();
        String newRefresh = body.get("refreshToken").asText();
        assertNotEquals(oldRefresh, newRefresh);

        var decoded = context.getBean(JwtDecoder.class).decode(newAccess);
        assertEquals("1", decoded.getSubject());
        assertEquals("moneylens-backend", decoded.getClaimAsString("iss"));
        assertEquals(oldSid, decoded.getClaimAsString("sid"));
        assertEquals(0L, ((Number) decoded.getClaim("auth_version")).longValue());
        assertEquals(1800, Duration.between(decoded.getIssuedAt(), decoded.getExpiresAt()).getSeconds());

        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + newAccess))
                .andExpect(status().isOk());

        assertEquals(1L, jdbc.queryForObject("SELECT current_generation FROM auth_sessions", Long.class));
        assertNotNull(jdbc.queryForObject("SELECT used_at FROM auth_refresh_tokens WHERE generation=0", Timestamp.class));
        assertArrayEquals(SessionSecrets.digest(newRefresh),
                jdbc.queryForObject("SELECT token_hash FROM auth_refresh_tokens WHERE generation=1", byte[].class));
    }

    @Test
    void reuseRevokesFamilyAndRejectsSuccessorRefreshAndAccessJwt() throws Exception {
        JsonNode login = loginViaHttp();
        String token0 = login.get("refreshToken").asText();

        JsonNode rot1 = JSON.readTree(postRefresh(token0).getResponse().getContentAsString());
        String token1 = rot1.get("refreshToken").asText();
        String access1 = rot1.get("accessToken").asText();

        // Reuse spent token0 -> 401 and family revoked (REQUIRES_NEW committed despite 401 exception).
        assertSanitized401(postRefresh(token0), token0);
        assertNotNull(jdbc.queryForObject("SELECT revoked_at FROM auth_sessions", Timestamp.class));

        // Successor refresh token1 and access JWT must both be rejected.
        assertSanitized401(postRefresh(token1), token1);
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + access1))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidAndReusedResponsesAreIndistinguishableOracleFree401() throws Exception {
        JsonNode login = loginViaHttp();
        String token0 = login.get("refreshToken").asText();
        postRefresh(token0);

        MvcResult malformed = postRefresh("not-a-valid-token");
        MvcResult unknown = postRefresh(new SessionSecrets().newRefreshToken());
        MvcResult reused = postRefresh(token0);

        assertSanitized401(malformed, "not-a-valid-token");
        assertSanitized401(unknown, null);
        assertSanitized401(reused, token0);

        JsonNode j1 = JSON.readTree(malformed.getResponse().getContentAsString());
        JsonNode j2 = JSON.readTree(unknown.getResponse().getContentAsString());
        JsonNode j3 = JSON.readTree(reused.getResponse().getContentAsString());
        assertEquals(j1.get("status"), j2.get("status"));
        assertEquals(j2.get("status"), j3.get("status"));
        assertEquals(j1.get("error"), j2.get("error"));
        assertEquals(j2.get("error"), j3.get("error"));
        assertEquals(j1.get("path"), j2.get("path"));
        assertEquals(j2.get("path"), j3.get("path"));
    }

    @Test
    void concurrentRefreshAdmitsAtMostOneWinnerAndRevokesOnRace() throws Exception {
        JsonNode login = loginViaHttp();
        String token0 = login.get("refreshToken").asText();

        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            Callable<MvcResult> task = () -> {
                gate.await();
                return postRefresh(token0);
            };
            var f1 = pool.submit(task);
            var f2 = pool.submit(task);
            gate.countDown();
            MvcResult r1 = f1.get(30, TimeUnit.SECONDS);
            MvcResult r2 = f2.get(30, TimeUnit.SECONDS);

            List<Integer> statuses = new ArrayList<>(List.of(r1.getResponse().getStatus(), r2.getResponse().getStatus()));
            Collections.sort(statuses);
            assertEquals(List.of(200, 401), statuses);

            String winnerBody = r1.getResponse().getStatus() == 200
                    ? r1.getResponse().getContentAsString()
                    : r2.getResponse().getContentAsString();
            String winnerToken = JSON.readTree(winnerBody).get("refreshToken").asText();
            assertNotNull(jdbc.queryForObject("SELECT revoked_at FROM auth_sessions", Timestamp.class));
            assertSanitized401(postRefresh(winnerToken), winnerToken);
        }
    }

    @Test
    void expiredIdleAndAbsoluteSessionsRejectAndActiveRotationClampsToAbsolute() throws Exception {
        // 1. Clamping near absolute expiry (3600s remaining < 7 days idle)
        JsonNode login = loginViaHttp();
        String token0 = login.get("refreshToken").asText();
        jdbc.update("UPDATE auth_sessions SET absolute_expires_at=DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 3600 SECOND), "
                + "expires_at=DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 3600 SECOND)");
        jdbc.update("UPDATE auth_refresh_tokens SET expires_at=DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 3600 SECOND)");
        MvcResult clampedRes = postRefresh(token0);
        assertEquals(200, clampedRes.getResponse().getStatus());
        JsonNode clampedJson = JSON.readTree(clampedRes.getResponse().getContentAsString());
        long clampedSeconds = clampedJson.get("refreshExpiresIn").asLong();
        assertTrue(clampedSeconds > 3500 && clampedSeconds <= 3600, "Expected clamped seconds, got " + clampedSeconds);

        // 2. Expired token -> 401 (keep created_at < expires_at per chk_auth_refresh_dates)
        String token1 = clampedJson.get("refreshToken").asText();
        jdbc.update("UPDATE auth_refresh_tokens SET created_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 10 SECOND), "
                + "expires_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 SECOND) WHERE generation=1");
        assertSanitized401(postRefresh(token1), token1);

        // 3. Expired session idle -> 401 (keep created_at < expires_at <= absolute_expires_at)
        jdbc.update("UPDATE auth_refresh_tokens SET expires_at=DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 600 SECOND) WHERE generation=1");
        jdbc.update("UPDATE auth_sessions SET created_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 10 SECOND), "
                + "expires_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 SECOND)");
        assertSanitized401(postRefresh(token1), token1);

        // 4. Expired absolute timeout -> 401
        jdbc.update("UPDATE auth_sessions SET absolute_expires_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 SECOND)");
        assertSanitized401(postRefresh(token1), token1);
    }

    @Test
    void lockedDeletedAndAuthVersionMismatchAreRejectedWithoutNewTokens() throws Exception {
        for (String state : List.of("LOCKED", "DELETED")) {
            jdbc.update("DELETE FROM auth_refresh_tokens");
            jdbc.update("DELETE FROM auth_sessions");
            jdbc.update("UPDATE users SET account_status='ACTIVE', auth_version=0 WHERE user_id=1");
            String refreshToken = loginViaHttp().get("refreshToken").asText();
            jdbc.update("UPDATE users SET account_status=? WHERE user_id=1", state);
            assertSanitized401(postRefresh(refreshToken), refreshToken);
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens", Integer.class));
        }

        jdbc.update("DELETE FROM auth_refresh_tokens");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("UPDATE users SET account_status='ACTIVE', auth_version=0 WHERE user_id=1");
        String refreshToken = loginViaHttp().get("refreshToken").asText();
        jdbc.update("UPDATE users SET auth_version=1 WHERE user_id=1");
        assertSanitized401(postRefresh(refreshToken), refreshToken);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens", Integer.class));
    }

    @Test
    void unavailableDatabaseFailsClosedWithSanitized500AndLogsNoTokensOrHashes() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            JsonNode login = loginViaHttp();
            String oldRefresh = login.get("refreshToken").asText();
            String oldHash = HexFormat.of().formatHex(SessionSecrets.digest(oldRefresh));

            JsonNode rot = JSON.readTree(postRefresh(oldRefresh).getResponse().getContentAsString());
            String newRefresh = rot.get("refreshToken").asText();
            String newAccess = rot.get("accessToken").asText();
            String newHash = HexFormat.of().formatHex(SessionSecrets.digest(newRefresh));

            assertSanitized401(postRefresh(oldRefresh), oldRefresh);

            unavailable.set(true);
            try {
                MvcResult outage = postRefresh(newRefresh);
                assertEquals(500, outage.getResponse().getStatus());
                String outageBody = outage.getResponse().getContentAsString();
                JsonNode outageJson = JSON.readTree(outageBody);
                assertEquals(500, outageJson.get("status").asInt());
                assertEquals("/api/auth/refresh", outageJson.get("path").asText());
                assertFalse(outageJson.has("accessToken"));
                assertFalse(outageJson.has("refreshToken"));
                assertFalse(outageJson.has("message"));
                assertFalse(outageBody.contains(newRefresh));
                assertFalse(outageBody.contains("SQLException"));
            } finally {
                unavailable.set(false);
            }

            StringBuilder logs = new StringBuilder();
            for (ILoggingEvent event : appender.list) {
                logs.append(event.getFormattedMessage());
                if (event.getThrowableProxy() != null) {
                    logs.append(ThrowableProxyUtil.asString(event.getThrowableProxy()));
                }
            }
            for (String secret : List.of(oldRefresh, newRefresh, newAccess, oldHash, newHash)) {
                assertFalse(logs.toString().contains(secret), "Secret leaked into logs");
            }
        } finally {
            root.detachAppender(appender);
            appender.stop();
        }
    }
}
