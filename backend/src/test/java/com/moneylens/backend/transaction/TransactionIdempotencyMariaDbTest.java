package com.moneylens.backend.transaction;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.*;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named="moneylens.mariadb.qa", matches="true")
@Testcontainers
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
    "moneylens.transactions.idempotency-enabled=true",
    "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "moneylens.jwt.issuer=moneylens-qa", "spring.sql.init.mode=never",
    "logging.level.org.springframework.web=OFF", "logging.level.org.apache.catalina=OFF",
    "server.error.include-message=never", "server.error.include-stacktrace=never"
})
@Import(TransactionMariaDbIntegrationTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class TransactionIdempotencyMariaDbTest {
    // Separate lifecycle; the shared guarded datasource fixture checks this container's URL/catalog.
    @Container static final MariaDBContainer DATABASE = TransactionMariaDbIntegrationTest.DATABASE;
    @Autowired DataSource source;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired IdempotencyService service;
    @Autowired org.springframework.transaction.PlatformTransactionManager manager;
    @MockitoSpyBean TransactionRepository repository;
    @MockitoSpyBean IdempotencyWorker worker;
    @LocalServerPort int port;
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final String BODY = """
        {"transactionType":"EXPENSE","title":"  Ăn sáng 😀  ","amount":1.00,
        "transactionDate":"2026-11-21T08:30:00","categoryId":null,"note":null}
        """;

    @BeforeAll static void schema(@Autowired DataSource ds) throws Exception {
        try (var c=ds.getConnection()) {
            assertEquals(TransactionMariaDbIntegrationTest.QA_DATABASE, c.getCatalog());
            assertNotEquals("moneylens_db", c.getCatalog());
        }
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql"),
            new ClassPathResource("qa/transaction-idempotency.sql")).execute(ds);
    }
    @BeforeEach void clean() {
        jdbc.update("DELETE FROM transaction_idempotency");
        jdbc.update("DELETE FROM transactions");
        reset(repository, worker);
    }
    @AfterAll static void close() { HTTP.close(); }
    String token(long user) {
        var now=Instant.now();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
            JwtClaimsSet.builder().issuer("moneylens-qa").subject(""+user).issuedAt(now)
                .expiresAt(now.plusSeconds(600)).id(UUID.randomUUID().toString()).build())).getTokenValue();
    }
    HttpResponse<String> post(String key, String body, long user) throws Exception {
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/transactions"))
            .timeout(Duration.ofSeconds(30)).header("Authorization","Bearer "+token(user))
            .header("Content-Type","application/json");
        if (key!=null) b.header("Idempotency-Key",key);
        return HTTP.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
    }
    String key() { return UUID.randomUUID().toString(); }
    long count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Long.class); }
    void empty() { assertEquals(0,count("transactions")); assertEquals(0,count("transaction_idempotency")); }
    void complete() {
        assertEquals(count("transactions"),count("transaction_idempotency"));
        assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM transaction_idempotency WHERE state='PENDING'",Long.class));
    }

    @Test void firstSequentialReplayAndRefreshedJwt() throws Exception {
        String k=key(); var a=post(k,BODY,101); var b=post(k,BODY,101);
        assertEquals(201,a.statusCode()); assertEquals(201,b.statusCode());
        assertEquals(a.body(),b.body()); assertEquals("false",a.headers().firstValue("Idempotency-Replayed").orElseThrow());
        assertEquals("true",b.headers().firstValue("Idempotency-Replayed").orElseThrow());
        assertEquals("no-store",b.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(1,count("transactions")); complete();
    }
    @Test void concurrentSameKeyHasOneWinner() throws Exception {
        String k=key(); var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(8)) {
            var futures=new ArrayList<Future<HttpResponse<String>>>();
            for(int i=0;i<8;i++) futures.add(pool.submit(()->{start.await(); return post(k,BODY,101);}));
            start.countDown(); String body=null; int created=0;
            for(var f:futures) {
                var r=f.get(40,TimeUnit.SECONDS); assertEquals(201,r.statusCode());
                if(body==null) body=r.body(); else assertEquals(body,r.body());
                if("false".equals(r.headers().firstValue("Idempotency-Replayed").orElseThrow())) created++;
            }
            assertEquals(1,created);
        }
        assertEquals(1,count("transactions")); complete();
    }
    @Test void usersHaveIndependentNamespaces() throws Exception {
        String k=key(); var a=post(k,BODY,101); var b=post(k,BODY,202);
        assertEquals(201,a.statusCode()); assertEquals(201,b.statusCode());
        assertNotEquals(a.body(),b.body()); assertEquals(2,count("transactions")); complete();
    }
    @Test void differentPayloadConflicts() throws Exception {
        String k=key(); assertEquals(201,post(k,BODY,101).statusCode());
        var r=post(k,BODY.replace("1.00","2.00"),101);
        assertEquals(409,r.statusCode()); assertTrue(r.body().contains("IDEMPOTENCY_PAYLOAD_MISMATCH"));
        assertEquals(1,count("transactions")); complete();
    }
    @Test void rejectsNonCanonicalMissingAndMultipleKeys() throws Exception {
        for(String k:new String[]{null,"bad",key().toUpperCase(),"00000000-0000-1000-8000-000000000000",key()+","+key(),"x"+key()})
            assertEquals(400,post(k,BODY,101).statusCode());
        empty();
    }
    @Test void multipleHeaderValuesAreRejected() throws Exception {
        var r=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/transactions"))
            .header("Content-Type","application/json").header("Authorization","Bearer "+token(101))
            .header("Idempotency-Key",key()).header("Idempotency-Key",key())
            .POST(HttpRequest.BodyPublishers.ofString(BODY)).build();
        assertEquals(400,HTTP.send(r,HttpResponse.BodyHandlers.ofString()).statusCode()); empty();
    }
    @Test void unsupportedReceiptVersionsFailClosed() throws Exception {
        String k=key(); assertEquals(201,post(k,BODY,101).statusCode());
        jdbc.update("UPDATE transaction_idempotency SET fingerprint_version=2");
        assertEquals(503,post(k,BODY,101).statusCode());
        jdbc.update("UPDATE transaction_idempotency SET fingerprint_version=1,response_version=2");
        assertEquals(503,post(k,BODY,101).statusCode()); assertEquals(1,count("transactions")); complete();
    }
    @Test void categoryRejectionRollsBackClaim() throws Exception {
        for(long c:new long[]{12,13,99999,14}) {
            int expected=c==13?403:c==14?400:404;
            assertEquals(expected,post(key(),BODY.replace("\"categoryId\":null","\"categoryId\":"+c),101).statusCode());
            empty();
        }
    }
    @Test void afterInsertFailureRollsBackAndKeyCanBeRetried() throws Exception {
        String k=key();
        doThrow(new IllegalStateException("QA failure")).when(repository).findCreatedByIdAndUserId(anyLong(),eq(101L));
        assertEquals(500,post(k,BODY,101).statusCode()); empty();
        reset(repository); assertEquals(201,post(k,BODY,101).statusCode()); complete();
    }
    @Test void beforeAndAfterReceiptUpdateFailuresRollback() throws Exception {
        for(boolean after:new boolean[]{false,true}) {
            doAnswer(i->{if(after)i.callRealMethod(); throw new IllegalStateException("QA failure");})
                .when(worker).complete(anyLong(),any(),any(),anyLong(),anyString());
            assertEquals(500,post(key(),BODY,101).statusCode()); empty(); reset(worker);
        }
    }
    @Test void pendingCommitGuardRejectsIncompleteReceipt() throws Exception {
        doNothing().when(worker).complete(anyLong(),any(),any(),anyLong(),anyString());
        assertEquals(503,post(key(),BODY,101).statusCode()); empty();
    }
    @Test void lostResponseAfterCommitAndNewServiceInstanceReplaySnapshot() throws Exception {
        String k=key(); var original=post(k,BODY,101); assertEquals(201,original.statusCode());
        jdbc.update("UPDATE transactions SET title='QA edited',deleted_at=NOW()");
        // Simulates losing response/instance memory: fresh orchestrator with same durable primary.
        var target=new IdempotencyWorker(new JdbcTemplate(source),new TransactionService(repository),new ObjectMapper());
        var factory=new org.springframework.aop.framework.ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(manager,
            new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        var fresh=new IdempotencyService((IdempotencyWorker)factory.getProxy());
        var r=fresh.create("101",List.of(k),json.readValue(BODY,com.moneylens.backend.transaction.dto.CreateTransactionRequest.class));
        assertTrue(r.replayed()); assertEquals(original.body(),r.body()); assertEquals(1,count("transactions")); complete();
    }
    @Test void decimalJsonOrderUnicodeAndNullNormalization() throws Exception {
        String k=key(); var a=post(k,BODY,101);
        String reordered="""
            {"note":null,"categoryId":null,"amount":1,"title":"Ăn sáng 😀",
            "transactionType":"EXPENSE","transactionDate":"2026-11-21T08:30:00"}
            """;
        assertEquals(201,a.statusCode());
        for(String b:new String[]{reordered,reordered.replace("\"amount\":1,","\"amount\":1.0,"),reordered.replace("\"note\":null,","")}) {
            var r=post(k,b,101); assertEquals(201,r.statusCode()); assertEquals(a.body(),r.body());
        }
        assertEquals(409,post(k,reordered.replace("\"note\":null","\"note\":\"\""),101).statusCode());
        assertEquals(400,post(key(),BODY.replace("1.00","1.000"),101).statusCode()); complete();
    }
    @Test void failureImmediatelyBeforeCommitRollsBackCompletedReceipt() throws Exception {
        doAnswer(i->{
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { throw new IllegalStateException("QA before commit"); }
            });
            return i.callRealMethod();
        }).when(repository).findCreatedByIdAndUserId(anyLong(),eq(101L));
        assertEquals(500,post(key(),BODY,101).statusCode()); empty();
    }
    @Test void committedButUnknownOutcomeCanBeRecoveredWithSameKey() throws Exception {
        String k=key();
        doAnswer(i->{
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    throw new org.springframework.dao.DataAccessResourceFailureException("QA lost commit acknowledgement");
                }
            });
            return i.callRealMethod();
        }).when(repository).findCreatedByIdAndUserId(anyLong(),eq(101L));
        var r=post(k,BODY,101); assertEquals(503,r.statusCode());
        assertTrue(r.body().contains("TRANSACTION_OUTCOME_UNKNOWN"));
        assertEquals(1,count("transactions")); complete();
        reset(repository); var replay=post(k,BODY,101); assertEquals(201,replay.statusCode());
        assertEquals("true",replay.headers().firstValue("Idempotency-Replayed").orElseThrow());
        assertEquals(1,count("transactions")); complete();
    }
    @Test void authenticationFailureCannotClaimKey() throws Exception {
        var r=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/transactions"))
            .header("Content-Type","application/json").header("Idempotency-Key",key())
            .POST(HttpRequest.BodyPublishers.ofString(BODY)).build();
        assertEquals(401,HTTP.send(r,HttpResponse.BodyHandlers.ofString()).statusCode()); empty();
    }
    @Test void serializationFailureRollsBack() throws Exception {
        doThrow(new IllegalStateException("QA serialization failure")).when(worker).serialize(any());
        assertEquals(500,post(key(),BODY,101).statusCode()); empty();
    }
    @Test void claimLockTimeoutRollsBackWholeAttempt() throws Exception {
        String k=key();
        try(var connection=source.getConnection()) {
            connection.setAutoCommit(false);
            try(var statement=connection.prepareStatement("""
                INSERT INTO transaction_idempotency
                (user_id,idempotency_key,fingerprint_version,request_fingerprint,state,created_at)
                VALUES (101,?,1,?,'PENDING',UTC_TIMESTAMP(6))
                """)) {
                statement.setBytes(1,k.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                statement.setBytes(2,new byte[32]); statement.executeUpdate();
            }
            try {
                var r=post(k,BODY,101);
                assertEquals(503,r.statusCode());
                assertTrue(r.body().contains("IDEMPOTENCY_TEMPORARILY_UNAVAILABLE"));
                empty(); // Independent connection cannot see holder's uncommitted PENDING.
            } finally { connection.rollback(); }
        }
        empty(); assertEquals(201,post(k,BODY,101).statusCode()); complete();
    }
    @Test void actualInnoDbDeadlockRollsBackVictim() throws Exception {
        var bothLocked=new CountDownLatch(2);
        var sequence=new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(i->{
            int index=sequence.getAndIncrement();
            long first=index==0?10:11, second=index==0?11:10;
            jdbc.queryForObject("SELECT category_id FROM categories WHERE category_id=? FOR UPDATE",Long.class,first);
            bothLocked.countDown(); assertTrue(bothLocked.await(10,TimeUnit.SECONDS));
            jdbc.queryForObject("SELECT category_id FROM categories WHERE category_id=? FOR UPDATE",Long.class,second);
            return i.callRealMethod();
        }).when(repository).insertManual(eq(101L),any());
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->post(key(),BODY,101));
            var c=pool.submit(()->post(key(),BODY,101));
            var statuses=new ArrayList<>(List.of(a.get(30,TimeUnit.SECONDS).statusCode(),c.get(30,TimeUnit.SECONDS).statusCode()));
            Collections.sort(statuses); assertEquals(List.of(201,503),statuses);
        }
        assertEquals(1,count("transactions")); complete();
    }
    @Test void archivedCategoryDoesNotPreventReplay() throws Exception {
        String k=key(), body=BODY.replace("\"categoryId\":null","\"categoryId\":11");
        var a=post(k,body,101); assertEquals(201,a.statusCode());
        jdbc.update("UPDATE categories SET is_active=0 WHERE category_id=11");
        try { var r=post(k,body,101); assertEquals(201,r.statusCode()); assertEquals(a.body(),r.body()); }
        finally { jdbc.update("UPDATE categories SET is_active=1 WHERE category_id=11"); }
        complete();
    }
    @Test void ambientTransactionIsRejected() {
        var request=json.readValue(BODY,com.moneylens.backend.transaction.dto.CreateTransactionRequest.class);
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,
            ()->new TransactionTemplate(manager).execute(s->service.create("101",List.of(key()),request)));
        empty();
    }
    @Test void rollbackWinnerAllowsWaitingRequestToCreate() throws Exception {
        String k=key(); var inserted=new CountDownLatch(1); var release=new CountDownLatch(1);
        AtomicBoolean once=new AtomicBoolean();
        doAnswer(i->{
            if(once.compareAndSet(false,true)) { inserted.countDown(); assertTrue(release.await(10,TimeUnit.SECONDS)); throw new IllegalStateException("QA rollback"); }
            return i.callRealMethod();
        }).when(repository).findCreatedByIdAndUserId(anyLong(),eq(101L));
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->post(k,BODY,101)); assertTrue(inserted.await(10,TimeUnit.SECONDS));
            var b=pool.submit(()->post(k,BODY,101)); release.countDown();
            assertEquals(500,a.get().statusCode()); assertEquals(201,b.get().statusCode());
        }
        assertEquals(1,count("transactions")); complete();
    }
}
