package com.moneylens.backend.transaction;

import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mariadb.MariaDBContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic fixtures only; does not start Spring or read application datasource configuration. */
@Testcontainers
@EnabledIfSystemProperty(named="moneylens.mariadb.ddl.qa",matches="true")
class TransactionIdempotencyDdlMariaDb1032Test {
    static final String SCHEMA="moneylens_ddl_"+UUID.randomUUID().toString().replace("-","");
    @Container static final MariaDBContainer DB=new MariaDBContainer(com.moneylens.backend.qa.QaMariaDbSupport.IMAGE)
        .withCommand("--sql-mode=" + com.moneylens.backend.qa.QaMariaDbSupport.SQL_MODE)
        .withDatabaseName(SCHEMA).withUsername("qa_user")
        .withPassword(UUID.randomUUID().toString()).withReuse(false);
    static JdbcTemplate jdbc;
    static SingleConnectionDataSource source;
    static Map<String,String> before;

    @BeforeAll static void initialize() throws Exception {
        assertTrue(DB.isRunning());
        assertNotEquals(3306,DB.getMappedPort(3306));
        Connection c=com.moneylens.backend.qa.QaMariaDbSupport.connect(DB,SCHEMA);
        assertEquals(SCHEMA,c.getCatalog());
        var actual=java.net.URI.create(c.getMetaData().getURL().substring(5));
        var expected=java.net.URI.create(DB.getJdbcUrl().substring(5));
        assertEquals(expected.getHost(),actual.getHost());
        assertEquals(expected.getPort(),actual.getPort());
        assertEquals("/"+SCHEMA,actual.getPath());
        source=new SingleConnectionDataSource(c,true);
        jdbc=new JdbcTemplate(source);
        assertTrue(jdbc.queryForObject("SELECT VERSION()",String.class).startsWith("10.4.32-MariaDB"));
        assertNotEquals("moneylens_db",jdbc.queryForObject("SELECT DATABASE()",String.class));
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
        before=definitions();
        String proposal=Files.readString(Path.of("docs/migrations/readiness/transaction_idempotency.production.sql.proposed"));
        String ddl=proposal.substring(proposal.indexOf("/*")+2,proposal.lastIndexOf("*/")).strip();
        String qa=new ClassPathResource("qa/transaction-idempotency.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        qa=qa.substring(qa.indexOf("CREATE TABLE")).strip();
        assertEquals(qa,ddl.replace("moneylens_db.",""),"Production DDL differs from passed QA shape");
        // Only the schema identifier is rebound. No connection to XAMPP is possible.
        jdbc.execute(ddl.replace("moneylens_db.",SCHEMA+"."));
    }
    static Map<String,String> definitions() {
        var result=new TreeMap<String,String>();
        for(String table:List.of("users","transactions","categories"))
            result.put(table,jdbc.queryForObject("SHOW CREATE TABLE "+table,(rs,n)->rs.getString(2)));
        return result;
    }
    @AfterAll static void close() { if(source!=null) source.destroy(); }
    @BeforeEach void clean() { jdbc.update("DELETE FROM transaction_idempotency"); }
    void claim(long user,String key) {
        jdbc.update("""
            INSERT INTO transaction_idempotency
            (user_id,idempotency_key,fingerprint_version,request_fingerprint,state,created_at)
            VALUES (?,?,1,?,'PENDING',UTC_TIMESTAMP(6))
            """,user,key.getBytes(java.nio.charset.StandardCharsets.US_ASCII),new byte[32]);
    }
    void rejected(int code,Runnable operation) {
        var error=assertThrows(org.springframework.dao.DataAccessException.class,operation::run);
        assertInstanceOf(SQLException.class,error.getMostSpecificCause());
        assertEquals(code,((SQLException)error.getMostSpecificCause()).getErrorCode());
    }
    @Test void exactShapeAndParentsUnchanged() {
        assertEquals(before,definitions());
        assertEquals(12,jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='transaction_idempotency'
            """,Integer.class));
        assertEquals("InnoDB",jdbc.queryForObject("""
            SELECT ENGINE FROM information_schema.TABLES
            WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='transaction_idempotency'
            """,String.class));
        assertEquals(1,jdbc.queryForObject("SELECT @@check_constraint_checks",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT @@foreign_key_checks",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT @@unique_checks",Integer.class));
    }
    @Test void uniqueNamespaceAndUserForeignKey() {
        String key=UUID.randomUUID().toString();
        claim(101,key); rejected(1062,()->claim(101,key)); claim(202,key);
        rejected(1452,()->claim(99999,UUID.randomUUID().toString()));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM transaction_idempotency",Integer.class));
    }
    @Test void actualCheckEnforcementRejectsInvalidStateShapeAndJson() {
        String key=UUID.randomUUID().toString(); claim(101,key);
        rejected(4025,()->jdbc.update("UPDATE transaction_idempotency SET state='COMPLETED'"));
        rejected(4025,()->jdbc.update("UPDATE transaction_idempotency SET idempotency_key=?",new byte[35]));
        rejected(4025,()->jdbc.update("UPDATE transaction_idempotency SET fingerprint_version=0"));
        rejected(4025,()->jdbc.update("""
            UPDATE transaction_idempotency SET state='COMPLETED',transaction_id=91,
            response_version=1,response_status=201,response_body='invalid',completed_at=UTC_TIMESTAMP(6)
            """));
        jdbc.update("""
            UPDATE transaction_idempotency SET state='COMPLETED',transaction_id=91,
            response_version=1,response_status=201,response_body=?,completed_at=UTC_TIMESTAMP(6)
            ""","{\"transactionId\":91,\"title\":\"QA tiếng Việt 😀\"}");
        assertTrue(jdbc.queryForObject("SELECT response_body FROM transaction_idempotency",String.class).contains("😀"));
    }
    @Test void uncommittedClaimCanBeRolledBack() throws Exception {
        Connection c=source.getConnection();
        c.setAutoCommit(false);
        try { claim(101,UUID.randomUUID().toString()); c.rollback(); }
        finally { c.setAutoCommit(true); }
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM transaction_idempotency",Integer.class));
    }
    @Test void userDeleteCascadesAndTransactionIdHasNoForeignKey() {
        jdbc.update("INSERT INTO users(user_id) VALUES (303)");
        claim(303,UUID.randomUUID().toString());
        jdbc.update("DELETE FROM users WHERE user_id=303");
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM transaction_idempotency",Integer.class));
        assertEquals(0,jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
            WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='transaction_idempotency'
            AND COLUMN_NAME='transaction_id' AND REFERENCED_TABLE_NAME IS NOT NULL
            """,Integer.class));
    }
}
