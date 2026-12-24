package com.moneylens.backend.budget;

import com.moneylens.backend.budget.MonthlyBudgetRepository.CategoryLookupRow;
import com.moneylens.backend.budget.MonthlyBudgetRepository.CategoryMonthlyExpenseRow;
import com.moneylens.backend.budget.MonthlyBudgetRepository.MonthlyBudgetRow;
import com.moneylens.backend.budget.MonthlyBudgetRepository.OverallMonthlyExpenseRow;
import com.moneylens.backend.budget.dto.BudgetCalculationStatus;
import com.moneylens.backend.budget.dto.CreateMonthlyBudgetRequest;
import com.moneylens.backend.budget.dto.UpdateMonthlyBudgetRequest;
import com.moneylens.backend.category.AuthenticatedUserResolver;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MonthlyBudgetServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");

    private final MonthlyBudgetRepository repository = mock(MonthlyBudgetRepository.class);
    private final MonthlyBudgetService service = new MonthlyBudgetService(
            repository, new AuthenticatedUserResolver());

    @Test
    void rejectsInvalidSubjectsAndMalformedInputsBeforeLocking() {
        for (String badSubject : new String[]{null, "", "abc", "0", "-1"}) {
            var ex = assertThrows(ResponseStatusException.class, () -> service.createForSubject(
                    badSubject, new CreateMonthlyBudgetRequest("2026-11", null, BigDecimal.valueOf(100000), null)));
            assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        }

        List<CreateMonthlyBudgetRequest> badRequests = List.of(
                new CreateMonthlyBudgetRequest(null, null, BigDecimal.valueOf(100000), null),
                new CreateMonthlyBudgetRequest(" ", null, BigDecimal.valueOf(100000), null),
                new CreateMonthlyBudgetRequest("2026-1", null, BigDecimal.valueOf(100000), null),
                new CreateMonthlyBudgetRequest("2026-13", null, BigDecimal.valueOf(100000), null),
                new CreateMonthlyBudgetRequest("2026-00", null, BigDecimal.valueOf(100000), null),
                new CreateMonthlyBudgetRequest("0999-11", null, BigDecimal.valueOf(100000), null),
                new CreateMonthlyBudgetRequest("2026-11-01", null, BigDecimal.valueOf(100000), null),
                new CreateMonthlyBudgetRequest("2026-11", 0L, BigDecimal.valueOf(100000), null),
                new CreateMonthlyBudgetRequest("2026-11", -5L, BigDecimal.valueOf(100000), null),
                new CreateMonthlyBudgetRequest("2026-11", null, null, null),
                new CreateMonthlyBudgetRequest("2026-11", null, BigDecimal.ZERO, null),
                new CreateMonthlyBudgetRequest("2026-11", null, new BigDecimal("-100"), null),
                new CreateMonthlyBudgetRequest("2026-11", null, new BigDecimal("1000.50"), null),
                new CreateMonthlyBudgetRequest("2026-11", null, new BigDecimal("1000000000000000"), null),
                new CreateMonthlyBudgetRequest("2026-11", null, BigDecimal.valueOf(100000), "x".repeat(501))
        );
        for (CreateMonthlyBudgetRequest req : badRequests) {
            var ex = assertThrows(ResponseStatusException.class,
                    () -> service.createForSubject("101", req));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.getSummaryForSubject("101", "2026-13")).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.getForSubject("101", 0L)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.deleteForSubject("101", -1L)).getStatusCode());
        verifyNoInteractions(repository);
    }

    @Test
    void enforcesLockOrderAndSupportsSystemAndPrivateExpenseCategories() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findCategoryByIdForUpdate(10L))
                .thenReturn(Optional.of(new CategoryLookupRow(10L, null, "Food", "EXPENSE", true)));
        when(repository.findByUserIdAndMonthAndScope(101L, "2026-11", "CAT:10"))
                .thenReturn(Optional.empty());
        when(repository.insertBudget(101L, "2026-11", 10L, 0L, 2000000L, "Shared food"))
                .thenReturn(51L);
        when(repository.findByIdAndUserId(51L, 101L)).thenReturn(Optional.of(
                new MonthlyBudgetRow(51L, 101L, "2026-11", 10L, "Food", "EXPENSE", true, true, 2000000L, "Shared food", NOW, NOW)));

        var created = service.createForSubject("101",
                new CreateMonthlyBudgetRequest(" 2026-11 ", 10L, new BigDecimal("2000000.00"), "  Shared food  "));

        assertEquals(51L, created.budgetId());
        assertEquals("CATEGORY", created.scope());
        assertEquals(10L, created.categoryId());
        assertTrue(created.categorySystem());
        assertEquals(2000000L, created.limitAmount());
        assertEquals("Shared food", created.note());

        InOrder order = inOrder(repository);
        order.verify(repository).lockUser(101L);
        order.verify(repository).findCategoryByIdForUpdate(10L);
        order.verify(repository).findByUserIdAndMonthAndScope(101L, "2026-11", "CAT:10");
        order.verify(repository).insertBudget(101L, "2026-11", 10L, 0L, 2000000L, "Shared food");
    }

    @Test
    void rejectsForeignIncomeArchivedCategoriesAndDuplicateBudgets() {
        when(repository.lockUser(101L)).thenReturn(true);

        // Foreign category -> 404
        when(repository.findCategoryByIdForUpdate(12L))
                .thenReturn(Optional.of(new CategoryLookupRow(12L, 202L, "Other", "EXPENSE", true)));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () ->
                service.createForSubject("101", new CreateMonthlyBudgetRequest("2026-11", 12L, BigDecimal.TEN, null))).getStatusCode());

        // INCOME category -> 400
        when(repository.findCategoryByIdForUpdate(14L))
                .thenReturn(Optional.of(new CategoryLookupRow(14L, 101L, "Salary", "INCOME", true)));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                service.createForSubject("101", new CreateMonthlyBudgetRequest("2026-11", 14L, BigDecimal.TEN, null))).getStatusCode());

        // Archived category -> 409
        when(repository.findCategoryByIdForUpdate(13L))
                .thenReturn(Optional.of(new CategoryLookupRow(13L, 101L, "Old", "EXPENSE", false)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createForSubject("101", new CreateMonthlyBudgetRequest("2026-11", 13L, BigDecimal.TEN, null))).getStatusCode());

        // Duplicate overall budget -> 409
        when(repository.findByUserIdAndMonthAndScope(101L, "2026-11", "OVERALL"))
                .thenReturn(Optional.of(new MonthlyBudgetRow(1L, 101L, "2026-11", null, null, null, null, null, 1000L, null, NOW, NOW)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createForSubject("101", new CreateMonthlyBudgetRequest("2026-11", null, BigDecimal.TEN, null))).getStatusCode());

        // DB unique constraint race -> 409
        when(repository.findByUserIdAndMonthAndScope(101L, "2026-12", "OVERALL")).thenReturn(Optional.empty());
        when(repository.insertBudget(eq(101L), eq("2026-12"), isNull(), isNull(), eq(10L), isNull()))
                .thenThrow(new DuplicateKeyException("uq_mb_user_month_scope"));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.createForSubject("101", new CreateMonthlyBudgetRequest("2026-12", null, BigDecimal.TEN, null))).getStatusCode());
    }

    @Test
    void allowsUpdatingExistingBudgetEvenAfterCategoryIsArchived() {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findByIdForUpdate(7L)).thenReturn(Optional.of(
                new MonthlyBudgetRepository.MonthlyBudgetLockRow(7L, 101L, 13L)));
        when(repository.findCategoryTypeById(13L)).thenReturn(Optional.of("EXPENSE"));
        when(repository.updateBudget(7L, 101L, 250000L, "Adjusted")).thenReturn(1);
        when(repository.findByIdAndUserId(7L, 101L)).thenReturn(Optional.of(
                new MonthlyBudgetRow(7L, 101L, "2026-11", 13L, "Old", "EXPENSE", false, false, 250000L, "Adjusted", NOW, NOW)));

        var updated = service.updateForSubject("101", 7L,
                new UpdateMonthlyBudgetRequest(BigDecimal.valueOf(250000), " Adjusted "));
        assertEquals(250000L, updated.limitAmount());
        assertEquals("Adjusted", updated.note());
        assertTrue(updated.categoryArchived());
    }

    @Test
    void summaryCalculationsCoverEmptyNearLimitExactOverspentFractionalAndOverflow() {
        LocalDate start = LocalDate.of(2026, 11, 1);
        LocalDate end = LocalDate.of(2026, 12, 1);

        // 1. No configured budgets & empty spending month -> no fabricated limits
        var emptySummary = MonthlyBudgetService.buildSummary(
                "2026-11", start, end, List.of(),
                new OverallMonthlyExpenseRow(BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, 0L),
                List.of());
        assertEquals(BudgetCalculationStatus.AVAILABLE, emptySummary.overallSpendingStatus());
        assertEquals(0L, emptySummary.totalExpense());
        assertEquals(0L, emptySummary.uncategorizedExpense());
        assertNull(emptySummary.overallBudget());
        assertTrue(emptySummary.categoryBudgets().isEmpty());

        // 2. Near limit (80%), fully spent (100%), over-budget (150%), and null-category expenses
        var budgets = List.of(
                new MonthlyBudgetRow(1L, 101L, "2026-11", null, null, null, null, null, 1000000L, null, NOW, NOW),
                new MonthlyBudgetRow(2L, 101L, "2026-11", 10L, "Food", "EXPENSE", true, true, 500000L, null, NOW, NOW),
                new MonthlyBudgetRow(3L, 101L, "2026-11", 11L, "Travel", "EXPENSE", false, true, 400000L, null, NOW, NOW),
                new MonthlyBudgetRow(4L, 101L, "2026-11", 13L, "Zero", "EXPENSE", false, false, 200000L, null, NOW, NOW)
        );
        var summary = MonthlyBudgetService.buildSummary(
                "2026-11", start, end, budgets,
                new OverallMonthlyExpenseRow(new BigDecimal("1150000.00"), new BigDecimal("50000.00"), 0L, 0L, 4L),
                List.of(
                        new CategoryMonthlyExpenseRow(10L, new BigDecimal("500000.00"), 0L, 2L),
                        new CategoryMonthlyExpenseRow(11L, new BigDecimal("600000.00"), 0L, 1L)
                ));
        assertEquals(1150000L, summary.totalExpense());
        assertEquals(50000L, summary.uncategorizedExpense());
        assertEquals(4L, summary.expenseTransactionCount());

        var ov = summary.overallBudget();
        assertNotNull(ov);
        assertEquals(1150000L, ov.spentAmount());
        assertEquals(-150000L, ov.remainingAmount());
        assertEquals(150000L, ov.overspentAmount());
        assertEquals(115L, ov.usagePercent());
        assertEquals(0, new BigDecimal("115.00").compareTo(ov.exactUsagePercent()));
        assertTrue(ov.nearLimit());
        assertTrue(ov.overspent());

        var food = summary.categoryBudgets().get(0);
        assertEquals(500000L, food.spentAmount());
        assertEquals(0L, food.remainingAmount());
        assertEquals(0L, food.overspentAmount());
        assertEquals(100L, food.usagePercent());
        assertTrue(food.nearLimit());
        assertFalse(food.overspent());

        var travel = summary.categoryBudgets().get(1);
        assertEquals(600000L, travel.spentAmount());
        assertEquals(-200000L, travel.remainingAmount());
        assertEquals(200000L, travel.overspentAmount());
        assertEquals(150L, travel.usagePercent());
        assertTrue(travel.overspent());

        var zero = summary.categoryBudgets().get(2);
        assertEquals(0L, zero.spentAmount());
        assertEquals(200000L, zero.remainingAmount());
        assertEquals(0L, zero.overspentAmount());
        assertEquals(0L, zero.usagePercent());
        assertFalse(zero.nearLimit());
        assertTrue(zero.categoryArchived());

        // 3. Fractional amount in cat 11 leaves cat 10 AVAILABLE while marking cat 11 + overall UNAVAILABLE
        var fractional = MonthlyBudgetService.buildSummary(
                "2026-11", start, end, budgets.subList(0, 3),
                new OverallMonthlyExpenseRow(new BigDecimal("200000.50"), BigDecimal.ZERO, 1L, 0L, 2L),
                List.of(
                        new CategoryMonthlyExpenseRow(10L, new BigDecimal("100000.00"), 0L, 1L),
                        new CategoryMonthlyExpenseRow(11L, new BigDecimal("100000.50"), 1L, 1L)
                ));
        assertEquals(BudgetCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, fractional.overallSpendingStatus());
        assertNull(fractional.totalExpense());
        assertEquals(BudgetCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, fractional.overallBudget().calculationStatus());
        assertNull(fractional.overallBudget().spentAmount());
        assertNull(fractional.overallBudget().usagePercent());
        assertEquals(BudgetCalculationStatus.AVAILABLE, fractional.categoryBudgets().get(0).calculationStatus());
        assertEquals(100000L, fractional.categoryBudgets().get(0).spentAmount());
        assertEquals(BudgetCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, fractional.categoryBudgets().get(1).calculationStatus());
        assertNull(fractional.categoryBudgets().get(1).spentAmount());

        // 4. Overflow > Long.MAX_VALUE -> UNAVAILABLE_OVERFLOW (never wraps or substitutes 0)
        BigDecimal huge = BigDecimal.valueOf(Long.MAX_VALUE).add(BigDecimal.ONE);
        var overflow = MonthlyBudgetService.buildSummary(
                "2026-11", start, end, budgets.subList(0, 2),
                new OverallMonthlyExpenseRow(huge, BigDecimal.ZERO, 0L, 0L, 100L),
                List.of(new CategoryMonthlyExpenseRow(10L, huge, 0L, 100L)));
        assertEquals(BudgetCalculationStatus.UNAVAILABLE_OVERFLOW, overflow.overallSpendingStatus());
        assertNull(overflow.totalExpense());
        assertEquals(BudgetCalculationStatus.UNAVAILABLE_OVERFLOW, overflow.overallBudget().calculationStatus());
        assertNull(overflow.overallBudget().spentAmount());
        assertEquals(BudgetCalculationStatus.UNAVAILABLE_OVERFLOW, overflow.categoryBudgets().get(0).calculationStatus());
        assertNull(overflow.categoryBudgets().get(0).spentAmount());
    }
}
