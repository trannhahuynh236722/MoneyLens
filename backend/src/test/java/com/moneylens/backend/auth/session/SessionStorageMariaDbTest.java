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
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mariadb.MariaDBContainer;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@EnabledIfSystemProperty(named="moneylens.session.storage.qa",matches="true")
class SessionStorageMariaDbTest {
    static final String SCHEMA="moneylens_qa_"+UUID.randomUUID().toString().replace("-","");
    @Container static final MariaDBContainer DB=new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode="+QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(SCHEMA).withUsername("qa_session")
            .withPassword(UUID.randomUUID().toString()).withReuse(false);
    static AbstractDataSource source;
    static JdbcTemplate jdbc;
    static SessionRepository sessions;
    static RefreshTokenRepository tokens;
    static final Instant NOW=Instant.parse("2026-11-23T00:00:00Z");
    final SessionSecrets secrets=new SessionSecrets();

    @BeforeAll static void init() throws Exception {
        source=new AbstractDataSource() {
            @Override public Connection getConnection() throws SQLException { return QaMariaDbSupport.connect(DB,SCHEMA); }
            @Override public Connection getConnection(String user,String password) throws SQLException { throw new SQLException("Forbidden"); }
        };
        // Every JDBC acquisition is guarded, including fixture, cleanup and concurrent workers.
        try (Connection c=source.getConnection()) { assertEquals(SCHEMA,c.getCatalog()); }
        jdbc=new JdbcTemplate(source);
        new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).execute(source);
        String proposal=Files.readString(Path.of("docs/migrations/session-foundation/session-foundation.up.sql.proposed"));
        String ddl=proposal.substring(proposal.indexOf("/*")+2,proposal.lastIndexOf("*/")).strip();
        new ResourceDatabasePopulator(new ByteArrayResource(ddl.getBytes(StandardCharsets.UTF_8))).execute(source);
        sessions=new SessionRepository(jdbc); tokens=new RefreshTokenRepository(jdbc);
    }
    @BeforeEach void clean() {
        jdbc.update("DELETE FROM auth_refresh_tokens");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO users(user_id,full_name,email,auth_provider,account_status) VALUES (1,'QA','qa@example.com','LOCAL','ACTIVE')");
    }
    byte[] create() {
        byte[] id=secrets.newSessionId();
        assertTrue(sessions.create(id,1,"android","QA",NOW,NOW.plusSeconds(100),NOW.plusSeconds(200)));
        return id;
    }
    @Test void createAndFindUseUtcAndStoreOnlyDigest() {
        byte[] id=create(); String raw=secrets.newRefreshToken();
        assertTrue(tokens.create(id,0,raw,NOW,NOW.plusSeconds(90)));
        assertEquals(1,sessions.findActive(id,NOW).orElseThrow().userId());
        assertEquals(1,tokens.findActive(raw,NOW).orElseThrow().userId());
        assertArrayEquals(SessionSecrets.digest(raw),jdbc.queryForObject("SELECT token_hash FROM auth_refresh_tokens",byte[].class));
        assertEquals(NOW,jdbc.queryForObject("SELECT created_at FROM auth_sessions",LocalDateTime.class).toInstant(ZoneOffset.UTC));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens WHERE token_hash=?",Integer.class,raw.getBytes(StandardCharsets.UTF_8)));
    }
    @Test void expirationRevocationUserAndVersionAreChecked() {
        byte[] id=create(); String raw=secrets.newRefreshToken();
        assertTrue(tokens.create(id,0,raw,NOW,NOW.plusSeconds(90)));
        assertTrue(tokens.findActive(raw,NOW.plusSeconds(90)).isEmpty());
        assertTrue(sessions.findActive(id,NOW.plusSeconds(100)).isEmpty());
        assertTrue(sessions.findActive(id,NOW.minusSeconds(1)).isEmpty());
        jdbc.update("UPDATE users SET account_status='LOCKED' WHERE user_id=1");
        assertTrue(sessions.findActive(id,NOW).isEmpty()); assertTrue(tokens.findActive(raw,NOW).isEmpty());
        jdbc.update("UPDATE users SET account_status='DELETED' WHERE user_id=1");
        assertTrue(tokens.findActive(raw,NOW).isEmpty());
        jdbc.update("UPDATE users SET account_status='ACTIVE',auth_version=1 WHERE user_id=1");
        assertTrue(sessions.findActive(id,NOW).isEmpty()); assertTrue(tokens.findActive(raw,NOW).isEmpty());
        jdbc.update("UPDATE users SET auth_version=0 WHERE user_id=1");
        jdbc.update("UPDATE auth_sessions SET revoked_at='2026-11-23 00:00:01' WHERE session_id=?",id);
        assertTrue(sessions.findActive(id,NOW).isEmpty()); assertTrue(tokens.findActive(raw,NOW).isEmpty());
        assertFalse(tokens.create(id,1,secrets.newRefreshToken(),NOW,NOW.plusSeconds(90)));
    }
    @Test void usedAndWrongGenerationAreNotActive() {
        byte[] id=create(); String raw=secrets.newRefreshToken();
        assertTrue(tokens.create(id,0,raw,NOW,NOW.plusSeconds(90)));
        jdbc.update("UPDATE auth_refresh_tokens SET used_at='2026-11-23 00:00:01'");
        assertTrue(tokens.findActive(raw,NOW.plusSeconds(2)).isEmpty());
        assertFalse(tokens.create(id,1,secrets.newRefreshToken(),NOW,NOW.plusSeconds(90)));
        assertFalse(tokens.create(id,0,secrets.newRefreshToken(),NOW,NOW.plusSeconds(101)));
        jdbc.update("UPDATE users SET account_status='LOCKED' WHERE user_id=1");
        assertFalse(sessions.create(secrets.newSessionId(),1,null,null,NOW,NOW.plusSeconds(10),NOW.plusSeconds(20)));
    }
    @Test void revokeCurrentOnlyAAndRevokeAllOnlyAuthenticatedUser() {
        byte[] a=create(), b=create();
        String tokenA=secrets.newRefreshToken(), tokenB=secrets.newRefreshToken();
        assertTrue(tokens.create(a,0,tokenA,NOW,NOW.plusSeconds(90)));
        assertTrue(tokens.create(b,0,tokenB,NOW,NOW.plusSeconds(90)));
        var revoker=new SessionRevocationService(jdbc,
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),
                Clock.fixed(NOW.plusSeconds(1),ZoneOffset.UTC));
        assertFalse(revoker.revokeCurrent(secrets.newRefreshToken()));
        assertTrue(revoker.revokeCurrent(tokenA));
        assertTrue(sessions.findActive(a,NOW.plusSeconds(2)).isEmpty());
        assertTrue(sessions.findActive(b,NOW.plusSeconds(2)).isPresent());
        assertFalse(revoker.revokeAll(1,a,0));
        assertTrue(revoker.revokeAll(1,b,0));
        assertTrue(tokens.findActive(tokenB,NOW.plusSeconds(2)).isEmpty());
        assertEquals(1,jdbc.queryForObject("SELECT auth_version FROM users WHERE user_id=1",Long.class));
    }

    @Test void loginIssuanceCommitsSessionAndRollsBackWhenSigningFails() {
        jdbc.update("UPDATE users SET password_hash='synthetic-hash' WHERE user_id=1");
        var verified=new com.moneylens.backend.user.UserRepository.LocalUser(1,"QA","qa@example.com","synthetic-hash","ACTIVE");
        var jwt=org.mockito.Mockito.mock(com.moneylens.backend.auth.JwtService.class);
        org.mockito.Mockito.when(jwt.generateAccessToken(org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.any(byte[].class),org.mockito.ArgumentMatchers.eq(0L)))
                .thenReturn("synthetic-jwt").thenThrow(new IllegalStateException("synthetic signing failure"));
        var issue=new SessionLoginService(jdbc,new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),
                secrets,sessions,tokens,jwt,Clock.fixed(NOW,ZoneOffset.UTC),Duration.ofDays(7),Duration.ofDays(30));
        var result=issue.issue(verified);
        assertEquals("synthetic-jwt",result.accessToken());
        assertEquals(Duration.ofDays(7).getSeconds(),result.refreshExpiresIn());
        assertArrayEquals(SessionSecrets.digest(result.refreshToken()),jdbc.queryForObject("SELECT token_hash FROM auth_refresh_tokens",byte[].class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions",Integer.class));
        assertThrows(IllegalStateException.class,()->issue.issue(verified));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens",Integer.class));
        jdbc.update("UPDATE users SET account_status='LOCKED'");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->issue.issue(verified));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions",Integer.class));
    }

    @Test void simultaneousWritesDoNotAdmitDuplicateGeneration() throws Exception {
        byte[] id=create(); var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(8)) {
            List<Future<Boolean>> results=new ArrayList<>();
            for(int i=0;i<8;i++) results.add(pool.submit(()->{
                gate.await(); try { return tokens.create(id,0,secrets.newRefreshToken(),NOW,NOW.plusSeconds(90)); }
                catch(org.springframework.dao.DuplicateKeyException expected) { return false; }
            }));
            gate.countDown(); int winners=0;
            for(var result:results) if(result.get(30,TimeUnit.SECONDS)) winners++;
            assertEquals(1,winners);
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM auth_refresh_tokens",Integer.class));
        }
    }
}
