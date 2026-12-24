package com.moneylens.backend.auth.session;

import com.moneylens.backend.qa.QaMariaDbSupport;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mariadb.MariaDBContainer;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@EnabledIfSystemProperty(named="moneylens.rotation.qa",matches="true")
class RotationHardeningMariaDbTest {
    static final String SCHEMA="moneylens_qa_"+UUID.randomUUID().toString().replace("-","");
    @Container static final MariaDBContainer DB=new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode="+QaMariaDbSupport.SQL_MODE).withDatabaseName(SCHEMA)
            .withUsername("qa_hardening").withPassword(UUID.randomUUID().toString()).withReuse(false);
    static AbstractDataSource source;
    static JdbcTemplate jdbc;
    static DataSourceTransactionManager manager;
    static final Instant BASE=Instant.parse("2026-11-23T00:00:00Z");
    final SessionSecrets secrets=new SessionSecrets();
    byte[] sid;
    String raw;
    @BeforeAll static void setup() throws Exception {
        source=new AbstractDataSource() {
            @Override public Connection getConnection() throws SQLException { return QaMariaDbSupport.connect(DB,SCHEMA); }
            @Override public Connection getConnection(String u,String p) throws SQLException { throw new SQLException("Forbidden"); }
        };
        try(var c=source.getConnection()) { assertEquals(SCHEMA,c.getCatalog()); }
        jdbc=new JdbcTemplate(source); manager=new DataSourceTransactionManager(source);
        new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).execute(source);
        String ddl=Files.readString(Path.of("docs/migrations/session-foundation/session-foundation.up.sql.proposed"));
        ddl=ddl.substring(ddl.indexOf("/*")+2,ddl.lastIndexOf("*/")).strip();
        new ResourceDatabasePopulator(new ByteArrayResource(ddl.getBytes(StandardCharsets.UTF_8))).execute(source);
    }
    @BeforeEach void init() {
        jdbc.update("DELETE FROM auth_refresh_tokens"); jdbc.update("DELETE FROM auth_sessions"); jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO users(user_id,full_name,email,auth_provider,account_status) VALUES(1,'QA','qa@example.com','LOCAL','ACTIVE')");
        sid=secrets.newSessionId(); raw=secrets.newRefreshToken();
        assertTrue(new SessionRepository(jdbc).create(sid,1,null,null,BASE,BASE.plusSeconds(100),BASE.plusSeconds(200)));
        assertTrue(new RefreshTokenRepository(jdbc).create(sid,0,raw,BASE,BASE.plusSeconds(90)));
    }
    RefreshTokenRotationService service(Instant now,Duration lifetime) {
        return new RefreshTokenRotationService(jdbc,manager,secrets,Clock.fixed(now,ZoneOffset.UTC),lifetime);
    }
    void invalidAt(Instant now) {
        assertEquals(RefreshTokenRotationService.Status.INVALID,service(now,Duration.ofSeconds(60)).rotate(raw).status());
        assertEquals(0,jdbc.queryForObject("SELECT current_generation FROM auth_sessions",Long.class));
        assertNull(jdbc.queryForObject("SELECT used_at FROM auth_refresh_tokens",Timestamp.class));
    }
    @Test void expiryBoundariesAreExclusive() {
        invalidAt(BASE.plusSeconds(90)); // token expires
        jdbc.update("UPDATE auth_refresh_tokens SET expires_at='2026-11-23 00:03:20'");
        invalidAt(BASE.plusSeconds(100)); // session expires
        jdbc.update("UPDATE auth_sessions SET expires_at=absolute_expires_at");
        invalidAt(BASE.plusSeconds(200)); // absolute and session expire together
    }
    @Test void futureTokenAndSessionCreationAreRejected() {
        jdbc.update("UPDATE auth_refresh_tokens SET created_at='2026-11-23 00:00:11'");
        invalidAt(BASE.plusSeconds(10));
        jdbc.update("UPDATE auth_refresh_tokens SET created_at='2026-11-23 00:00:00'");
        invalidAt(BASE.minusSeconds(1));
    }
    @Test void generationMismatchAndMaxAreRejected() {
        jdbc.update("UPDATE auth_sessions SET current_generation=1");
        assertEquals(RefreshTokenRotationService.Status.INVALID,service(BASE.plusSeconds(10),Duration.ofSeconds(60)).rotate(raw).status());
        jdbc.update("UPDATE auth_sessions SET current_generation=?",Long.MAX_VALUE);
        jdbc.update("UPDATE auth_refresh_tokens SET generation=?",Long.MAX_VALUE);
        assertEquals(RefreshTokenRotationService.Status.INVALID,service(BASE.plusSeconds(10),Duration.ofSeconds(60)).rotate(raw).status());
        assertEquals(Long.MAX_VALUE,jdbc.queryForObject("SELECT current_generation FROM auth_sessions",Long.class));
    }
    @Test void rollingIdleExpiryIsPersistedAndCappedAtAbsoluteExpiry() {
        var result=service(BASE.plusSeconds(10),Duration.ofSeconds(300)).rotate(raw);
        assertEquals(RefreshTokenRotationService.Status.ROTATED,result.status());
        assertEquals(BASE.plusSeconds(200),result.expiresAt());
        assertEquals(result.expiresAt(),jdbc.queryForObject("SELECT expires_at FROM auth_sessions",LocalDateTime.class).toInstant(ZoneOffset.UTC));
        assertEquals(result.expiresAt(),jdbc.queryForObject("SELECT expires_at FROM auth_refresh_tokens WHERE generation=1",LocalDateTime.class).toInstant(ZoneOffset.UTC));
        // Schema enforces absolute >= session; equality simultaneously tests both caps.
        jdbc.update("DELETE FROM auth_refresh_tokens"); jdbc.update("UPDATE auth_sessions SET current_generation=0,expires_at=absolute_expires_at");
        assertTrue(new RefreshTokenRepository(jdbc).create(sid,0,raw,BASE,BASE.plusSeconds(90)));
        var equal=service(BASE.plusSeconds(10),Duration.ofSeconds(300)).rotate(raw);
        assertEquals(BASE.plusSeconds(200),equal.expiresAt());
    }
    @Test void ambientTransactionIsRejectedAndOuterRollbackPreservesOriginalToken() {
        var outer=new TransactionTemplate(manager);
        outer.executeWithoutResult(status->{
            assertThrows(IllegalStateException.class,()->service(BASE.plusSeconds(10),Duration.ofSeconds(60)).rotate(raw));
            status.setRollbackOnly();
        });
        assertTrue(new RefreshTokenRepository(jdbc).findActive(raw,BASE.plusSeconds(10)).isPresent());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens",Integer.class));
    }
    @Test void commitThenLostResponseAndRetryRevokesFamily() {
        var s=service(BASE.plusSeconds(10),Duration.ofSeconds(60));
        var lost=s.rotate(raw); assertEquals(RefreshTokenRotationService.Status.ROTATED,lost.status());
        assertEquals(RefreshTokenRotationService.Status.REUSED,s.rotate(raw).status());
        assertNotNull(jdbc.queryForObject("SELECT revoked_at FROM auth_sessions",Timestamp.class));
        assertTrue(new RefreshTokenRepository(jdbc).findActive(lost.token(),BASE.plusSeconds(11)).isEmpty());
    }
    @Test void insertFailureRollsBackAllChanges() {
        jdbc.update("INSERT INTO auth_refresh_tokens(session_id,generation,token_hash,created_at,expires_at) VALUES(?,1,?,'2026-11-23 00:00:00','2026-11-23 00:01:30')",sid,SessionSecrets.digest(secrets.newRefreshToken()));
        assertThrows(org.springframework.dao.DuplicateKeyException.class,()->service(BASE.plusSeconds(10),Duration.ofSeconds(60)).rotate(raw));
        assertEquals(0,jdbc.queryForObject("SELECT current_generation FROM auth_sessions",Long.class));
        assertNull(jdbc.queryForObject("SELECT used_at FROM auth_refresh_tokens WHERE generation=0",Timestamp.class));
        assertEquals(BASE.plusSeconds(100),jdbc.queryForObject("SELECT expires_at FROM auth_sessions",LocalDateTime.class).toInstant(ZoneOffset.UTC));
        assertTrue(new RefreshTokenRepository(jdbc).findActive(raw,BASE.plusSeconds(10)).isPresent());
    }
    @Test void rollingIdleExtendsSessionAndTokenToNowPlusLifetime() {
        var result=service(BASE.plusSeconds(50),Duration.ofSeconds(80)).rotate(raw);
        assertEquals(RefreshTokenRotationService.Status.ROTATED,result.status());
        assertEquals(BASE.plusSeconds(130),result.expiresAt());
        assertEquals(result.expiresAt(),jdbc.queryForObject("SELECT expires_at FROM auth_sessions",LocalDateTime.class).toInstant(ZoneOffset.UTC));
        assertEquals(result.expiresAt(),jdbc.queryForObject("SELECT expires_at FROM auth_refresh_tokens WHERE generation=1",LocalDateTime.class).toInstant(ZoneOffset.UTC));
        assertTrue(new RefreshTokenRepository(jdbc).findActive(result.token(),result.expiresAt()).isEmpty());
    }
    void race(boolean revoke) throws Exception {
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var rotation=pool.submit(()->{start.await();return service(BASE.plusSeconds(10),Duration.ofSeconds(60)).rotate(raw);});
            var change=pool.submit(()->{start.await(); new TransactionTemplate(manager).executeWithoutResult(tx->{
                jdbc.queryForObject("SELECT user_id FROM users WHERE user_id=1 FOR UPDATE",Long.class);
                if(revoke) jdbc.update("UPDATE auth_sessions SET revoked_at='2026-11-23 00:00:11' WHERE session_id=?",sid);
                else jdbc.update("UPDATE users SET account_status='LOCKED' WHERE user_id=1");
            }); return true;});
            start.countDown(); var result=rotation.get(30,TimeUnit.SECONDS); assertTrue(change.get(30,TimeUnit.SECONDS));
            assertTrue(Set.of(RefreshTokenRotationService.Status.ROTATED,RefreshTokenRotationService.Status.INVALID).contains(result.status()));
            assertTrue(new SessionRepository(jdbc).findActive(sid,BASE.plusSeconds(12)).isEmpty());
            if(result.token()!=null) assertTrue(new RefreshTokenRepository(jdbc).findActive(result.token(),BASE.plusSeconds(12)).isEmpty());
        }
    }
    @Test void raceWithRevocation() throws Exception { race(true); }
    @Test void raceWithStatusChange() throws Exception { race(false); }

    @Test void applicationLogsAndExceptionTextDoNotContainSecrets() {
        var logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var appender=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start(); logger.addAppender(appender);
        try {
            var result=service(BASE.plusSeconds(10),Duration.ofSeconds(60)).rotate(raw);
            String successor=result.token();
            assertNotNull(successor);
            String oldHash=HexFormat.of().formatHex(SessionSecrets.digest(raw));
            String newHash=HexFormat.of().formatHex(SessionSecrets.digest(successor));
            assertEquals(RefreshTokenRotationService.Status.REUSED,
                    service(BASE.plusSeconds(11),Duration.ofSeconds(60)).rotate(raw).status());
            var error=assertThrows(IllegalStateException.class,()->new TransactionTemplate(manager)
                    .executeWithoutResult(tx->service(BASE.plusSeconds(11),Duration.ofSeconds(60)).rotate(raw)));
            StringBuilder captured=new StringBuilder(error.toString());
            for(var event:appender.list) {
                captured.append(event.getFormattedMessage());
                if(event.getThrowableProxy()!=null)
                    captured.append(ch.qos.logback.classic.spi.ThrowableProxyUtil.asString(event.getThrowableProxy()));
            }
            for(String secret:List.of(raw,successor,oldHash,newHash)) assertFalse(captured.toString().contains(secret));
            assertFalse(result.toString().contains(successor));
        } finally { logger.detachAppender(appender); appender.stop(); }
    }
}
