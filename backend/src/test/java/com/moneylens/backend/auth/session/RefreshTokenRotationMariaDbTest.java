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
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mariadb.MariaDBContainer;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@EnabledIfSystemProperty(named="moneylens.rotation.qa",matches="true")
class RefreshTokenRotationMariaDbTest {
    static final String SCHEMA="moneylens_qa_"+UUID.randomUUID().toString().replace("-","");
    @Container static final MariaDBContainer DB=new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode="+QaMariaDbSupport.SQL_MODE).withDatabaseName(SCHEMA)
            .withUsername("qa_rotation").withPassword(UUID.randomUUID().toString()).withReuse(false);
    static AbstractDataSource source;
    static JdbcTemplate jdbc;
    static final Instant NOW=Instant.parse("2026-11-23T00:00:00Z");
    final SessionSecrets secrets=new SessionSecrets();
    RefreshTokenRotationService service;
    byte[] sid;
    String raw;
    @BeforeAll static void setup() throws Exception {
        source=new AbstractDataSource() {
            @Override public Connection getConnection() throws SQLException { return QaMariaDbSupport.connect(DB,SCHEMA); }
            @Override public Connection getConnection(String u,String p) throws SQLException { throw new SQLException("Forbidden"); }
        };
        try(var c=source.getConnection()) { assertEquals(SCHEMA,c.getCatalog()); }
        jdbc=new JdbcTemplate(source);
        new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).execute(source);
        String ddl=Files.readString(Path.of("docs/migrations/session-foundation/session-foundation.up.sql.proposed"));
        ddl=ddl.substring(ddl.indexOf("/*")+2,ddl.lastIndexOf("*/")).strip();
        new ResourceDatabasePopulator(new ByteArrayResource(ddl.getBytes(StandardCharsets.UTF_8))).execute(source);
    }
    @BeforeEach void init() {
        jdbc.update("DELETE FROM auth_refresh_tokens"); jdbc.update("DELETE FROM auth_sessions"); jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO users(user_id,full_name,email,auth_provider,account_status) VALUES(1,'QA','qa@example.com','LOCAL','ACTIVE')");
        sid=secrets.newSessionId(); raw=secrets.newRefreshToken();
        assertTrue(new SessionRepository(jdbc).create(sid,1,null,null,NOW,NOW.plusSeconds(100),NOW.plusSeconds(200)));
        assertTrue(new RefreshTokenRepository(jdbc).create(sid,0,raw,NOW,NOW.plusSeconds(90)));
        service=new RefreshTokenRotationService(jdbc,new DataSourceTransactionManager(source),secrets,
                Clock.fixed(NOW.plusSeconds(10),ZoneOffset.UTC),Duration.ofSeconds(60));
    }
    @Test void rotatesAndReuseRevokesFamily() {
        var result=service.rotate(raw);
        assertEquals(RefreshTokenRotationService.Status.ROTATED,result.status());
        assertNotEquals(raw,result.token()); assertFalse(result.toString().contains(result.token()));
        assertTrue(new RefreshTokenRepository(jdbc).findActive(raw,NOW.plusSeconds(11)).isEmpty());
        assertTrue(new RefreshTokenRepository(jdbc).findActive(result.token(),NOW.plusSeconds(11)).isPresent());
        assertEquals(RefreshTokenRotationService.Status.REUSED,service.rotate(raw).status());
        assertTrue(new RefreshTokenRepository(jdbc).findActive(result.token(),NOW.plusSeconds(11)).isEmpty());
    }
    @Test void invalidExpiredRevokedAndInactiveAreRejected() {
        assertEquals(RefreshTokenRotationService.Status.INVALID,service.rotate(secrets.newRefreshToken()).status());
        jdbc.update("UPDATE auth_refresh_tokens SET expires_at='2026-11-23 00:00:05'");
        assertEquals(RefreshTokenRotationService.Status.INVALID,service.rotate(raw).status());
        jdbc.update("UPDATE auth_refresh_tokens SET expires_at='2026-11-23 00:01:30'");
        for(String state:List.of("LOCKED","DELETED")) {
            jdbc.update("UPDATE users SET account_status=?",state);
            assertEquals(RefreshTokenRotationService.Status.INVALID,service.rotate(raw).status());
        }
        jdbc.update("UPDATE users SET account_status='ACTIVE',auth_version=1");
        assertEquals(RefreshTokenRotationService.Status.INVALID,service.rotate(raw).status());
        jdbc.update("UPDATE users SET auth_version=0");
        jdbc.update("UPDATE auth_sessions SET revoked_at='2026-11-23 00:00:01'");
        assertEquals(RefreshTokenRotationService.Status.INVALID,service.rotate(raw).status());
    }
    @Test void simultaneousRotationHasOneWinnerAndReuseRevokesWinner() throws Exception {
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<RefreshTokenRotationService.Result> task=()->{start.await(); return service.rotate(raw);};
            var a=pool.submit(task); var b=pool.submit(task); start.countDown();
            var first=a.get(30,TimeUnit.SECONDS); var second=b.get(30,TimeUnit.SECONDS);
            assertEquals(Set.of(RefreshTokenRotationService.Status.ROTATED,RefreshTokenRotationService.Status.REUSED),
                    Set.of(first.status(),second.status()));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens WHERE generation=1",Integer.class));
            assertNotNull(jdbc.queryForObject("SELECT revoked_at FROM auth_sessions",Timestamp.class));
            String winner=first.token()!=null?first.token():second.token();
            assertTrue(new RefreshTokenRepository(jdbc).findActive(winner,NOW.plusSeconds(11)).isEmpty());
        }
    }
    @Test void duplicateKeyRollsBackConsumedTokenAndGeneration() {
        // Preinsert a later generation to force the unique(session_id,generation) conflict.
        jdbc.update("INSERT INTO auth_refresh_tokens(session_id,generation,token_hash,created_at,expires_at) VALUES(?,1,?,'2026-11-23 00:00:00','2026-11-23 00:01:30')",
                sid,SessionSecrets.digest(secrets.newRefreshToken()));
        assertThrows(org.springframework.dao.DuplicateKeyException.class,()->service.rotate(raw));
        assertEquals(0,jdbc.queryForObject("SELECT current_generation FROM auth_sessions",Long.class));
        assertNull(jdbc.queryForObject("SELECT used_at FROM auth_refresh_tokens WHERE generation=0",Timestamp.class));
        assertTrue(new RefreshTokenRepository(jdbc).findActive(raw,NOW.plusSeconds(11)).isPresent());
    }
}
