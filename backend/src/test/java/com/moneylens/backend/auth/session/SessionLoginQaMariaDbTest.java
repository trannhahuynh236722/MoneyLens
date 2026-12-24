package com.moneylens.backend.auth.session;

import com.moneylens.backend.auth.*;
import com.moneylens.backend.auth.dto.*;
import com.moneylens.backend.config.*;
import com.moneylens.backend.user.UserRepository;
import com.moneylens.backend.qa.QaMariaDbSupport;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mariadb.MariaDBContainer;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@Testcontainers
@EnabledIfSystemProperty(named="moneylens.session.login.qa",matches="true")
class SessionLoginQaMariaDbTest {
    static final String SCHEMA="moneylens_qa_"+UUID.randomUUID().toString().replace("-","");
    @Container static final MariaDBContainer DB=new MariaDBContainer("mariadb:10.4.32") {
        @Override public Connection createConnection(String queryString) throws SQLException {
            verifyTarget();
            return super.createConnection(queryString);
        }
        @Override protected void waitUntilContainerStarted() {
            // Includes Testcontainers' own JDBC readiness attempts.
            try { verifyTarget(); } catch(SQLException ex) { throw new IllegalStateException(ex); }
            super.waitUntilContainerStarted();
        }
    }.withCommand("--sql-mode="+QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(SCHEMA).withUsername("qa_login")
            .withPassword(UUID.randomUUID().toString()).withReuse(false);
    static final AtomicBoolean unavailable=new AtomicBoolean();
    static SessionQaDataSource source;
    static JdbcTemplate jdbc;
    static AnnotationConfigWebApplicationContext context;
    static MockMvc mvc;
    static String hash;
    static void verifyTarget() throws SQLException {
        if (!DB.isRunning() || !DB.getDockerImageName().equals("mariadb:10.4.32")
                || !DB.getContainerInfo().getConfig().getImage().equals("mariadb:10.4.32")
                || !SCHEMA.matches("moneylens_qa_[0-9a-f]{32}"))
            throw new SQLException("Unverified QA container");
        QaMariaDbSupport.validateTarget(DB.getJdbcUrl(),DB.getHost(),DB.getMappedPort(3306),SCHEMA);
    }
    @Configuration @EnableWebMvc @EnableWebSecurity
    @Import({AuthController.class,AuthService.class,UserRepository.class,JwtService.class,
        JwtConfig.class,SecurityConfig.class,SessionFoundationConfig.class,SessionMode.Config.class,
        com.moneylens.backend.auth.security.AuthExceptionHandler.class})
    static class Config {
        @Bean DataSource dataSource() { return source; }
        @Bean JdbcTemplate jdbcTemplate(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean DataSourceTransactionManager transactionManager(DataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean Probe probe() { return new Probe(); }
    }
    @RestController static class Probe {
        @GetMapping("/qa/protected") String protectedResource() { return "ok"; }
    }
    @BeforeAll static void init() {
        source=new SessionQaDataSource() {
            @Override protected Connection openVerifiedConnection() throws SQLException {
                verifyTarget();
                if (unavailable.get()) throw new SQLException("Synthetic QA outage");
                return QaMariaDbSupport.connect(DB,SCHEMA);
            }
        };
        jdbc=new JdbcTemplate(source);
        new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql"),
                new ClassPathResource("qa/session-login-schema.sql")).execute(source);
        hash=new BCryptPasswordEncoder(4).encode("QaPassword123!");
        context=new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
            "moneylens.auth.session-qa-enabled=true",
            "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "moneylens.jwt.issuer=moneylens-backend","moneylens.jwt.access-token-minutes=30");
        context.register(Config.class); context.refresh();
        mvc=MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain",Filter.class)).build();
    }
    @AfterAll static void close() { if(context!=null) context.close(); }
    @BeforeEach void clean() {
        unavailable.set(false);
        jdbc.update("DELETE FROM auth_refresh_tokens"); jdbc.update("DELETE FROM auth_sessions"); jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO users(user_id,full_name,email,password_hash) VALUES (1,'QA','qa@example.com',?)",hash);
        jdbc.update("INSERT INTO users(user_id,full_name,email,password_hash) VALUES (2,'Other','other@example.com',?)",hash);
    }
    AuthService auth() { return context.getBean(AuthService.class); }
    LoginResponse login() { return auth().login(new LoginRequest(" QA@EXAMPLE.COM ","QaPassword123!")); }
    UserRepository.LocalUser snapshot() { return context.getBean(UserRepository.class).findLocalUserByEmail("qa@example.com").orElseThrow(); }
    void rejected(String token) throws Exception {
        mvc.perform(get("/qa/protected").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
    }
    @Test void loginCommitsClaimsAndHttpSecurityUsesSessionDecoder() throws Exception {
        var r=login();
        var jwt=context.getBean(JwtDecoder.class).decode(r.accessToken());
        assertEquals("1",jwt.getSubject()); assertEquals("moneylens-backend",jwt.getClaimAsString("iss"));
        assertNotNull(jwt.getIssuedAt()); assertEquals(1800,Duration.between(jwt.getIssuedAt(),jwt.getExpiresAt()).getSeconds());
        assertEquals(16,SessionIdCodec.decode(jwt.getClaimAsString("sid")).length);
        assertEquals(0,((Number)jwt.getClaim("auth_version")).longValue());
        assertEquals(1800,r.expiresIn()); assertEquals(604800,r.refreshExpiresIn());
        assertArrayEquals(SessionSecrets.digest(r.refreshToken()),jdbc.queryForObject("SELECT token_hash FROM auth_refresh_tokens",byte[].class));
        mvc.perform(get("/qa/protected").header("Authorization","Bearer "+r.accessToken())).andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").contentType("application/json")
            .content("{\"email\":\"qa@example.com\",\"password\":\"QaPassword123!\"}"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")))
            .andExpect(jsonPath("$.refreshToken").isString())
            .andExpect(jsonPath("$.accessToken").isString());
        assertFalse(r.toString().contains(r.accessToken())); assertFalse(r.toString().contains(r.refreshToken()));
    }
    @Test void lockedEmailRecheckRejectsStaleSnapshotWithoutWrites() {
        var user=snapshot();
        jdbc.update("UPDATE users SET email='changed@example.com' WHERE user_id=1");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->context.getBean(SessionLoginService.class).issue(user));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens",Integer.class));
    }
    @Test void changedPasswordProviderAndDeletedUserRejectStaleSnapshot() {
        var user=snapshot(); var issue=context.getBean(SessionLoginService.class);
        jdbc.update("UPDATE users SET password_hash='changed' WHERE user_id=1");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->issue.issue(user));
        jdbc.update("UPDATE users SET password_hash=?,auth_provider='GOOGLE' WHERE user_id=1",hash);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->issue.issue(user));
        jdbc.update("DELETE FROM users WHERE user_id=1");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->issue.issue(user));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions",Integer.class));
    }
    @Test void lockedAndDeletedRejectLoginAndAlreadyIssuedJwt() throws Exception {
        for(String state:List.of("LOCKED","DELETED")) {
            jdbc.update("UPDATE users SET account_status='ACTIVE' WHERE user_id=1");
            var r=login(); var user=snapshot();
            jdbc.update("UPDATE users SET account_status=? WHERE user_id=1",state);
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->login());
            assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->context.getBean(SessionLoginService.class).issue(user));
            rejected(r.accessToken());
        }
    }
    @Test void revokedVersionMismatchAndCrossAccountClaimsFailClosed() throws Exception {
        var a=login(); var b=login();
        byte[] id=SessionIdCodec.decode(context.getBean(JwtDecoder.class).decode(a.accessToken()).getClaimAsString("sid"));
        var forged=context.getBean(JwtService.class).generateAccessToken(2,id,0);
        rejected(forged);
        jdbc.update("UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE session_id=?",id);
        rejected(a.accessToken());
        mvc.perform(get("/qa/protected").header("Authorization","Bearer "+b.accessToken())).andExpect(status().isOk());
        jdbc.update("UPDATE users SET auth_version=1 WHERE user_id=1"); rejected(b.accessToken());
    }
    @Test void signingAndInsertFailuresRollbackBothTables() {
        var signer=mock(JwtService.class);
        when(signer.generateAccessToken(eq(1L),any(byte[].class),eq(0L))).thenThrow(new IllegalStateException("QA signing failure"));
        var issue=new SessionLoginService(jdbc,new DataSourceTransactionManager(source),new SessionSecrets(),
            new SessionRepository(jdbc),new RefreshTokenRepository(jdbc),signer,Clock.systemUTC(),Duration.ofDays(7),Duration.ofDays(30));
        assertThrows(IllegalStateException.class,()->issue.issue(snapshot()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions",Integer.class));
        var tokens=mock(RefreshTokenRepository.class);
        when(tokens.create(any(byte[].class),anyLong(),anyString(),any(),any())).thenThrow(new org.springframework.dao.DataIntegrityViolationException("QA insert failure"));
        var issue2=new SessionLoginService(jdbc,new DataSourceTransactionManager(source),new SessionSecrets(),
            new SessionRepository(jdbc),tokens,signer,Clock.systemUTC(),Duration.ofDays(7),Duration.ofDays(30));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->issue2.issue(snapshot()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens",Integer.class));
        verify(signer,times(1)).generateAccessToken(eq(1L),any(byte[].class),eq(0L));
    }
    @Test void unavailableDatabaseRejectsJwtAndLoginWithoutLegacyFallback() throws Exception {
        var r=login(); unavailable.set(true);
        try {
            rejected(r.accessToken());
            assertThrows(org.springframework.dao.DataAccessException.class,()->login());
            mvc.perform(post("/api/auth/login").contentType("application/json")
                .content("{\"email\":\"qa@example.com\",\"password\":\"QaPassword123!\"}"))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.accessToken").doesNotExist());
        } finally { unavailable.set(false); }
    }
    String signed(String issuer,Instant issued,Instant expires,String sid) {
        var claims=JwtClaimsSet.builder().issuer(issuer).subject("1").claim("auth_version",0L);
        if(issued!=null) claims.issuedAt(issued);
        if(expires!=null) claims.expiresAt(expires);
        if(sid!=null) claims.claim("sid",sid);
        return context.getBean(JwtEncoder.class).encode(JwtEncoderParameters.from(
            JwsHeader.with(MacAlgorithm.HS256).build(),claims.build())).getTokenValue();
    }
    @Test void legacySignatureIssuerAndRequiredTimeClaimsAreRejected() throws Exception {
        var r=login(); var now=Instant.now();
        String sid=context.getBean(JwtDecoder.class).decode(r.accessToken()).getClaimAsString("sid");
        rejected(context.getBean(JwtService.class).generateAccessToken(1));
        rejected(signed("wrong",now,now.plusSeconds(60),sid));
        rejected(signed("moneylens-backend",null,now.plusSeconds(60),sid));
        rejected(signed("moneylens-backend",now,null,sid));
        rejected(signed("moneylens-backend",now.plusSeconds(300),now.plusSeconds(600),sid));
        rejected(signed("moneylens-backend",now.minusSeconds(100),now.minusSeconds(1),sid));
        String[] parts=r.accessToken().split("\\.");
        parts[2]=(parts[2].startsWith("A")?"B":"A")+parts[2].substring(1);
        rejected(String.join(".",parts));
    }
    @Test void simultaneousLoginsCreateIndependentSessions() throws Exception {
        try(var pool=Executors.newFixedThreadPool(2)) {
            var gate=new CountDownLatch(1);
            var a=pool.submit(()->{gate.await();return login();});
            var b=pool.submit(()->{gate.await();return login();});
            gate.countDown();
            var x=a.get(30,TimeUnit.SECONDS); var y=b.get(30,TimeUnit.SECONDS);
            assertNotEquals(x.refreshToken(),y.refreshToken());
            var decoder=context.getBean(JwtDecoder.class);
            assertNotEquals(decoder.decode(x.accessToken()).getClaimAsString("sid"),decoder.decode(y.accessToken()).getClaimAsString("sid"));
            assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions",Integer.class));
            assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens",Integer.class));
        }
    }
}
