package com.moneylens.backend.auth.session;

import com.moneylens.backend.auth.AuthController;
import com.moneylens.backend.auth.AuthService;
import com.moneylens.backend.auth.JwtService;
import com.moneylens.backend.auth.dto.LoginRequest;
import com.moneylens.backend.auth.google.GoogleAuthProperties;
import com.moneylens.backend.auth.google.GoogleIdTokenClaims;
import com.moneylens.backend.auth.google.GoogleTokenVerifier;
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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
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
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@EnabledIfSystemProperty(named = "moneylens.session.login.qa", matches = "true")
class GoogleSessionQaMariaDbTest {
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
            .withDatabaseName(SCHEMA).withUsername("qa_google_session")
            .withPassword(UUID.randomUUID().toString()).withReuse(false);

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
    @Import({
            AuthController.class, AuthService.class, UserRepository.class, JwtService.class,
            JwtConfig.class, SecurityConfig.class, SessionFoundationConfig.class, SessionMode.Config.class,
            AuthRateLimitConfig.class, AuthExceptionHandler.class, AuthRequestBodyAdvice.class
    })
    static class Config {
        @Bean DataSource dataSource() { return source; }
        @Bean JdbcTemplate jdbcTemplate(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean DataSourceTransactionManager transactionManager(DataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean GoogleAuthProperties googleAuthProperties() {
            var props = new GoogleAuthProperties();
            props.setEnabled(true);
            props.setClientId("qa-web-client-id.apps.googleusercontent.com");
            return props;
        }
        @Bean GoogleTokenVerifier googleTokenVerifier() {
            return idToken -> switch (idToken) {
                case "tok-new-google" -> new GoogleIdTokenClaims("sub-google-new", "google.new@example.com", true, "Google New", null);
                case "tok-existing-google" -> new GoogleIdTokenClaims("sub-google-existing", "google.existing@example.com", true, "Google Existing", null);
                case "tok-local-collision" -> new GoogleIdTokenClaims("sub-google-collision", "local@example.com", true, "Collision User", null);
                case "tok-locked-google" -> new GoogleIdTokenClaims("sub-google-locked", "google.locked@example.com", true, "Locked Google", null);
                default -> throw new ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED, "Invalid Google token");
            };
        }
        @Bean Probe probe() { return new Probe(); }
    }

    @RestController
    static class Probe {
        @GetMapping("/qa/protected") String protectedResource() { return "ok"; }
    }

    @BeforeAll
    static void init() {
        source = new SessionQaDataSource() {
            @Override protected Connection openVerifiedConnection() throws SQLException {
                verifyTarget();
                return QaMariaDbSupport.connect(DB, SCHEMA);
            }
        };
        jdbc = new JdbcTemplate(source);
        new ResourceDatabasePopulator(
                new ClassPathResource("qa/auth-users-contract.sql"),
                new ClassPathResource("qa/session-login-schema.sql")
        ).execute(source);
        hash = new BCryptPasswordEncoder(4).encode("QaPassword123!");
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                "moneylens.auth.session-qa-enabled=true",
                "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "moneylens.jwt.issuer=moneylens-backend",
                "moneylens.jwt.access-token-minutes=30",
                "moneylens.auth.rate-limit.login-limit=500",
                "moneylens.auth.rate-limit.refresh-limit=500",
                "moneylens.auth.rate-limit.logout-limit=500",
                "moneylens.auth.rate-limit.logout-all-limit=500");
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
        jdbc.update("DELETE FROM auth_refresh_tokens");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO users(user_id,full_name,email,password_hash,auth_provider,google_id,account_status) VALUES (1,'Local User','local@example.com',?,'LOCAL',NULL,'ACTIVE')", hash);
        jdbc.update("INSERT INTO users(user_id,full_name,email,password_hash,auth_provider,google_id,account_status) VALUES (2,'Google Existing','google.existing@example.com',NULL,'GOOGLE','sub-google-existing','ACTIVE')", new Object[0]);
        jdbc.update("INSERT INTO users(user_id,full_name,email,password_hash,auth_provider,google_id,account_status) VALUES (3,'Locked Google','google.locked@example.com',NULL,'GOOGLE','sub-google-locked','LOCKED')", new Object[0]);
    }

    private JsonNode postJson(String uri, String body, int expectedStatus) throws Exception {
        MvcResult result = mvc.perform(post(uri).contentType("application/json").content(body))
                .andExpect(status().is(expectedStatus))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();
        String content = result.getResponse().getContentAsString();
        return content.isBlank() ? null : JSON.readTree(content);
    }

