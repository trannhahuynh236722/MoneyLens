package com.moneylens.backend.auth;

import com.moneylens.backend.qa.QaMariaDbSupport;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.*;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mariadb.MariaDBContainer;
import static org.junit.jupiter.api.Assertions.*;

/** No Spring context, production datasource, external URL, host volume or runtime auth changes. */
@Testcontainers
@EnabledIfSystemProperty(named = "moneylens.session.ddl.qa", matches = "true")
class SessionFoundationMigrationTest {
    static final String SCHEMA = "moneylens_ddl_" + UUID.randomUUID().toString().replace("-", "");
    static final Path SCRIPTS = Path.of("docs/migrations/session-foundation");
    @Container static final MariaDBContainer DB = new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode=" + QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(SCHEMA).withUsername("qa_session")
            .withPassword(UUID.randomUUID().toString()).withReuse(false);
    static SingleConnectionDataSource source;
    static JdbcTemplate jdbc;
    List<Map<String, Object>> usersBefore;
    List<Map<String, Object>> columnsBefore;
    List<Map<String, Object>> indexesBefore;
    String ddlBefore;

    @BeforeAll static void connect() throws Exception {
        var connection = QaMariaDbSupport.connect(DB, SCHEMA);
        assertEquals(SCHEMA, connection.getCatalog());
        assertNotEquals(3306, DB.getMappedPort(3306));
        source = new SingleConnectionDataSource(connection, true);
        jdbc = new JdbcTemplate(source);
    }
    @AfterAll static void close() { if (source != null) source.destroy(); }

