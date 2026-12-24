package com.moneylens.backend.budget;

import com.moneylens.backend.budget.MonthlyBudgetRepository.CategoryLookupRow;
import com.moneylens.backend.budget.MonthlyBudgetRepository.CategoryMonthlyExpenseRow;
import com.moneylens.backend.budget.MonthlyBudgetRepository.MonthlyBudgetRow;
import com.moneylens.backend.budget.MonthlyBudgetRepository.OverallMonthlyExpenseRow;
import com.moneylens.backend.budget.dto.BudgetCalculationStatus;
import com.moneylens.backend.budget.dto.CategoryBudgetSummaryResponse;
import com.moneylens.backend.budget.dto.CreateMonthlyBudgetRequest;
import com.moneylens.backend.budget.dto.MonthlyBudgetResponse;
import com.moneylens.backend.budget.dto.MonthlyBudgetSummaryResponse;
import com.moneylens.backend.budget.dto.OverallBudgetSummaryResponse;
import com.moneylens.backend.budget.dto.UpdateMonthlyBudgetRequest;
import com.moneylens.backend.category.AuthenticatedUserResolver;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MonthlyBudgetService {

    static final long MAX_LIMIT_VND = 999_999_999_999_999L;
    private static final BigDecimal MAX_LIMIT_DECIMAL = BigDecimal.valueOf(MAX_LIMIT_VND);
    private static final BigDecimal LONG_MIN_DECIMAL = BigDecimal.valueOf(Long.MIN_VALUE);
    private static final BigDecimal LONG_MAX_DECIMAL = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal EIGHT = BigDecimal.valueOf(8);
    private static final Pattern CANONICAL_MONTH = Pattern.compile("^[1-9][0-9]{3}-(0[1-9]|1[0-2])$");

    private static final String FRACTIONAL_MESSAGE =
            "Expense transactions contain fractional VND amounts that cannot be represented as exact integer VND";
    private static final String OVERFLOW_MESSAGE =
            "Calculated budget spending exceeds supported 64-bit integer VND range";

    private final MonthlyBudgetRepository repository;
    private final AuthenticatedUserResolver userResolver;

    public MonthlyBudgetService(
            MonthlyBudgetRepository repository,
            AuthenticatedUserResolver userResolver
    ) {
        this.repository = repository;
        this.userResolver = userResolver;
    }

    public List<MonthlyBudgetResponse> listForSubject(String subject, String monthFilter) {
        long userId = userResolver.resolveUserId(subject);
        String normalizedMonth = monthFilter == null ? null : normalizeMonth(monthFilter).toString();
        return repository.findByUserId(userId, normalizedMonth)
                .stream()
                .map(MonthlyBudgetService::toResponse)
                .toList();
    }

    public MonthlyBudgetResponse getForSubject(String subject, long budgetId) {
        long userId = userResolver.resolveUserId(subject);
        if (budgetId <= 0) {
            throw notFound("Budget not found");
        }
        return repository.findByIdAndUserId(budgetId, userId)
                .map(MonthlyBudgetService::toResponse)
                .orElseThrow(() -> notFound("Budget not found"));
    }

    /**
     * MVP-05D3Q global lock order:
     * 1. users(user_id) FOR UPDATE [X] (serializes per-user finance mutations and blocks TransactionService S locks)
     * 2. categories(category_id) FOR UPDATE [X] (when categoryId != null; matches CategoryService & TransactionService)
     * 3. Non-locking duplicate check on monthly_budgets (avoids InnoDB gap locks on missing rows) + DB unique constraint
     */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public MonthlyBudgetResponse createForSubject(String subject, CreateMonthlyBudgetRequest request) {
        long userId = userResolver.resolveUserId(subject);
        if (request == null) {
            throw badRequest("Budget request is required");
        }
        YearMonth month = normalizeMonth(request.month());
        Long categoryId = normalizeOptionalCategoryId(request.categoryId());
        long limitAmount = normalizeLimitAmount(request.limitAmount());
        String note = normalizeNote(request.note());

        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        Long categoryOwnerScope = null;
        if (categoryId != null) {
            CategoryLookupRow category = repository.findCategoryByIdForUpdate(categoryId)
                    .orElseThrow(() -> notFound("Category not found"));
            if (category.userId() != null && !category.userId().equals(userId)) {
                throw notFound("Category not found");
            }
            if (!"EXPENSE".equals(category.type())) {
                throw badRequest("Only EXPENSE categories can be used for budgets");
            }
            if (!category.active()) {
                throw conflict("Archived category cannot be used for a new budget");
            }
            categoryOwnerScope = category.userId() == null ? 0L : userId;
        }

        String monthString = month.toString();
        String scopeKey = categoryId == null ? "OVERALL" : "CAT:" + categoryId;
        if (repository.findByUserIdAndMonthAndScope(userId, monthString, scopeKey).isPresent()) {
            throw conflict("Monthly budget already exists for this month and scope");
        }

        final long budgetId;
        try {
            budgetId = repository.insertBudget(
                    userId,
                    monthString,
                    categoryId,
                    categoryOwnerScope,
                    limitAmount,
                    note
            );
        } catch (DataIntegrityViolationException ex) {
            throw conflict("Monthly budget already exists or violates integrity constraints");
        }

        return repository.findByIdAndUserId(budgetId, userId)
                .map(MonthlyBudgetService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Created budget could not be read back"));
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public MonthlyBudgetResponse updateForSubject(
            String subject,
            long budgetId,
            UpdateMonthlyBudgetRequest request
    ) {
        long userId = userResolver.resolveUserId(subject);
        if (budgetId <= 0) {
            throw notFound("Budget not found");
        }
        if (request == null) {
            throw badRequest("Budget request is required");
        }
        long limitAmount = normalizeLimitAmount(request.limitAmount());
        String note = normalizeNote(request.note());

        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        MonthlyBudgetRepository.MonthlyBudgetLockRow existing = repository.findByIdForUpdate(budgetId)
                .orElseThrow(() -> notFound("Budget not found"));
        if (existing.userId() != userId) {
            throw notFound("Budget not found");
        }
        if (existing.categoryId() != null) {
            String categoryType = repository.findCategoryTypeById(existing.categoryId()).orElse(null);
            if (!"EXPENSE".equals(categoryType)) {
                throw conflict("Category associated with this budget is no longer an EXPENSE category");
            }
        }

        int updated = repository.updateBudget(budgetId, userId, limitAmount, note);
        if (updated != 1) {
            throw notFound("Budget not found");
        }

        return repository.findByIdAndUserId(budgetId, userId)
                .map(MonthlyBudgetService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Updated budget could not be read back"));
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void deleteForSubject(String subject, long budgetId) {
        long userId = userResolver.resolveUserId(subject);
        if (budgetId <= 0) {
            throw notFound("Budget not found");
        }
        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }
        int deleted = repository.deleteBudget(budgetId, userId);
        if (deleted != 1) {
            throw notFound("Budget not found");
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MonthlyBudgetSummaryResponse getSummaryForSubject(String subject, String monthInput) {
        long userId = userResolver.resolveUserId(subject);
        YearMonth yearMonth = normalizeMonth(monthInput);
        String month = yearMonth.toString();
        LocalDate periodStartDate = yearMonth.atDay(1);
        LocalDate periodEndExclusiveDate = yearMonth.plusMonths(1).atDay(1);
        LocalDateTime periodStart = periodStartDate.atStartOfDay();
        LocalDateTime periodEndExclusive = periodEndExclusiveDate.atStartOfDay();

        List<MonthlyBudgetRow> budgets = repository.findByUserId(userId, month);
        OverallMonthlyExpenseRow overallExpense = repository.findOverallMonthlyExpense(
                userId, periodStart, periodEndExclusive
        );
        List<CategoryMonthlyExpenseRow> categoryExpenses = repository.findCategoryMonthlyExpenses(
                userId, periodStart, periodEndExclusive
        );

        return buildSummary(
                month,
                periodStartDate,
                periodEndExclusiveDate,
                budgets,
                overallExpense,
                categoryExpenses
        );
    }

    static MonthlyBudgetSummaryResponse buildSummary(
            String month,
            LocalDate periodStart,
            LocalDate periodEndExclusive,
            List<MonthlyBudgetRow> budgets,
            OverallMonthlyExpenseRow overallExpense,
            List<CategoryMonthlyExpenseRow> categoryExpenses
    ) {
        if (overallExpense == null
                || overallExpense.totalExpense() == null
                || overallExpense.uncategorizedExpense() == null
                || overallExpense.totalExpense().signum() < 0
                || overallExpense.uncategorizedExpense().signum() < 0) {
            throw new IllegalStateException("Corrupted aggregate expense amounts for budget summary");
        }

        SpendingEvaluation overallEval = evaluateSpending(
                overallExpense.totalExpense(),
                overallExpense.fractionalTransactionCount()
        );
        SpendingEvaluation uncategorizedEval = evaluateSpending(
                overallExpense.uncategorizedExpense(),
                overallExpense.uncategorizedFractionalCount()
        );

        Map<Long, CategoryMonthlyExpenseRow> categoryExpenseMap = new HashMap<>();
        for (CategoryMonthlyExpenseRow row : categoryExpenses) {
            if (row.totalExpense() == null || row.totalExpense().signum() < 0) {
                throw new IllegalStateException("Corrupted category expense amounts for budget summary");
            }
            categoryExpenseMap.put(row.categoryId(), row);
        }

        OverallBudgetSummaryResponse overallBudgetSummary = null;
        var categoryBudgetSummaries = new ArrayList<CategoryBudgetSummaryResponse>();

        for (MonthlyBudgetRow budget : budgets) {
            if (budget.categoryId() == null) {
                overallBudgetSummary = evaluateOverallBudget(budget, overallEval);
            } else {
                CategoryMonthlyExpenseRow catExpense = categoryExpenseMap.get(budget.categoryId());
                categoryBudgetSummaries.add(evaluateCategoryBudget(budget, catExpense));
            }
        }

        return new MonthlyBudgetSummaryResponse(
                month,
                periodStart,
                periodEndExclusive,
                overallEval.status(),
                overallEval.message(),
                overallEval.amountLong(),
                uncategorizedEval.amountLong(),
                overallExpense.expenseTransactionCount(),
                overallBudgetSummary,
                List.copyOf(categoryBudgetSummaries)
        );
    }

    private record SpendingEvaluation(
            BudgetCalculationStatus status,
            String message,
            Long amountLong
    ) {}

    private static SpendingEvaluation evaluateSpending(BigDecimal amount, long fractionalCount) {
        if (fractionalCount > 0 || !isWholeInteger(amount)) {
            return new SpendingEvaluation(
                    BudgetCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT,
                    FRACTIONAL_MESSAGE,
                    null
            );
        }
        if (!fitsSignedLong(amount)) {
            return new SpendingEvaluation(
                    BudgetCalculationStatus.UNAVAILABLE_OVERFLOW,
                    OVERFLOW_MESSAGE,
                    null
            );
        }
        return new SpendingEvaluation(
                BudgetCalculationStatus.AVAILABLE,
                null,
                amount.longValueExact()
        );
    }

    private record EvaluatedLimitMetrics(
            Long spentAmount,
            Long remainingAmount,
            Long overspentAmount,
            Long usagePercent,
            BigDecimal exactUsagePercent,
            boolean nearLimit,
            boolean overspent,
            BudgetCalculationStatus status,
            String message
    ) {}

    private static EvaluatedLimitMetrics evaluateAgainstLimit(long limitAmount, SpendingEvaluation spending) {
        if (spending.status() != BudgetCalculationStatus.AVAILABLE || spending.amountLong() == null) {
            return new EvaluatedLimitMetrics(
                    null,
                    null,
                    null,
                    null,
                    null,
                    false,
                    false,
                    spending.status(),
                    spending.message()
            );
        }

        long spentLong = spending.amountLong();
        BigDecimal limitBd = BigDecimal.valueOf(limitAmount);
        BigDecimal spentBd = BigDecimal.valueOf(spentLong);
        BigDecimal remainingBd = limitBd.subtract(spentBd);
        boolean isOverspent = spentLong > limitAmount;
        BigDecimal overspentBd = isOverspent ? spentBd.subtract(limitBd) : BigDecimal.ZERO;
        BigDecimal floorPercentBd = spentBd.multiply(HUNDRED).divide(limitBd, 0, RoundingMode.DOWN);
        BigDecimal exactPercentBd = spentBd.multiply(HUNDRED).divide(limitBd, 2, RoundingMode.HALF_UP);

        if (!fitsSignedLong(remainingBd) || !fitsSignedLong(overspentBd) || !fitsSignedLong(floorPercentBd)) {
            return new EvaluatedLimitMetrics(
                    null,
                    null,
                    null,
                    null,
                    null,
                    false,
                    false,
                    BudgetCalculationStatus.UNAVAILABLE_OVERFLOW,
                    OVERFLOW_MESSAGE
            );
        }

        boolean isNearLimit = spentBd.multiply(BigDecimal.TEN).compareTo(limitBd.multiply(EIGHT)) >= 0;
        return new EvaluatedLimitMetrics(
                spentLong,
                remainingBd.longValueExact(),
                overspentBd.longValueExact(),
                floorPercentBd.longValueExact(),
                exactPercentBd,
                isNearLimit,
                isOverspent,
                BudgetCalculationStatus.AVAILABLE,
                null
        );
    }

    private static OverallBudgetSummaryResponse evaluateOverallBudget(
            MonthlyBudgetRow budget,
            SpendingEvaluation overallEval
    ) {
        EvaluatedLimitMetrics m = evaluateAgainstLimit(budget.limitAmount(), overallEval);
        return new OverallBudgetSummaryResponse(
                budget.budgetId(),
                budget.month(),
                budget.limitAmount(),
                budget.note(),
                m.spentAmount(),
                m.remainingAmount(),
                m.overspentAmount(),
                m.usagePercent(),
                m.exactUsagePercent(),
                m.nearLimit(),
                m.overspent(),
                m.status(),
                m.message()
        );
    }

    private static CategoryBudgetSummaryResponse evaluateCategoryBudget(
            MonthlyBudgetRow budget,
            CategoryMonthlyExpenseRow expenseRow
    ) {
        BigDecimal total = expenseRow == null ? BigDecimal.ZERO : expenseRow.totalExpense();
        long fractionalCount = expenseRow == null ? 0L : expenseRow.fractionalTransactionCount();
        long txCount = expenseRow == null ? 0L : expenseRow.expenseTransactionCount();

        SpendingEvaluation catEval = evaluateSpending(total, fractionalCount);
        EvaluatedLimitMetrics m = evaluateAgainstLimit(budget.limitAmount(), catEval);
        boolean active = Boolean.TRUE.equals(budget.categoryActive());
        return new CategoryBudgetSummaryResponse(
                budget.budgetId(),
                budget.month(),
                budget.categoryId(),
                budget.categoryName(),
                budget.categoryType(),
                Boolean.TRUE.equals(budget.categorySystem()),
                active,
                !active,
                budget.limitAmount(),
                budget.note(),
                m.spentAmount(),
                m.remainingAmount(),
                m.overspentAmount(),
                m.usagePercent(),
                m.exactUsagePercent(),
                m.nearLimit(),
                m.overspent(),
                txCount,
                m.status(),
                m.message()
        );
    }

    static MonthlyBudgetResponse toResponse(MonthlyBudgetRow row) {
        boolean isOverall = row.categoryId() == null;
        Boolean categoryArchived = row.categoryActive() == null ? null : !row.categoryActive();
        return new MonthlyBudgetResponse(
                row.budgetId(),
                row.month(),
                isOverall ? "OVERALL" : "CATEGORY",
                row.categoryId(),
                row.categoryName(),
                row.categoryType(),
                row.categorySystem(),
                row.categoryActive(),
                categoryArchived,
                row.limitAmount(),
                row.note(),
                row.createdAt(),
                row.updatedAt()
        );
    }

    private static YearMonth normalizeMonth(String month) {
        if (month == null || month.isBlank()) {
            throw badRequest("Month must use canonical YYYY-MM format");
        }
        String stripped = month.strip();
        if (!CANONICAL_MONTH.matcher(stripped).matches()) {
            throw badRequest("Month must use canonical YYYY-MM format");
        }
        try {
            return YearMonth.parse(stripped);
        } catch (DateTimeParseException ex) {
            throw badRequest("Month must use canonical YYYY-MM format");
        }
    }

    private static Long normalizeOptionalCategoryId(Long categoryId) {
        if (categoryId == null) {
            return null;
        }
        if (categoryId <= 0) {
            throw badRequest("Valid categoryId is required");
        }
        return categoryId;
    }

    private static long normalizeLimitAmount(BigDecimal limitAmount) {
        if (limitAmount == null) {
            throw badRequest("Budget limitAmount is required");
        }
        if (limitAmount.stripTrailingZeros().scale() > 0) {
            throw badRequest("Budget limitAmount must be a whole integer VND amount");
        }
        if (limitAmount.compareTo(BigDecimal.ONE) < 0 || limitAmount.compareTo(MAX_LIMIT_DECIMAL) > 0) {
            throw badRequest("Budget limitAmount must be between 1 and 999999999999999");
        }
        return limitAmount.longValueExact();
    }

    private static String normalizeNote(String note) {
        if (note == null) {
            return null;
        }
        String stripped = note.strip();
        if (stripped.length() > 500) {
            throw badRequest("Budget note must not exceed 500 characters");
        }
        return stripped.isEmpty() ? null : stripped;
    }

    private static boolean isWholeInteger(BigDecimal value) {
        return value.stripTrailingZeros().scale() <= 0;
    }

    private static boolean fitsSignedLong(BigDecimal value) {
        return isWholeInteger(value)
                && value.compareTo(LONG_MIN_DECIMAL) >= 0
                && value.compareTo(LONG_MAX_DECIMAL) <= 0;
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    private static ResponseStatusException notFound(String reason) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, reason);
    }
}