    @Test
    void googleNewAndExistingLoginCreateIndependentSessionsAndRotateRefreshTokens() throws Exception {
        // 1. New GOOGLE user login
        JsonNode created = postJson("/api/auth/google", "{\"idToken\":\"tok-new-google\"}", 200);
        long newUserId = created.get("userId").asLong();
        String access1 = created.get("accessToken").asText();
        String refresh1 = created.get("refreshToken").asText();
        assertTrue(newUserId > 0);
        assertEquals("google.new@example.com", created.get("email").asText());
        assertEquals("Bearer", created.get("tokenType").asText());
        assertEquals(1800L, created.get("expiresIn").asLong());
        assertEquals(604800L, created.get("refreshExpiresIn").asLong());

        // DB verification: GOOGLE provider, NULL password_hash, matching google_id
        var provider = jdbc.queryForObject("SELECT auth_provider FROM users WHERE user_id=?", String.class, newUserId);
        var pwHash = jdbc.queryForObject("SELECT password_hash FROM users WHERE user_id=?", String.class, newUserId);
        var googleId = jdbc.queryForObject("SELECT google_id FROM users WHERE user_id=?", String.class, newUserId);
        assertEquals("GOOGLE", provider);
        assertNull(pwHash);
        assertEquals("sub-google-new", googleId);

        // Session-bound JWT claims
        var jwt = context.getBean(JwtDecoder.class).decode(access1);
        assertEquals(Long.toString(newUserId), jwt.getSubject());
        byte[] sid = SessionIdCodec.decode(jwt.getClaimAsString("sid"));
        assertEquals(16, sid.length);
        assertEquals(0L, ((Number) jwt.getClaim("auth_version")).longValue());
        assertArrayEquals(SessionSecrets.digest(refresh1),
                jdbc.queryForObject("SELECT token_hash FROM auth_refresh_tokens WHERE session_id=?", byte[].class, sid));

        // Access protected endpoint succeeds
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + access1))
                .andExpect(status().isOk());

        // 2. Refresh GOOGLE session -> rotates token
        JsonNode refreshed = postJson("/api/auth/refresh", "{\"refreshToken\":\"" + refresh1 + "\"}", 200);
        String access2 = refreshed.get("accessToken").asText();
        String refresh2 = refreshed.get("refreshToken").asText();
        assertFalse(access2.isBlank());
        assertEquals(Long.toString(newUserId), context.getBean(JwtDecoder.class).decode(access2).getSubject());
        assertNotEquals(refresh1, refresh2);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens WHERE session_id=?", Integer.class, sid));
        assertNotNull(jdbc.queryForObject("SELECT used_at FROM auth_refresh_tokens WHERE session_id=? AND generation=0", Timestamp.class, sid));

        // New access token works
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + access2))
                .andExpect(status().isOk());

        // 3. Reuse of old refresh token (refresh1) must fail 401 and revoke session family!
        postJson("/api/auth/refresh", "{\"refreshToken\":\"" + refresh1 + "\"}", 401);
        assertNotNull(jdbc.queryForObject("SELECT revoked_at FROM auth_sessions WHERE session_id=?", Timestamp.class, sid));
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + access2))
                .andExpect(status().isUnauthorized());
        postJson("/api/auth/refresh", "{\"refreshToken\":\"" + refresh2 + "\"}", 401);

        // 4. Re-login same existing GOOGLE user does NOT duplicate user row and creates fresh session
        JsonNode existing = postJson("/api/auth/google", "{\"idToken\":\"tok-existing-google\"}", 200);
        assertEquals(2L, existing.get("userId").asLong());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email='google.existing@example.com'", Integer.class));
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + existing.get("accessToken").asText()))
                .andExpect(status().isOk());
    }

    @Test
    void googleLogoutRevokesOnlyTargetSessionAndLogoutAllBumpsAuthVersion() throws Exception {
        JsonNode s1 = postJson("/api/auth/google", "{\"idToken\":\"tok-existing-google\"}", 200);
        JsonNode s2 = postJson("/api/auth/google", "{\"idToken\":\"tok-existing-google\"}", 200);

        String access1 = s1.get("accessToken").asText();
        String refresh1 = s1.get("refreshToken").asText();
        String access2 = s2.get("accessToken").asText();
        String refresh2 = s2.get("refreshToken").asText();

        // Logout s1 only
        mvc.perform(post("/api/auth/logout")
                        .contentType("application/json")
                        .content("{\"refreshToken\":\"" + refresh1 + "\"}"))
                .andExpect(status().isNoContent());

        // s1 access and refresh immediately rejected
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + access1))
                .andExpect(status().isUnauthorized());
        postJson("/api/auth/refresh", "{\"refreshToken\":\"" + refresh1 + "\"}", 401);

        // s2 remains valid
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + access2))
                .andExpect(status().isOk());

        // Logout-all with s2 JWT bumps auth_version and revokes all remaining sessions
        mvc.perform(post("/api/auth/logout-all")
                        .header("Authorization", "Bearer " + access2))
                .andExpect(status().isNoContent());

        assertEquals(1L, jdbc.queryForObject("SELECT auth_version FROM users WHERE user_id=2", Long.class));
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + access2))
                .andExpect(status().isUnauthorized());
        postJson("/api/auth/refresh", "{\"refreshToken\":\"" + refresh2 + "\"}", 401);
    }

    @Test
    void lockedDeletedAndLocalEmailCollisionBehaveCorrectlyWithoutCrossAccountSessionLeak() throws Exception {
        // LOCAL login succeeds and stays valid
        JsonNode localLogin = postJson("/api/auth/login",
                "{\"email\":\"local@example.com\",\"password\":\"QaPassword123!\"}", 200);
        String localAccess = localLogin.get("accessToken").asText();

        // GOOGLE login with colliding LOCAL email -> 409, zero new GOOGLE users or sessions
        int sessionsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions", Integer.class);
        postJson("/api/auth/google", "{\"idToken\":\"tok-local-collision\"}", 409);
        assertEquals(sessionsBefore, jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email='local@example.com'", Integer.class));
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + localAccess))
                .andExpect(status().isOk());

        // LOCKED GOOGLE user -> 403 on login
        postJson("/api/auth/google", "{\"idToken\":\"tok-locked-google\"}", 403);

        // Active GOOGLE session becomes rejected when account is LOCKED or DELETED
        JsonNode googleSession = postJson("/api/auth/google", "{\"idToken\":\"tok-existing-google\"}", 200);
        String googleAccess = googleSession.get("accessToken").asText();
        String googleRefresh = googleSession.get("refreshToken").asText();
        jdbc.update("UPDATE users SET account_status='LOCKED' WHERE user_id=2");
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + googleAccess))
                .andExpect(status().isUnauthorized());
        postJson("/api/auth/refresh", "{\"refreshToken\":\"" + googleRefresh + "\"}", 401);

        jdbc.update("UPDATE users SET account_status='DELETED' WHERE user_id=2");
        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + googleAccess))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentGoogleRefreshAllowsExactlyOneWinnerAndRevokesOnRace() throws Exception {
        JsonNode login = postJson("/api/auth/google", "{\"idToken\":\"tok-existing-google\"}", 200);
        String refresh = login.get("refreshToken").asText();

        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            Callable<Integer> call = () -> {
                gate.await();
                return mvc.perform(post("/api/auth/refresh")
                                .contentType("application/json")
                                .content("{\"refreshToken\":\"" + refresh + "\"}"))
                        .andReturn().getResponse().getStatus();
            };
            var f1 = pool.submit(call);
            var f2 = pool.submit(call);
            gate.countDown();
            List<Integer> statuses = new ArrayList<>(List.of(f1.get(30, TimeUnit.SECONDS), f2.get(30, TimeUnit.SECONDS)));
            Collections.sort(statuses);
            assertEquals(List.of(200, 401), statuses);
        }
    }

    @Test
    void crossProviderSessionIssuanceIsStrictlyRejected() {
        var sessionLogin = context.getBean(SessionLoginService.class);
        var localAttemptWithGoogleRow = new UserRepository.LocalUser(2L, "Google Existing", "google.existing@example.com", hash, "ACTIVE");
        assertThrows(ResponseStatusException.class, () -> sessionLogin.issue(localAttemptWithGoogleRow));

        var googleAttemptWithLocalRow = new UserRepository.GoogleUser(1L, "Local User", "local@example.com", "sub-fake", "ACTIVE");
        assertThrows(ResponseStatusException.class, () -> sessionLogin.issueGoogle(googleAttemptWithLocalRow));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions", Integer.class));
    }

    @Test
    void expiredSessionRejectsAccessAndRefreshTokens() throws Exception {
        JsonNode login = postJson("/api/auth/google", "{\"idToken\":\"tok-existing-google\"}", 200);
        String access = login.get("accessToken").asText();
        String refresh = login.get("refreshToken").asText();
        byte[] sid = SessionIdCodec.decode(context.getBean(JwtDecoder.class).decode(access).getClaimAsString("sid"));

        java.time.LocalDateTime pastCreatedUtc = java.time.LocalDateTime.ofInstant(Instant.now().minusSeconds(120), java.time.ZoneOffset.UTC);
        java.time.LocalDateTime pastExpiresUtc = java.time.LocalDateTime.ofInstant(Instant.now().minusSeconds(60), java.time.ZoneOffset.UTC);
        jdbc.update("UPDATE auth_sessions SET created_at=?, expires_at=? WHERE session_id=?",
                pastCreatedUtc, pastExpiresUtc, sid);

        mvc.perform(get("/qa/protected").header("Authorization", "Bearer " + access))
                .andExpect(status().isUnauthorized());
        postJson("/api/auth/refresh", "{\"refreshToken\":\"" + refresh + "\"}", 401);
    }
}
