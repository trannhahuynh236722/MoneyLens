package com.moneylens.backend.budget;

import com.moneylens.backend.budget.MonthlyBudgetRepository.MonthlyBudgetRow;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MonthlyBudgetRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final MonthlyBudgetRepository repository = new MonthlyBudgetRepository(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void lockOrderUsesForUpdateOnUserAndCategoryWhileScopeCheckIsNonLocking() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L))).thenReturn(List.of(101L));
        assertTrue(repository.lockUser(101L));
        var lockSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(lockSql.capture(), any(RowMapper.class), eq(101L));
        assertTrue(lockSql.getValue().contains("FROM users WHERE user_id = ? FOR UPDATE"));

        clearInvocations(jdbc);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(11L))).thenReturn(List.of());
        assertTrue(repository.findCategoryByIdForUpdate(11L).isEmpty());
        var catSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(catSql.capture(), any(RowMapper.class), eq(11L));
        assertTrue(catSql.getValue().contains("FROM categories"));
        assertTrue(catSql.getValue().contains("FOR UPDATE"));

        clearInvocations(jdbc);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L), eq("2026-11"), eq("OVERALL")))
                .thenReturn(List.of());
        assertTrue(repository.findByUserIdAndMonthAndScope(101L, "2026-11", "OVERALL").isEmpty());
        var scopeSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(scopeSql.capture(), any(RowMapper.class), eq(101L), eq("2026-11"), eq("OVERALL"));
        assertTrue(scopeSql.getValue().contains("FROM monthly_budgets mb"));
        assertFalse(scopeSql.getValue().contains("FOR UPDATE"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void listAndGetQueriesScopeByUserIdAndMapSystemAndPrivateCategories() throws Exception {
        var rs = mock(ResultSet.class);
        when(rs.getLong("budget_id")).thenReturn(5L);
        when(rs.getLong("user_id")).thenReturn(101L);
        when(rs.getString("budget_month")).thenReturn("2026-11");
        when(rs.getObject("category_id", Long.class)).thenReturn(10L);
        when(rs.getString("category_name")).thenReturn("QA shared expense");
        when(rs.getString("category_type")).thenReturn("EXPENSE");
        when(rs.getBoolean("category_system")).thenReturn(true);
        when(rs.getBoolean("category_active")).thenReturn(true);
        when(rs.getLong("limit_amount")).thenReturn(3000000L);
        when(rs.getString("note")).thenReturn("Monthly cap");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.parse("2026-11-28T10:00:00Z")));
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(Instant.parse("2026-11-28T11:00:00Z")));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L), eq("2026-11"))).thenAnswer(inv -> {
            RowMapper<MonthlyBudgetRow> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        var rows = repository.findByUserId(101L, "2026-11");
        assertEquals(1, rows.size());
        assertEquals(5L, rows.get(0).budgetId());
        assertEquals(10L, rows.get(0).categoryId());
        assertTrue(rows.get(0).categorySystem());
        assertTrue(rows.get(0).categoryActive());
        assertEquals(3000000L, rows.get(0).limitAmount());

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(101L), eq("2026-11"));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE mb.user_id = ? AND mb.budget_month = ?"));
        assertTrue(normalized.contains("LEFT JOIN categories c ON c.category_id = mb.category_id"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void spendingQueriesFilterByUserSoftDeleteExpenseTypeAndHalfOpenTransactionDateRange() throws Exception {
        var start = LocalDateTime.of(2026, 11, 1, 0, 0, 0);
        var end = LocalDateTime.of(2026, 12, 1, 0, 0, 0);

        var conn = mock(Connection.class);
        var ps = mock(PreparedStatement.class);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        var rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true);
        when(rs.getBigDecimal("total_expense")).thenReturn(new BigDecimal("150000.00"));
        when(rs.getBigDecimal("uncategorized_expense")).thenReturn(new BigDecimal("25000.00"));
        when(rs.getLong("fractional_count")).thenReturn(0L);
        when(rs.getLong("uncategorized_fractional_count")).thenReturn(0L);
        when(rs.getLong("expense_count")).thenReturn(3L);

        when(jdbc.query(any(PreparedStatementCreator.class), any(ResultSetExtractor.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            psc.createPreparedStatement(conn);
            ResultSetExtractor<?> extractor = inv.getArgument(1);
            return extractor.extractData(rs);
        });

        var overall = repository.findOverallMonthlyExpense(101L, start, end);
        assertEquals(new BigDecimal("150000.00"), overall.totalExpense());
        assertEquals(new BigDecimal("25000.00"), overall.uncategorizedExpense());
        assertEquals(3L, overall.expenseTransactionCount());

        var overallSql = ArgumentCaptor.forClass(String.class);
        verify(conn).prepareStatement(overallSql.capture());
        String normalized = overallSql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE t.user_id = ? AND t.deleted_at IS NULL AND t.transaction_type = 'EXPENSE'"));
        assertTrue(normalized.contains("AND t.transaction_date >= ? AND t.transaction_date < ?"));
        assertFalse(normalized.contains("transaction_wallet_assignments"));
        assertFalse(normalized.contains("wallet_transfers"));
        verify(ps).setLong(1, 101L);
        verify(ps).setObject(2, start);
        verify(ps).setObject(3, end);

        clearInvocations(conn, ps, jdbc);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            psc.createPreparedStatement(conn);
            return List.of();
        });

        repository.findCategoryMonthlyExpenses(101L, start, end);
        var catSql = ArgumentCaptor.forClass(String.class);
        verify(conn).prepareStatement(catSql.capture());
        String catNormalized = catSql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(catNormalized.contains("AND t.category_id IS NOT NULL"));
        assertTrue(catNormalized.contains("AND t.transaction_date >= ? AND t.transaction_date < ?"));
        assertTrue(catNormalized.contains("GROUP BY t.category_id"));
    }
}
