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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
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
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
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
@EnabledIfSystemProperty(named = "moneylens.logout.http.qa", matches = "true")
class LogoutHttpQaMariaDbTest {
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
            .withDatabaseName(SCHEMA).withUsername("qa_logout")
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
                "moneylens.auth.rate-limit.login-limit=100",
                "moneylens.auth.rate-limit.refresh-limit=100",
                "moneylens.auth.rate-limit.logout-limit=100",
                "moneylens.auth.rate-limit.logout-all-limit=100",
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
        jdbc.update("INSERT INTO users(user_id,full_name,email,password_hash) VALUES (1,'User One','user1@example.com',?)", hash);
        jdbc.update("INSERT INTO users(user_id,full_name,email,password_hash) VALUES (2,'User Two','user2@example.com',?)", hash);
    }

    private JsonNode login(String email) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/login")
                        .contentType("application/json")
                        .content("{\"email\":\"" + email + "\",\"password\":\"QaPassword123!\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    private MvcResult postLogout(String refreshToken) throws Exception {
        return mvc.perform(post("/api/auth/logout")
                        .contentType("application/json")
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andReturn();
    }

    private MvcResult postRefresh(String refreshToken) throws Exception {
        return mvc.perform(post("/api/auth/refresh")
                        .contentType("application/json")
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andReturn();
    }

    private MvcResult postLogoutAll(String accessToken) throws Exception {
        var builder = post("/api/auth/logout-all");
        if (accessToken != null) {
            builder.header("Authorization", "Bearer " + accessToken);
        }
        return mvc.perform(builder).andReturn();
    }

    private void assertSanitized401(MvcResult res, String expectedPath, String secret) throws Exception {
        assertEquals(401, res.getResponse().getStatus());
        String cacheControl = res.getResponse().getHeader("Cache-Control");
        assertNotNull(cacheControl);
        assertTrue(cacheControl.contains("no-store"), cacheControl);
        String body = res.getResponse().getContentAsString();
        if (!body.isEmpty()) {
            JsonNode json = JSON.readTree(body);
            assertEquals(401, json.get("status").asInt());
            assertEquals("Unauthorized", json.get("error").asText());
            assertEquals(expectedPath, json.get("path").asText());
            for (String forbidden : List.of("message", "trace", "exception", "errors", "accessToken", "refreshToken")) {
                assertFalse(json.has(forbidden), forbidden);
            }
        }
        if (secret != null) {
            assertFalse(body.contains(secret));
        }
    }

    private static JsonNode jwtClaims(String accessToken) throws Exception {
        String[] parts = accessToken.split("\\.");
        return JSON.readTree(java.util.Base64.getUrlDecoder().decode(parts[1]));
    }

    @Test
    void logoutCurrentRevokesOnlyTargetSessionWithoutBearerAndPreservesOtherSessions() throws Exception {
        JsonNode sessionA = login("user1@example.com");
        JsonNode sessionB = login("user1@example.com");
        JsonNode user2Session = login("user2@example.com");
        byte[] sidA = SessionIdCodec.decode(context.getBean(JwtDecoder.class)
                .decode(sessionA.get("accessToken").asText()).getClaimAsString("sid"));

        // Logout A WITHOUT Bearer header (works even when access JWT has expired).
        mvc.perform(post("/api/auth/logout")
                        .contentType("application/json")
                        .content("{\"refreshToken\":\"" + sessionA.get("refreshToken").asText() + "\"}"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(content().string(""));

        // A's JWT and refresh token are rejected.
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + sessionA.get("accessToken").asText()))
                .andExpect(status().isUnauthorized());
        assertSanitized401(postRefresh(sessionA.get("refreshToken").asText()),
                "/api/auth/refresh", sessionA.get("refreshToken").asText());

        // Repeated logout on A is safe, makes no DB writes, and returns uniform 401.
        Timestamp revokedBefore = jdbc.queryForObject(
                "SELECT revoked_at FROM auth_sessions WHERE session_id=?", Timestamp.class, sidA);
        assertNotNull(revokedBefore);
        assertSanitized401(postLogout(sessionA.get("refreshToken").asText()),
                "/api/auth/logout", sessionA.get("refreshToken").asText());
        assertEquals(revokedBefore, jdbc.queryForObject(
                "SELECT revoked_at FROM auth_sessions WHERE session_id=?", Timestamp.class, sidA));
        assertEquals(0L, jdbc.queryForObject("SELECT auth_version FROM users WHERE user_id=1", Long.class));

        // B (same user) and User 2 continue working normally.
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + sessionB.get("accessToken").asText()))
                .andExpect(status().isOk());
        assertEquals(200, postRefresh(sessionB.get("refreshToken").asText()).getResponse().getStatus());
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + user2Session.get("accessToken").asText()))
                .andExpect(status().isOk());
    }

    @Test
    void logoutAllRevokesAllUserSessionsBumpsAuthVersionAndIsolatesOtherUsers() throws Exception {
        JsonNode u1SessionA = login("user1@example.com");
        JsonNode u1SessionB = login("user1@example.com");
        JsonNode u2Session = login("user2@example.com");

        // Even if client passes a spoofed userId in body, authenticated JWT sub=1 controls revocation.
        mvc.perform(post("/api/auth/logout-all")
                        .header("Authorization", "Bearer " + u1SessionA.get("accessToken").asText())
                        .contentType("application/json")
                        .content("{\"userId\":2}"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(content().string(""));

        assertEquals(1L, jdbc.queryForObject("SELECT auth_version FROM users WHERE user_id=1", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT auth_version FROM users WHERE user_id=2", Long.class));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM auth_sessions WHERE user_id=1 AND revoked_at IS NULL", Integer.class));

        // All old User 1 JWTs and refresh tokens are rejected.
        for (JsonNode s : List.of(u1SessionA, u1SessionB)) {
            mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + s.get("accessToken").asText()))
                    .andExpect(status().isUnauthorized());
            assertSanitized401(postRefresh(s.get("refreshToken").asText()),
                    "/api/auth/refresh", s.get("refreshToken").asText());
            assertSanitized401(postLogout(s.get("refreshToken").asText()),
                    "/api/auth/logout", s.get("refreshToken").asText());
        }
        // Repeated logout-all with same JWT is rejected 401.
        assertSanitized401(postLogoutAll(u1SessionA.get("accessToken").asText()), "/api/auth/logout-all", null);

        // User 2 is completely unaffected.
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + u2Session.get("accessToken").asText()))
                .andExpect(status().isOk());
        assertEquals(200, postRefresh(u2Session.get("refreshToken").asText()).getResponse().getStatus());

        // User 1 can log in again with new auth_version = 1.
        JsonNode u1Fresh = login("user1@example.com");
        assertEquals(1L, ((Number) context.getBean(JwtDecoder.class)
                .decode(u1Fresh.get("accessToken").asText()).getClaim("auth_version")).longValue());
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + u1Fresh.get("accessToken").asText()))
                .andExpect(status().isOk());
    }

    @Test
    void concurrentLogoutAndRefreshNeverBothSucceed() throws Exception {
        JsonNode session = login("user1@example.com");
        String token0 = session.get("refreshToken").asText();

        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            Callable<MvcResult> logoutTask = () -> { gate.await(); return postLogout(token0); };
            Callable<MvcResult> refreshTask = () -> { gate.await(); return postRefresh(token0); };
            var fLogout = pool.submit(logoutTask);
            var fRefresh = pool.submit(refreshTask);
            gate.countDown();

            MvcResult logoutRes = fLogout.get(30, TimeUnit.SECONDS);
            MvcResult refreshRes = fRefresh.get(30, TimeUnit.SECONDS);
            int logoutStatus = logoutRes.getResponse().getStatus();
            int refreshStatus = refreshRes.getResponse().getStatus();

            assertFalse(logoutStatus == 204 && refreshStatus == 200,
                    "Both logout and refresh must not succeed");
            assertTrue(
                    (logoutStatus == 204 && refreshStatus == 401)
                            || (logoutStatus == 401 && refreshStatus == 200),
                    "Unexpected statuses: logout=" + logoutStatus + ", refresh=" + refreshStatus);

            if (logoutStatus == 204) {
                assertNotNull(jdbc.queryForObject("SELECT revoked_at FROM auth_sessions", Timestamp.class));
                mvc.perform(get("/qa/protected")
                                .header("Authorization", "Bearer " + session.get("accessToken").asText()))
                        .andExpect(status().isUnauthorized());
            } else {
                String token1 = JSON.readTree(refreshRes.getResponse().getContentAsString())
                        .get("refreshToken").asText();
                assertEquals(1L, jdbc.queryForObject("SELECT current_generation FROM auth_sessions", Long.class));
                assertEquals(204, postLogout(token1).getResponse().getStatus());
            }
        }
    }

    @Test
    void concurrentLogoutAllAndLoginMaintainConsistentVersionAndSessionRevocation() throws Exception {
        JsonNode initial = login("user1@example.com");
        String initialJwt = initial.get("accessToken").asText();

        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            Callable<MvcResult> logoutAllTask = () -> { gate.await(); return postLogoutAll(initialJwt); };
            Callable<JsonNode> loginTask = () -> { gate.await(); return login("user1@example.com"); };
            var fLogoutAll = pool.submit(logoutAllTask);
            var fLogin = pool.submit(loginTask);
            gate.countDown();

            MvcResult logoutAllRes = fLogoutAll.get(30, TimeUnit.SECONDS);
            JsonNode concurrentLogin = fLogin.get(30, TimeUnit.SECONDS);
            assertEquals(204, logoutAllRes.getResponse().getStatus());
            assertEquals(1L, jdbc.queryForObject("SELECT auth_version FROM users WHERE user_id=1", Long.class));

            // Initial session must always be revoked.
            mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + initialJwt))
                    .andExpect(status().isUnauthorized());

            // Concurrent login either ran before logout-all (version 0 -> revoked) or after (version 1 -> active).
            long concurrentVersion = jwtClaims(concurrentLogin.get("accessToken").asText())
                    .get("auth_version").asLong();
            int protectedStatus = mvc.perform(get("/qa/protected")
                            .header("Authorization", "Bearer " + concurrentLogin.get("accessToken").asText()))
                    .andReturn().getResponse().getStatus();
            if (concurrentVersion == 0L) {
                assertEquals(401, protectedStatus);
                assertSanitized401(postRefresh(concurrentLogin.get("refreshToken").asText()),
                        "/api/auth/refresh", concurrentLogin.get("refreshToken").asText());
            } else {
                assertEquals(1L, concurrentVersion);
                assertEquals(200, protectedStatus);
            }
        }
    }

    @Test
    void expiredMalformedInvalidCrossAccountAndInactiveTokensAreRejectedUniformly() throws Exception {
        JsonNode u1 = login("user1@example.com");
        JsonNode u2 = login("user2@example.com");
        String u1Refresh = u1.get("refreshToken").asText();
        String u1Access = u1.get("accessToken").asText();

        // Cross-account forged JWT (sub=2 with user1 sid) rejected on logout-all.
        byte[] sid1 = SessionIdCodec.decode(context.getBean(JwtDecoder.class)
                .decode(u1Access).getClaimAsString("sid"));
        String forged = context.getBean(JwtService.class).generateAccessToken(2, sid1, 0);
        assertSanitized401(postLogoutAll(forged), "/api/auth/logout-all", null);

        // Missing / invalid / legacy / expired Bearer JWT rejected on logout-all.
        assertSanitized401(postLogoutAll(null), "/api/auth/logout-all", null);
        assertSanitized401(postLogoutAll("not-a-jwt"), "/api/auth/logout-all", null);
        assertSanitized401(postLogoutAll(context.getBean(JwtService.class).generateAccessToken(1)),
                "/api/auth/logout-all", null);
        Instant past = Instant.now().minusSeconds(120);
        String expiredJwt = context.getBean(JwtEncoder.class).encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().issuer("moneylens-backend").subject("1")
                        .claim("sid", SessionIdCodec.encode(sid1)).claim("auth_version", 0L)
                        .issuedAt(past.minusSeconds(60)).expiresAt(past).build())).getTokenValue();
        assertSanitized401(postLogoutAll(expiredJwt), "/api/auth/logout-all", null);

        // Malformed and unknown refresh tokens on logout -> indistinguishable 401.
        MvcResult malformed = postLogout("not-a-refresh-token");
        MvcResult unknown = postLogout(new SessionSecrets().newRefreshToken());
        assertSanitized401(malformed, "/api/auth/logout", "not-a-refresh-token");
        assertSanitized401(unknown, "/api/auth/logout", null);
        assertEquals(malformed.getResponse().getContentAsString().replaceAll("\"timestamp\":\"[^\"]+\"", ""),
                unknown.getResponse().getContentAsString().replaceAll("\"timestamp\":\"[^\"]+\"", ""));

        // Spent refresh token (after rotation) rejected on logout without revoking new token.
        String u1Refreshed = JSON.readTree(postRefresh(u1Refresh).getResponse().getContentAsString())
                .get("refreshToken").asText();
        assertSanitized401(postLogout(u1Refresh), "/api/auth/logout", u1Refresh);
        MvcResult secondRefresh = postRefresh(u1Refreshed);
        assertEquals(200, secondRefresh.getResponse().getStatus());
        String u1Current = JSON.readTree(secondRefresh.getResponse().getContentAsString())
                .get("refreshToken").asText();

        // Expired refresh token rejected on logout.
        jdbc.update("UPDATE auth_refresh_tokens SET created_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 10 SECOND), "
                + "expires_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 SECOND) WHERE token_hash=?",
                SessionSecrets.digest(u1Current));
        assertSanitized401(postLogout(u1Current), "/api/auth/logout", u1Current);

        // User LOCKED / DELETED rejected on logout and logout-all.
        String u2Refresh = u2.get("refreshToken").asText();
        String u2Access = u2.get("accessToken").asText();
        for (String status : List.of("LOCKED", "DELETED")) {
            jdbc.update("UPDATE users SET account_status=? WHERE user_id=2", status);
            assertSanitized401(postLogout(u2Refresh), "/api/auth/logout", u2Refresh);
            assertSanitized401(postLogoutAll(u2Access), "/api/auth/logout-all", null);
        }
    }

    @Test
    void databaseFailureFailsClosedWithoutPartialCommitAndLogsNoSensitiveSecrets() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            JsonNode session = login("user1@example.com");
            String refresh = session.get("refreshToken").asText();
            String access = session.get("accessToken").asText();
            String refreshHash = HexFormat.of().formatHex(SessionSecrets.digest(refresh));

            byte[] accessSid = SessionIdCodec.decode(context.getBean(JwtDecoder.class)
                    .decode(access).getClaimAsString("sid"));

            // Rollback check on revokeAll when auth_sessions check fails mid-transaction.
            jdbc.execute("RENAME TABLE auth_sessions TO auth_sessions_missing_qa");
            try {
                assertThrows(org.springframework.dao.DataAccessException.class, () ->
                        context.getBean(SessionRevocationService.class).revokeAll(1L, accessSid, 0L));
            } finally {
                jdbc.execute("RENAME TABLE auth_sessions_missing_qa TO auth_sessions");
            }
            assertEquals(0L, jdbc.queryForObject("SELECT auth_version FROM users WHERE user_id=1", Long.class));

            unavailable.set(true);
            try {
                MvcResult logoutOutage = postLogout(refresh);
                assertEquals(500, logoutOutage.getResponse().getStatus());
                String logoutBody = logoutOutage.getResponse().getContentAsString();
                assertFalse(logoutBody.contains(refresh));
                assertFalse(logoutBody.contains("SQLException"));
                assertEquals("/api/auth/logout", JSON.readTree(logoutBody).get("path").asText());

                // SessionJwtValidator fails closed with 401 when DB is unavailable on logout-all.
                assertSanitized401(postLogoutAll(access), "/api/auth/logout-all", access);
            } finally {
                unavailable.set(false);
            }

            // Session remains intact after failed outage attempts, then logs out cleanly.
            assertEquals(204, postLogout(refresh).getResponse().getStatus());

            StringBuilder logs = new StringBuilder();
            for (ILoggingEvent event : appender.list) {
                logs.append(event.getFormattedMessage());
                if (event.getThrowableProxy() != null) {
                    logs.append(ThrowableProxyUtil.asString(event.getThrowableProxy()));
                }
            }
            for (String secret : Set.of(refresh, access, refreshHash)) {
                assertFalse(logs.toString().contains(secret), "Secret leaked into logs");
            }
        } finally {
            root.detachAppender(appender);
            appender.stop();
        }
    }
}