    @BeforeEach void fixture() throws Exception {
        jdbc.execute("DROP TABLE IF EXISTS auth_refresh_tokens");
        jdbc.execute("DROP TABLE IF EXISTS auth_sessions");
        jdbc.execute("DROP TABLE IF EXISTS users");
        new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).execute(source);
        for (int i = 0; i < 4; i++) {
            jdbc.update("""
                INSERT INTO users(user_id,full_name,email,password_hash,avatar_url,auth_provider,
                    google_id,account_status,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)
                """, 101 + i, "QA tiếng Việt 😀 " + i, "qa-session-" + i + "@example.com",
                    i == 3 ? null : "$2a$04$synthetic-hash-" + i, i == 0 ? null : "qa-avatar",
                    i == 3 ? "GOOGLE" : "LOCAL", i == 3 ? "synthetic-google-sub" : null,
                    List.of("ACTIVE", "LOCKED", "DELETED", "ACTIVE").get(i),
                    "2020-01-01 00:00:00", "2020-02-01 00:00:00");
        }
        usersBefore = users();
        columnsBefore = columns();
        indexesBefore = indexes();
        ddlBefore = ddl();
        // Exact reviewed fixture contract; NOT a claim of reading current XAMPP metadata.
        assertEquals(List.of("user_id", "full_name", "email", "password_hash", "avatar_url",
                "auth_provider", "google_id", "account_status", "created_at", "updated_at"),
                columnsBefore.stream().map(row -> row.get("COLUMN_NAME")).toList());
        assertEquals("bigint(20)", columnsBefore.get(0).get("COLUMN_TYPE"));
        assertEquals("auto_increment", columnsBefore.get(0).get("EXTRA"));
        assertEquals("enum('LOCAL','GOOGLE')", columnsBefore.get(5).get("COLUMN_TYPE"));
        assertEquals("enum('ACTIVE','LOCKED','DELETED')", columnsBefore.get(7).get("COLUMN_TYPE"));
        applyUp();
    }

    List<Map<String, Object>> users() {
        return jdbc.queryForList("""
            SELECT user_id,full_name,email,password_hash,avatar_url,auth_provider,google_id,
                account_status,created_at,updated_at FROM users ORDER BY user_id
            """);
    }
    List<Map<String, Object>> columns() {
        return jdbc.queryForList("""
            SELECT COLUMN_NAME,COLUMN_TYPE,IS_NULLABLE,COLUMN_DEFAULT,EXTRA,
                CHARACTER_SET_NAME,COLLATION_NAME,ORDINAL_POSITION
            FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users' AND COLUMN_NAME<>'auth_version'
            ORDER BY ORDINAL_POSITION
            """);
    }
    List<Map<String, Object>> indexes() {
        return jdbc.queryForList("""
            SELECT INDEX_NAME,NON_UNIQUE,SEQ_IN_INDEX,COLUMN_NAME,SUB_PART,INDEX_TYPE
            FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users'
            ORDER BY INDEX_NAME,SEQ_IN_INDEX
            """);
    }
    String ddl() { return jdbc.queryForObject("SHOW CREATE TABLE users", (rs, n) -> rs.getString(2)); }
    int tables(String name) {
        return jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?
            """, Integer.class, name);
    }
    void applyUp() throws Exception {
        // Reject partial/existing installations BEFORE executing the first nontransactional ALTER.
        if (tables("auth_sessions") != 0 || tables("auth_refresh_tokens") != 0
                || jdbc.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users' AND COLUMN_NAME='auth_version'
                    """, Integer.class) != 0) {
            throw new IllegalStateException("Session migration preflight: existing objects/drift");
        }
        script("up");
    }
    String sql(String direction) throws Exception {
        String proposal = Files.readString(SCRIPTS.resolve("session-foundation." + direction + ".sql.proposed"));
        int start = proposal.indexOf("/*"), end = proposal.lastIndexOf("*/");
        assertTrue(start >= 0 && end > start);
        String outside = proposal.substring(0, start) + proposal.substring(end + 2);
        assertTrue(outside.lines().allMatch(line -> line.isBlank() || line.stripLeading().startsWith("--")));
        return proposal.substring(start + 2, end).strip();
    }
    void script(String direction) throws Exception {
        QaMariaDbSupport.validateTarget(DB.getJdbcUrl(), DB.getHost(), DB.getMappedPort(3306), SCHEMA);
        assertEquals(SCHEMA, source.getConnection().getCatalog());
        new ResourceDatabasePopulator(new ByteArrayResource(sql(direction).getBytes(StandardCharsets.UTF_8)))
                .execute(source);
    }
    static byte[] id(int value) { return ByteBuffer.allocate(16).putLong(0).putLong(value).array(); }
    static byte[] hash(int value) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(("synthetic-refresh-" + value).getBytes(StandardCharsets.UTF_8));
    }
    void session(byte[] sid, long user) {
        jdbc.update("""
            INSERT INTO auth_sessions(session_id,user_id,auth_version,device_id,device_name,
                created_at,expires_at,absolute_expires_at)
            VALUES (?,?,0,'installation-qa','Android QA 😀',
                '2026-11-22 00:00:00.000001','2026-11-23 00:00:00','2026-12-22 00:00:00')
            """, sid, user);
    }
    void token(byte[] sid, long generation, byte[] digest) {
        jdbc.update("""
            INSERT INTO auth_refresh_tokens(session_id,generation,token_hash,created_at,expires_at)
            VALUES (?,?,?,'2026-11-22 00:00:00.000001','2026-11-23 00:00:00')
            """, sid, generation, digest);
    }
    void rejected(int code, Runnable operation) {
        var error = assertThrows(DataAccessException.class, operation::run);
        var cause = assertInstanceOf(SQLException.class, error.getMostSpecificCause());
        assertEquals(code, cause.getErrorCode());
    }
    long count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class); }

    @Test void upgradePreservesAllExistingUserValuesColumnsAndIndexes() {
        assertEquals(usersBefore, users());
        assertEquals(columnsBefore, columns());
        assertEquals(indexesBefore, indexes());
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE auth_version=0", Integer.class));
        assertEquals("bigint(20)", jdbc.queryForObject("""
            SELECT COLUMN_TYPE FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users' AND COLUMN_NAME='auth_version'
            """, String.class));
        rejected(4025, () -> jdbc.update("UPDATE users SET auth_version=-1 WHERE user_id=101"));
        // Non-strict MariaDB can coerce an explicit NULL to the default. Assert stored
        // schema semantics rather than incorrectly assuming strict-mode error 1048.
        assertEquals("NO", jdbc.queryForObject("""
            SELECT IS_NULLABLE FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users' AND COLUMN_NAME='auth_version'
            """, String.class));
        assertEquals(usersBefore, users());
    }

    @Test void tableShapeKeysAndIndexesAreExplicit() {
        assertEquals(10, jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='auth_sessions'
            """, Integer.class));
        assertEquals(7, jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='auth_refresh_tokens'
            """, Integer.class));
        assertEquals(2, jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
                AND TABLE_NAME IN ('auth_sessions','auth_refresh_tokens') AND ENGINE='InnoDB'
                AND TABLE_COLLATION='utf8mb4_unicode_ci'
            """, Integer.class));
        assertEquals(Set.of("PRIMARY", "idx_auth_sessions_user", "idx_auth_sessions_expiry"),
                new HashSet<>(jdbc.queryForList("""
                    SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='auth_sessions'
                    """, String.class)));
        assertEquals(Set.of("PRIMARY", "uq_auth_refresh_hash", "uq_auth_refresh_generation", "idx_auth_refresh_expiry"),
                new HashSet<>(jdbc.queryForList("""
                    SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='auth_refresh_tokens'
                    """, String.class)));
        assertEquals(2, jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS
            WHERE CONSTRAINT_SCHEMA=DATABASE() AND DELETE_RULE='CASCADE' AND UPDATE_RULE='RESTRICT'
                AND CONSTRAINT_NAME IN ('fk_auth_sessions_user','fk_auth_refresh_session')
            """, Integer.class));
        assertEquals(7, jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
                AND TABLE_NAME IN ('auth_sessions','auth_refresh_tokens') AND DATA_TYPE='datetime' AND DATETIME_PRECISION=6
            """, Integer.class));
    }

    @Test void multipleDevicesAndGenerationNamespacesAreIndependent() throws Exception {
        session(id(1), 101); session(id(2), 101);
        token(id(1), 0, hash(1)); token(id(2), 0, hash(2));
        assertEquals(2, count("auth_sessions")); assertEquals(2, count("auth_refresh_tokens"));
        assertArrayEquals(hash(1), jdbc.queryForObject(
                "SELECT token_hash FROM auth_refresh_tokens WHERE session_id=?", byte[].class, id(1)));
    }

    @Test void duplicatePrimaryHashAndFamilyGenerationAreRejected() throws Exception {
        session(id(1), 101); session(id(2), 102);
        rejected(1062, () -> session(id(1), 101));
        byte[] one = hash(1), two = hash(2);
        token(id(1), 0, one);
        rejected(1062, () -> token(id(2), 0, one));
        rejected(1062, () -> token(id(1), 0, two));
        token(id(1), 1, two);
    }

    @Test void orphanReferencesAndParentKeyUpdatesAreRejected() throws Exception {
        rejected(1452, () -> session(id(1), 999));
        rejected(1452, () -> token(id(1), 0, new byte[32]));
        session(id(1), 101);
        rejected(1451, () -> jdbc.update("UPDATE users SET user_id=999 WHERE user_id=101"));
        assertEquals(usersBefore, users());
    }

    @Test void binaryLengthsRejectShortAndLongEvenInNonStrictMode() {
        assertFalse(jdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class).contains("STRICT"));
        for (int size : new int[]{0, 15, 17, 32})
            rejected(4025, () -> session(new byte[size], 101));
        session(id(1), 101);
        for (int size : new int[]{0, 31, 33, 64})
            rejected(4025, () -> token(id(1), 0, new byte[size]));
        assertEquals(0, count("auth_refresh_tokens"));
    }

    @Test void negativeCountersAndInvalidDatesAreRejected() throws Exception {
        session(id(1), 101); token(id(1), 0, hash(1));
        for (String assignment : List.of("auth_version=-1", "current_generation=-1",
                "expires_at=created_at", "absolute_expires_at=created_at",
                "revoked_at='2020-01-01'", "created_at='0000-00-00 00:00:00'", "device_id=''"))
            rejected(4025, () -> jdbc.update("UPDATE auth_sessions SET " + assignment));
        for (String assignment : List.of("generation=-1", "expires_at=created_at",
                "used_at='2020-01-01'", "created_at='0000-00-00 00:00:00'"))
            rejected(4025, () -> jdbc.update("UPDATE auth_refresh_tokens SET " + assignment));
    }

    @Test void deletingSessionCascadesOnlyItsTokenHistory() throws Exception {
        session(id(1), 101); session(id(2), 101);
        token(id(1), 0, hash(1)); token(id(2), 0, hash(2));
        jdbc.update("DELETE FROM auth_sessions WHERE session_id=?", id(1));
        assertEquals(1, count("auth_refresh_tokens")); assertEquals(1, count("auth_sessions"));
        assertEquals(usersBefore, users());
    }

    @Test void physicalUserDeleteCascadesInDisposableFixtureOnly() throws Exception {
        session(id(1), 101); session(id(2), 102);
        token(id(1), 0, hash(1)); token(id(2), 0, hash(2));
        jdbc.update("DELETE FROM users WHERE user_id=101");
        assertEquals(1, count("auth_sessions")); assertEquals(1, count("auth_refresh_tokens"));
        assertEquals(3, count("users"));
    }

    @Test void dmlRotationWritesCanBeRolledBackTogether() throws Exception {
        session(id(1), 101); token(id(1), 0, hash(1));
        Connection connection = source.getConnection();
        connection.setAutoCommit(false);
        try {
            jdbc.update("UPDATE auth_refresh_tokens SET used_at='2026-11-22 01:00:00'");
            jdbc.update("UPDATE auth_sessions SET current_generation=1");
            token(id(1), 1, hash(2));
            connection.rollback();
        } finally { connection.setAutoCommit(true); }
        assertEquals(1, count("auth_refresh_tokens"));
        assertNull(jdbc.queryForObject("SELECT used_at FROM auth_refresh_tokens", Timestamp.class));
        assertEquals(0, jdbc.queryForObject("SELECT current_generation FROM auth_sessions", Long.class));
        assertEquals(usersBefore, users());
    }

    @Test void explicitDownRestoresExactUsersDdlAndValuesAndAllowsReapply() throws Exception {
        session(id(1), 101); token(id(1), 0, hash(1));
        script("down");
        assertEquals(0, tables("auth_sessions")); assertEquals(0, tables("auth_refresh_tokens"));
        assertEquals(ddlBefore, ddl());
        assertEquals(usersBefore, users()); assertEquals(columnsBefore, columns()); assertEquals(indexesBefore, indexes());
        applyUp();
        assertEquals(usersBefore, users()); assertEquals(0, count("auth_sessions"));
    }

    @Test void repeatedOrPartialUpgradeFailsPreflightWithoutChangingUsers() throws Exception {
        String current = ddl();
        assertThrows(IllegalStateException.class, this::applyUp);
        assertEquals(current, ddl()); assertEquals(usersBefore, users());
        script("down");
        jdbc.execute("CREATE TABLE auth_sessions (qa_partial_id BIGINT PRIMARY KEY) ENGINE=InnoDB");
        assertThrows(IllegalStateException.class, this::applyUp);
        assertEquals(ddlBefore, ddl()); assertEquals(usersBefore, users());
        jdbc.execute("DROP TABLE auth_sessions");
    }

    @Test void proposalsAreInertAndUpContainsNoDestructiveUserDml() throws Exception {
        assertFalse(sql("up").matches("(?is).*\\b(UPDATE|DELETE|TRUNCATE|DROP)\\s+(TABLE\\s+)?users\\b.*"));
        assertFalse(sql("up").contains("moneylens_db"));
        assertTrue(sql("down").indexOf("DROP TABLE auth_refresh_tokens")
                < sql("down").indexOf("DROP TABLE auth_sessions"));
    }
}
