package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TransactionCreateServiceTest {
    private final TransactionRepository repository = mock(TransactionRepository.class);
    private final TransactionService service = new TransactionService(repository);
    private final LocalDateTime date = LocalDateTime.of(2026, 11, 21, 8, 30);

    @org.junit.jupiter.api.BeforeEach
    void stubUserLock() {
        when(repository.lockUser(anyLong())).thenReturn(true);
    }

    private CreateTransactionRequest request(String type, Long category) {
        return new CreateTransactionRequest(type, "Breakfast", new BigDecimal("35000.00"), date, category, "Note");
    }

    @Test void createsIncomeAndExpenseWithoutCategoryUsingGeneratedIdAndReadback() {
        for (String type : new String[] { "INCOME", "EXPENSE" }) {
            reset(repository);
            when(repository.lockUser(7L)).thenReturn(true);
            var input = request(type, null);
            var saved = new TransactionResponse(91, null, type, "Breakfast", input.amount(), null, date, "Note", "MANUAL");
            when(repository.insertManual(7, input)).thenReturn(91L);
            when(repository.findCreatedByIdAndUserId(91, 7)).thenReturn(saved);
            assertEquals(saved, service.createForSubject("7", input));
            verify(repository).insertManual(7, input);
            verify(repository).findCreatedByIdAndUserId(91, 7);
            verify(repository, never()).findVisibleCategoryForUpdate(anyLong(), anyLong());
        }
    }

    @Test void allowsVisiblePersonalAndSharedCategories() {
        // SQL visibility (personal OR shared) is separately verified in the repository test.
        for (long category : new long[] { 9, 10 }) {
            when(repository.findVisibleCategoryForUpdate(category, 7))
                    .thenReturn(Optional.of(new TransactionRepository.CategoryForCreation("EXPENSE", true)));
            service.createForSubject("7", request("EXPENSE", category));
            verify(repository).findVisibleCategoryForUpdate(category, 7);
            verify(repository).insertManual(7, request("EXPENSE", category));
        }
    }

    @Test void missingAndForeignCategoriesReturnSame404WithoutInsert() {
        when(repository.findVisibleCategoryForUpdate(anyLong(), eq(7L))).thenReturn(Optional.empty());
        for (long category : new long[] { 404, 999 }) {
            var error = assertThrows(ResponseStatusException.class,
                    () -> service.createForSubject("7", request("EXPENSE", category)));
            assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
            assertEquals("Category not found", error.getReason());
        }
        verify(repository, never()).insertManual(anyLong(), any());
    }

    @Test void inactiveCategoryIs403AndWrongTypeIs400WithoutInsert() {
        when(repository.findVisibleCategoryForUpdate(9, 7))
                .thenReturn(Optional.of(new TransactionRepository.CategoryForCreation("EXPENSE", false)));
        var inactive = assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("7", request("EXPENSE", 9L)));
        assertEquals(HttpStatus.FORBIDDEN, inactive.getStatusCode());
        when(repository.findVisibleCategoryForUpdate(9, 7))
                .thenReturn(Optional.of(new TransactionRepository.CategoryForCreation("INCOME", true)));
        var wrongType = assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("7", request("EXPENSE", 9L)));
        assertEquals(HttpStatus.BAD_REQUEST, wrongType.getStatusCode());
        verify(repository, never()).insertManual(anyLong(), any());
    }

    @Test void invalidAmountsNeverReachRepository() {
        for (String amount : new String[] { "0", "-1", "10000000000000.00", "1.001", "1.000" }) {
            var input = new CreateTransactionRequest("EXPENSE", "Breakfast", new BigDecimal(amount), date, null, null);
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                    () -> service.createForSubject("7", input)).getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test void invalidFieldsAndSqlDateRangeNeverReachRepository() {
        for (var input : java.util.Arrays.asList(
                new CreateTransactionRequest("OTHER", "Title", BigDecimal.ONE, date, null, null),
                new CreateTransactionRequest("EXPENSE", "  ", BigDecimal.ONE, date, null, null),
                new CreateTransactionRequest("EXPENSE", "a".repeat(181), BigDecimal.ONE, date, null, null),
                new CreateTransactionRequest("EXPENSE", "Title", BigDecimal.ONE, null, null, null),
                new CreateTransactionRequest("EXPENSE", "Title", BigDecimal.ONE, date.withYear(999), null, null),
                new CreateTransactionRequest("EXPENSE", "Title", BigDecimal.ONE, date.withNano(1), null, null),
                new CreateTransactionRequest("EXPENSE", "Title", BigDecimal.ONE, date, 0L, null),
                new CreateTransactionRequest("EXPENSE", "Title", BigDecimal.ONE, date, null, "é".repeat(32768)),
                new CreateTransactionRequest("EXPENSE", "Title", null, date, null, null),
                null)) {
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                    () -> service.createForSubject("7", input)).getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test void invalidSubjectReturns401WithoutInsert() {
        for (String subject : new String[] { null, "", "abc", "-1", "0" }) {
            assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                    () -> service.createForSubject(subject, request("EXPENSE", null))).getStatusCode());
        }
        verifyNoInteractions(repository);
    }

    @Test void maximumAmountAndTrimmedTitleAreNotRounded() {
        var input = new CreateTransactionRequest("INCOME", " Salary ", new BigDecimal("9999999999999.99"), date, null, null);
        service.createForSubject("7", input);
        verify(repository).insertManual(7, new CreateTransactionRequest("INCOME", "Salary", input.amount(), date, null, null));
    }

    @Test void createAcquiresUserLockBeforeCategoryAndInsertAndRejectsMissingUser() {
        when(repository.findVisibleCategoryForUpdate(9L, 7L))
                .thenReturn(Optional.of(new TransactionRepository.CategoryForCreation("EXPENSE", true)));
        when(repository.insertManual(eq(7L), any())).thenReturn(55L);
        var expected = new TransactionResponse(55, 9L, "EXPENSE", "Breakfast", new BigDecimal("35000.00"),
                null, date, "Note", "MANUAL");
        when(repository.findCreatedByIdAndUserId(55L, 7L)).thenReturn(expected);

        assertEquals(expected, service.createForSubject("7", request("EXPENSE", 9L)));

        var order = inOrder(repository);
        order.verify(repository).lockUser(7L);
        order.verify(repository).findVisibleCategoryForUpdate(9L, 7L);
        order.verify(repository).insertManual(eq(7L), any());
        order.verify(repository).findCreatedByIdAndUserId(55L, 7L);

        reset(repository);
        when(repository.lockUser(7L)).thenReturn(false);
        var ex = assertThrows(ResponseStatusException.class,
                () -> service.createForSubject("7", request("EXPENSE", 9L)));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        verify(repository, never()).findVisibleCategoryForUpdate(anyLong(), anyLong());
        verify(repository, never()).insertManual(anyLong(), any());
    }
}
