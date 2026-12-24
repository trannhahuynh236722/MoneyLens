package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.TransactionResponse;
import com.moneylens.backend.transaction.dto.UpdateTransactionRequest;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TransactionServiceTest {
    private final TransactionRepository repository = mock(TransactionRepository.class);
    private final TransactionService service = new TransactionService(repository);
    private final LocalDateTime date = LocalDateTime.of(2026, 11, 21, 8, 30);

    @org.junit.jupiter.api.BeforeEach
    void stubUserLock() {
        when(repository.lockUser(anyLong())).thenReturn(true);
    }

    private UpdateTransactionRequest updateReq(String type, Long category) {
        return new UpdateTransactionRequest(type, "Dinner", new BigDecimal("50000.00"), date, category, "Updated note");
    }

    @Test
    void resolvesOwnerOnlyFromSubject() {
        when(repository.findByUserId(7)).thenReturn(List.of());
        assertEquals(List.of(), service.findForSubject("7"));
        verify(repository).findByUserId(7);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void rejectsMissingMalformedNonpositiveAndOverflowSubjectsBeforeQuery() {
        for (String subject : new String[] { null, "", "abc", "0", "-1", "9223372036854775808" }) {
            var error = assertThrows(ResponseStatusException.class, () -> service.findForSubject(subject));
            assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void findByIdReturnsDetailForOwner() {
        var row = new TransactionResponse(123, null, "EXPENSE", "Lunch", new BigDecimal("35000.00"),
                null, date, null, "MANUAL");
        when(repository.findByIdAndUserId(123, 7)).thenReturn(Optional.of(row));
        assertEquals(row, service.findByIdForSubject("7", 123));
        verify(repository).findByIdAndUserId(123, 7);
    }

    @Test
    void findByIdThrows404ForForeignMissingOrDeleted() {
        when(repository.findByIdAndUserId(anyLong(), eq(7L))).thenReturn(Optional.empty());
        var ex = assertThrows(ResponseStatusException.class, () -> service.findByIdForSubject("7", 999));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        assertEquals("Transaction not found", ex.getReason());
    }

    @Test
    void findByIdThrows404ForNonpositiveIdWithoutQuery() {
        for (long id : new long[] { 0, -1, -999 }) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.findByIdForSubject("7", id));
            assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void updateManualSuccess() {
        var req = updateReq("EXPENSE", 10L);
        var updated = new TransactionResponse(123, 10L, "EXPENSE", "Dinner", req.amount(),
                null, date, "Updated note", "MANUAL");
        when(repository.findExistingForUpdate(123, 7)).thenReturn(Optional.of(new TransactionRepository.ExistingTransactionForUpdate("MANUAL")));
        when(repository.findVisibleCategoryForUpdate(10, 7)).thenReturn(Optional.of(new TransactionRepository.CategoryForCreation("EXPENSE", true)));
        when(repository.updateManual(eq(123L), eq(7L), any())).thenReturn(1);
        when(repository.findByIdAndUserId(123, 7)).thenReturn(Optional.of(updated));

        var result = service.updateForSubject("7", 123, req);
        assertEquals(updated, result);
        verify(repository).findExistingForUpdate(123, 7);
        verify(repository).findVisibleCategoryForUpdate(10, 7);
        verify(repository).updateManual(eq(123L), eq(7L), any());
        verify(repository).findByIdAndUserId(123, 7);
    }

    @Test
    void updateThrows404ForForeignMissingOrDeleted() {
        when(repository.findExistingForUpdate(anyLong(), eq(7L))).thenReturn(Optional.empty());
        var ex = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("7", 999, updateReq("EXPENSE", null)));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verify(repository, never()).updateManual(anyLong(), anyLong(), any());
    }

    @Test
    void updateThrows400ForNonManualSourceType() {
        for (String nonManual : new String[] { "RECEIPT_SCAN", "PRODUCT_SCAN", "BARCODE_SCAN" }) {
            reset(repository);
            when(repository.lockUser(7L)).thenReturn(true);
            when(repository.findExistingForUpdate(123, 7)).thenReturn(Optional.of(new TransactionRepository.ExistingTransactionForUpdate(nonManual)));
            var ex = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("7", 123, updateReq("EXPENSE", null)));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
            assertEquals("Only MANUAL transactions can be updated", ex.getReason());
            verify(repository, never()).updateManual(anyLong(), anyLong(), any());
        }
    }

    @Test
    void updateThrows404ForForeignCategory() {
        when(repository.findExistingForUpdate(123, 7)).thenReturn(Optional.of(new TransactionRepository.ExistingTransactionForUpdate("MANUAL")));
        when(repository.findVisibleCategoryForUpdate(99, 7)).thenReturn(Optional.empty());
        var ex = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("7", 123, updateReq("EXPENSE", 99L)));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        assertEquals("Category not found", ex.getReason());
        verify(repository, never()).updateManual(anyLong(), anyLong(), any());
    }

    @Test
    void updateThrows403ForInactiveCategory() {
        when(repository.findExistingForUpdate(123, 7)).thenReturn(Optional.of(new TransactionRepository.ExistingTransactionForUpdate("MANUAL")));
        when(repository.findVisibleCategoryForUpdate(10, 7)).thenReturn(Optional.of(new TransactionRepository.CategoryForCreation("EXPENSE", false)));
        var ex = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("7", 123, updateReq("EXPENSE", 10L)));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(repository, never()).updateManual(anyLong(), anyLong(), any());
    }

    @Test
    void updateThrows400ForMismatchedCategoryType() {
        when(repository.findExistingForUpdate(123, 7)).thenReturn(Optional.of(new TransactionRepository.ExistingTransactionForUpdate("MANUAL")));
        when(repository.findVisibleCategoryForUpdate(10, 7)).thenReturn(Optional.of(new TransactionRepository.CategoryForCreation("INCOME", true)));
        var ex = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("7", 123, updateReq("EXPENSE", 10L)));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(repository, never()).updateManual(anyLong(), anyLong(), any());
    }

    @Test
    void updateThrows400ForInvalidFields() {
        for (var input : java.util.Arrays.asList(
                new UpdateTransactionRequest("OTHER", "Title", BigDecimal.ONE, date, null, null),
                new UpdateTransactionRequest("EXPENSE", "  ", BigDecimal.ONE, date, null, null),
                new UpdateTransactionRequest("EXPENSE", "a".repeat(181), BigDecimal.ONE, date, null, null),
                new UpdateTransactionRequest("EXPENSE", "Title", BigDecimal.ONE, null, null, null),
                new UpdateTransactionRequest("EXPENSE", "Title", BigDecimal.ONE, date.withYear(999), null, null),
                new UpdateTransactionRequest("EXPENSE", "Title", BigDecimal.ONE, date.withNano(1), null, null),
                new UpdateTransactionRequest("EXPENSE", "Title", BigDecimal.ONE, date, 0L, null),
                new UpdateTransactionRequest("EXPENSE", "Title", BigDecimal.ZERO, date, null, null),
                new UpdateTransactionRequest("EXPENSE", "Title", new BigDecimal("-1"), date, null, null),
                new UpdateTransactionRequest("EXPENSE", "Title", new BigDecimal("10000000000000.00"), date, null, null),
                new UpdateTransactionRequest("EXPENSE", "Title", new BigDecimal("1.001"), date, null, null),
                null)) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("7", 123, input));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void deleteSuccess() {
        when(repository.softDelete(123, 7)).thenReturn(1);
        service.deleteForSubject("7", 123);
        verify(repository).softDelete(123, 7);
    }

    @Test
    void deleteThrows404ForForeignMissingOrAlreadyDeleted() {
        when(repository.softDelete(anyLong(), eq(7L))).thenReturn(0);
        var ex = assertThrows(ResponseStatusException.class, () -> service.deleteForSubject("7", 999));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        assertEquals("Transaction not found", ex.getReason());
    }

    @Test
    void deleteThrows404ForNonpositiveIdWithoutQuery() {
        for (long id : new long[] { 0, -1, -999 }) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.deleteForSubject("7", id));
            assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void updateAcquiresUserLockBeforeTransactionAndCategoryLocksAndRejectsMissingUser() {
        var req = updateReq("EXPENSE", 10L);
        var updated = new TransactionResponse(123, 10L, "EXPENSE", "Dinner", req.amount(),
                null, date, "Updated note", "MANUAL");
        when(repository.findExistingForUpdate(123, 7)).thenReturn(Optional.of(new TransactionRepository.ExistingTransactionForUpdate("MANUAL")));
        when(repository.findVisibleCategoryForUpdate(10, 7)).thenReturn(Optional.of(new TransactionRepository.CategoryForCreation("EXPENSE", true)));
        when(repository.updateManual(eq(123L), eq(7L), any())).thenReturn(1);
        when(repository.findByIdAndUserId(123, 7)).thenReturn(Optional.of(updated));

        service.updateForSubject("7", 123, req);

        var order = inOrder(repository);
        order.verify(repository).lockUser(7L);
        order.verify(repository).findExistingForUpdate(123L, 7L);
        order.verify(repository).findVisibleCategoryForUpdate(10L, 7L);
        order.verify(repository).updateManual(eq(123L), eq(7L), any());

        reset(repository);
        when(repository.lockUser(7L)).thenReturn(false);
        var ex = assertThrows(ResponseStatusException.class, () -> service.updateForSubject("7", 123, req));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        verify(repository, never()).findExistingForUpdate(anyLong(), anyLong());
        verify(repository, never()).findVisibleCategoryForUpdate(anyLong(), anyLong());
        verify(repository, never()).updateManual(anyLong(), anyLong(), any());
    }

    @Test
    void deleteAcquiresUserLockBeforeSoftDeleteAndRejectsMissingUser() {
        when(repository.softDelete(123, 7)).thenReturn(1);
        service.deleteForSubject("7", 123);

        var order = inOrder(repository);
        order.verify(repository).lockUser(7L);
        order.verify(repository).softDelete(123L, 7L);

        reset(repository);
        when(repository.lockUser(7L)).thenReturn(false);
        var ex = assertThrows(ResponseStatusException.class, () -> service.deleteForSubject("7", 123));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        verify(repository, never()).softDelete(anyLong(), anyLong());
    }
}

