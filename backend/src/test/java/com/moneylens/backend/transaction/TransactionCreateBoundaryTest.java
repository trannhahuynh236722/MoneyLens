package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TransactionCreateBoundaryTest {
    static class TestTransactionManager extends AbstractPlatformTransactionManager {
        boolean began, committed, rolledBack;
        protected Object doGetTransaction() { return new Object(); }
        protected void doBegin(Object transaction, TransactionDefinition definition) { began = true; }
        protected void doCommit(DefaultTransactionStatus status) { committed = true; }
        protected void doRollback(DefaultTransactionStatus status) { rolledBack = true; }
    }

    private TransactionService proxy(TransactionRepository repository, TestTransactionManager manager) {
        var factory = new ProxyFactory(new TransactionService(repository));
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (TransactionService) factory.getProxy();
    }

    @Test void commitContainsBothInsertAndReadback() {
        var repository = mock(TransactionRepository.class);
        var manager = new TestTransactionManager();
        var request = new CreateTransactionRequest("INCOME", "Salary", new BigDecimal("1.00"), LocalDateTime.now().withNano(0), null, null);
        when(repository.lockUser(7L)).thenReturn(true);
        when(repository.insertManual(eq(7L), any())).thenAnswer(invocation -> {
            assertTrue(manager.began);
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertFalse(manager.committed);
            return 91L;
        });
        when(repository.findCreatedByIdAndUserId(91, 7)).thenAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertFalse(manager.committed);
            return new TransactionResponse(91, null, "INCOME", "Salary", request.amount(), null, request.transactionDate(), null, "MANUAL");
        });
        assertEquals(91, proxy(repository, manager).createForSubject("7", request).transactionId());
        assertTrue(manager.committed);
        assertFalse(manager.rolledBack);
    }

    @Test void readbackFailureRollsBackAndNeverRetriesInsert() {
        var repository = mock(TransactionRepository.class);
        var manager = new TestTransactionManager();
        when(repository.lockUser(7L)).thenReturn(true);
        when(repository.insertManual(eq(7L), any())).thenReturn(91L);
        when(repository.findCreatedByIdAndUserId(91, 7)).thenThrow(new IllegalStateException("test-only readback failure"));
        var request = new CreateTransactionRequest("INCOME", "Salary", BigDecimal.ONE, LocalDateTime.now().withNano(0), null, null);
        assertThrows(IllegalStateException.class, () -> proxy(repository, manager).createForSubject("7", request));
        assertTrue(manager.rolledBack);
        assertFalse(manager.committed);
        verify(repository, times(1)).insertManual(eq(7L), any());
    }
}
