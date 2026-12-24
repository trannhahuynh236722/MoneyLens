package com.moneylens.backend.budget;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class MonthlyBudgetRepository {

    private final JdbcTemplate jdbcTemplate;

    public MonthlyBudgetRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record CategoryLookupRow(
            long categoryId,
            Long userId,
            String name,
            String type,
            boolean active
    ) {}

    public record MonthlyBudgetRow(
            long budgetId,
            long userId,
            String month,
            Long categoryId,
            String categoryName,
            String categoryType,
            Boolean categorySystem,
            Boolean categoryActive,
            long limitAmount,
            String note,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record OverallMonthlyExpenseRow(
            BigDecimal totalExpense,
            BigDecimal uncategorizedExpense,
            long fractionalTransactionCount,
            long uncategorizedFractionalCount,
            long expenseTransactionCount
    ) {}

    public record CategoryMonthlyExpenseRow(
            long categoryId,
            BigDecimal totalExpense,
            long fractionalTransactionCount,
            long expenseTransactionCount
    ) {}

    public boolean lockUser(long userId) {
        return !jdbcTemplate.query(
                "SELECT user_id FROM users WHERE user_id = ? FOR UPDATE",
                (rs, rowNum) -> rs.getLong("user_id"),
                userId
        ).isEmpty();
    }

    public Optional<CategoryLookupRow> findCategoryByIdForUpdate(long categoryId) {
        return jdbcTemplate.query("""
                SELECT category_id, user_id, name, type, is_active
                FROM categories
                WHERE category_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new CategoryLookupRow(
                rs.getLong("category_id"),
                rs.getObject("user_id", Long.class),
                rs.getString("name"),
                rs.getString("type"),
                rs.getBoolean("is_active")
        ), categoryId).stream().findFirst();
    }

    public Optional<MonthlyBudgetRow> findByIdAndUserId(long budgetId, long userId) {
        return jdbcTemplate.query("""
                SELECT mb.budget_id,
                       mb.user_id,
                       mb.budget_month,
                       mb.category_id,
                       c.name AS category_name,
                       c.type AS category_type,
                       CASE WHEN mb.category_id IS NULL THEN NULL
                            WHEN c.user_id IS NULL THEN 1
                            ELSE 0
                       END AS category_system,
                       c.is_active AS category_active,
                       mb.limit_amount,
                       mb.note,
                       mb.created_at,
                       mb.updated_at
                FROM monthly_budgets mb
                LEFT JOIN categories c ON c.category_id = mb.category_id
                WHERE mb.budget_id = ?
                  AND mb.user_id = ?
                """, (rs, rowNum) -> mapBudgetRow(rs), budgetId, userId).stream().findFirst();
    }

    public record MonthlyBudgetLockRow(
            long budgetId,
            long userId,
            Long categoryId
    ) {}

    public Optional<String> findCategoryTypeById(long categoryId) {
        return jdbcTemplate.query(
                "SELECT type FROM categories WHERE category_id = ?",
                (rs, rowNum) -> rs.getString("type"),
                categoryId
        ).stream().findFirst();
    }

    public Optional<MonthlyBudgetLockRow> findByIdForUpdate(long budgetId) {
        return jdbcTemplate.query("""
                SELECT budget_id, user_id, category_id
                FROM monthly_budgets
                WHERE budget_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new MonthlyBudgetLockRow(
                rs.getLong("budget_id"),
                rs.getLong("user_id"),
                rs.getObject("category_id", Long.class)
        ), budgetId).stream().findFirst();
    }

    public Optional<MonthlyBudgetRow> findByUserIdAndMonthAndScope(
            long userId,
            String month,
            String scopeKey
    ) {
        return jdbcTemplate.query("""
                SELECT mb.budget_id,
                       mb.user_id,
                       mb.budget_month,
                       mb.category_id,
                       c.name AS category_name,
                       c.type AS category_type,
                       CASE WHEN mb.category_id IS NULL THEN NULL
                            WHEN c.user_id IS NULL THEN 1
                            ELSE 0
                       END AS category_system,
                       c.is_active AS category_active,
                       mb.limit_amount,
                       mb.note,
                       mb.created_at,
                       mb.updated_at
                FROM monthly_budgets mb
                LEFT JOIN categories c ON c.category_id = mb.category_id
                WHERE mb.user_id = ?
                  AND mb.budget_month = ?
                  AND mb.scope_key = ?
                """, (rs, rowNum) -> mapBudgetRow(rs), userId, month, scopeKey).stream().findFirst();
    }

    public List<MonthlyBudgetRow> findByUserId(long userId, String monthFilter) {
        var sql = new StringBuilder("""
                SELECT mb.budget_id,
                       mb.user_id,
                       mb.budget_month,
                       mb.category_id,
                       c.name AS category_name,
                       c.type AS category_type,
                       CASE WHEN mb.category_id IS NULL THEN NULL
                            WHEN c.user_id IS NULL THEN 1
                            ELSE 0
                       END AS category_system,
                       c.is_active AS category_active,
                       mb.limit_amount,
                       mb.note,
                       mb.created_at,
                       mb.updated_at
                FROM monthly_budgets mb
                LEFT JOIN categories c ON c.category_id = mb.category_id
                WHERE mb.user_id = ?
                """);
        var params = new ArrayList<Object>();
        params.add(userId);
        if (monthFilter != null) {
            sql.append(" AND mb.budget_month = ?");
            params.add(monthFilter);
        }
        sql.append("""
                 ORDER BY mb.budget_month DESC,
                          CASE WHEN mb.category_id IS NULL THEN 0 ELSE 1 END ASC,
                          mb.category_id ASC,
                          mb.budget_id ASC
                """);
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapBudgetRow(rs), params.toArray());
    }

    public long insertBudget(
            long userId,
            String month,
            Long categoryId,
            Long categoryOwnerScope,
            long limitAmount,
            String note
    ) {
        String sql = """
                INSERT INTO monthly_budgets (
                    user_id, budget_month, category_id, category_owner_scope, limit_amount, note
                ) VALUES (?, ?, ?, ?, ?, ?)
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            statement.setString(2, month);
            if (categoryId == null) {
                statement.setNull(3, Types.BIGINT);
                statement.setNull(4, Types.BIGINT);
            } else {
                statement.setLong(3, categoryId);
                statement.setLong(4, categoryOwnerScope);
            }
            statement.setLong(5, limitAmount);
            if (note == null) {
                statement.setNull(6, Types.VARCHAR);
            } else {
                statement.setString(6, note);
            }
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (count != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("Monthly budget creation did not return a generated ID");
        }
        return id.longValue();
    }

    public int updateBudget(long budgetId, long userId, long limitAmount, String note) {
        String sql = """
                UPDATE monthly_budgets
                SET limit_amount = ?,
                    note = ?
                WHERE budget_id = ?
                  AND user_id = ?
                """;
        return jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql);
            statement.setLong(1, limitAmount);
            if (note == null) {
                statement.setNull(2, Types.VARCHAR);
            } else {
                statement.setString(2, note);
            }
            statement.setLong(3, budgetId);
            statement.setLong(4, userId);
            return statement;
        });
    }

    public int deleteBudget(long budgetId, long userId) {
        return jdbcTemplate.update("""
                DELETE FROM monthly_budgets
                WHERE budget_id = ?
                  AND user_id = ?
                """, budgetId, userId);
    }

    public OverallMonthlyExpenseRow findOverallMonthlyExpense(
            long userId,
            LocalDateTime periodStart,
            LocalDateTime periodEndExclusive
    ) {
        String sql = """
                SELECT COALESCE(SUM(t.amount), 0.00) AS total_expense,
                       COALESCE(SUM(CASE WHEN t.category_id IS NULL THEN t.amount ELSE 0.00 END), 0.00)
                           AS uncategorized_expense,
                       COALESCE(SUM(CASE WHEN t.amount <> TRUNCATE(t.amount, 0) THEN 1 ELSE 0 END), 0)
                           AS fractional_count,
                       COALESCE(SUM(CASE WHEN t.category_id IS NULL AND t.amount <> TRUNCATE(t.amount, 0) THEN 1 ELSE 0 END), 0)
                           AS uncategorized_fractional_count,
                       COUNT(t.transaction_id) AS expense_count
                FROM transactions t
                WHERE t.user_id = ?
                  AND t.deleted_at IS NULL
                  AND t.transaction_type = 'EXPENSE'
                  AND t.transaction_date >= ?
                  AND t.transaction_date < ?
                """;
        return jdbcTemplate.query(connection -> {
            var statement = connection.prepareStatement(sql);
            statement.setLong(1, userId);
            statement.setObject(2, periodStart);
            statement.setObject(3, periodEndExclusive);
            return statement;
        }, rs -> {
            if (!rs.next()) {
                return new OverallMonthlyExpenseRow(BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L, 0L);
            }
            return new OverallMonthlyExpenseRow(
                    rs.getBigDecimal("total_expense"),
                    rs.getBigDecimal("uncategorized_expense"),
                    rs.getLong("fractional_count"),
                    rs.getLong("uncategorized_fractional_count"),
                    rs.getLong("expense_count")
            );
        });
    }

    public List<CategoryMonthlyExpenseRow> findCategoryMonthlyExpenses(
            long userId,
            LocalDateTime periodStart,
            LocalDateTime periodEndExclusive
    ) {
        String sql = """
                SELECT t.category_id,
                       COALESCE(SUM(t.amount), 0.00) AS category_expense,
                       COALESCE(SUM(CASE WHEN t.amount <> TRUNCATE(t.amount, 0) THEN 1 ELSE 0 END), 0)
                           AS fractional_count,
                       COUNT(t.transaction_id) AS expense_count
                FROM transactions t
                WHERE t.user_id = ?
                  AND t.deleted_at IS NULL
                  AND t.transaction_type = 'EXPENSE'
                  AND t.category_id IS NOT NULL
                  AND t.transaction_date >= ?
                  AND t.transaction_date < ?
                GROUP BY t.category_id
                """;
        return jdbcTemplate.query(connection -> {
            var statement = connection.prepareStatement(sql);
            statement.setLong(1, userId);
            statement.setObject(2, periodStart);
            statement.setObject(3, periodEndExclusive);
            return statement;
        }, (rs, rowNum) -> new CategoryMonthlyExpenseRow(
                rs.getLong("category_id"),
                rs.getBigDecimal("category_expense"),
                rs.getLong("fractional_count"),
                rs.getLong("expense_count")
        ));
    }

    private static MonthlyBudgetRow mapBudgetRow(ResultSet rs) throws SQLException {
        Long categoryId = rs.getObject("category_id", Long.class);
        Boolean categorySystem = null;
        Boolean categoryActive = null;
        if (categoryId != null) {
            categorySystem = rs.getBoolean("category_system");
            categoryActive = rs.getBoolean("category_active");
        }
        return new MonthlyBudgetRow(
                rs.getLong("budget_id"),
                rs.getLong("user_id"),
                rs.getString("budget_month"),
                categoryId,
                rs.getString("category_name"),
                rs.getString("category_type"),
                categorySystem,
                categoryActive,
                rs.getLong("limit_amount"),
                rs.getString("note"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at"))
        );
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
