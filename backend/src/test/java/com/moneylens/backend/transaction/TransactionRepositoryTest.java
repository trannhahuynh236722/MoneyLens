package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.TransactionResponse;
import com.moneylens.backend.transaction.dto.UpdateTransactionRequest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TransactionRepositoryTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TransactionRepository repository = new TransactionRepository(jdbc);

    @Test
    void queryBindsOwnerExcludesDeletedRowsAndOrdersDeterministically() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(7L))).thenReturn(List.of());

        assertEquals(List.of(), repository.findByUserId(7L));

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(7L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE transactions.user_id = ? AND transactions.deleted_at IS NULL"));
        assertTrue(normalized.endsWith("ORDER BY transaction_date DESC, transaction_id DESC"));
        assertFalse(normalized.contains("JOIN"));
        verifyNoMoreInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void mapsDecimalDatetimeAndNullableFieldsWithoutTimezoneConversion() throws Exception {
        var rs = mock(ResultSet.class);
        var date = LocalDateTime.of(2026, 11, 21, 16, 30, 45);
        var amount = new BigDecimal("9999999999999.99");
        when(rs.getLong("transaction_id")).thenReturn(123L);
        when(rs.getObject("category_id", Long.class)).thenReturn(9L);
        when(rs.getString("transaction_type")).thenReturn("EXPENSE");
        when(rs.getString("title")).thenReturn("Bữa trưa");
        when(rs.getBigDecimal("amount")).thenReturn(amount);
        when(rs.getString("merchant_name")).thenReturn("MoneyLens test");
        when(rs.getObject("transaction_date", LocalDateTime.class)).thenReturn(date);
        when(rs.getString("note")).thenReturn("Ghi chú");
        when(rs.getString("source_type")).thenReturn("MANUAL");
        when(jdbc.query(anyString(), any(RowMapper.class), eq(7L))).thenAnswer(invocation -> {
            RowMapper<TransactionResponse> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        var row = repository.findByUserId(7L).getFirst();
        assertEquals(new TransactionResponse(123, 9L, "EXPENSE", "Bữa trưa",
                amount, "MoneyLens test", date, "Ghi chú", "MANUAL"), row);

        when(rs.getObject("category_id", Long.class)).thenReturn(null);
        when(rs.getString("merchant_name")).thenReturn(null);
        when(rs.getString("note")).thenReturn(null);
        when(rs.getString("source_type")).thenReturn(null);
        row = repository.findByUserId(7L).getFirst();
        assertNull(row.categoryId());
        assertNull(row.merchantName());
        assertNull(row.note());
        assertNull(row.sourceType());
        assertEquals(amount, row.amount());
        assertEquals(date, row.transactionDate());
        verify(rs, never()).getTimestamp(anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void findByIdAndUserIdBindsParametersAndChecksDeletedAtNull() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(123L), eq(7L))).thenReturn(List.of());
        assertTrue(repository.findByIdAndUserId(123L, 7L).isEmpty());

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(123L), eq(7L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findExistingForUpdateBindsParametersAndLocksRow() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(123L), eq(7L))).thenReturn(List.of());
        assertTrue(repository.findExistingForUpdate(123L, 7L).isEmpty());

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(123L), eq(7L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL FOR UPDATE"));
    }

    @Test
    void updateManualBindsParametersAndUpdatesOnlyManualRows() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(jdbc.update(any(PreparedStatementCreator.class))).thenAnswer(invocation -> {
            PreparedStatementCreator creator = invocation.getArgument(0);
            assertSame(statement, creator.createPreparedStatement(connection));
            return 1;
        });

        var date = LocalDateTime.of(2026, 11, 21, 8, 30);
        var reqWithCat = new UpdateTransactionRequest("EXPENSE", "New title", new BigDecimal("45000.00"), date, 9L, "Note");
        assertEquals(1, repository.updateManual(123L, 7L, reqWithCat));

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(sql.capture());
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL AND source_type = 'MANUAL'"));
        verify(statement).setLong(1, 9L);
        verify(statement).setString(2, "EXPENSE");
        verify(statement).setString(3, "New title");
        verify(statement).setBigDecimal(4, new BigDecimal("45000.00"));
        verify(statement).setObject(5, date);
        verify(statement).setString(6, "Note");
        verify(statement).setLong(7, 123L);
        verify(statement).setLong(8, 7L);

        clearInvocations(statement);
        var reqNoCat = new UpdateTransactionRequest("INCOME", "Salary", new BigDecimal("100000.00"), date, null, null);
        repository.updateManual(123L, 7L, reqNoCat);
        verify(statement).setNull(1, Types.BIGINT);
    }

    @Test
    void softDeleteBindsParametersAndSetsDeletedAt() {
        when(jdbc.update(anyString(), eq(123L), eq(7L))).thenReturn(1);
        assertEquals(1, repository.softDelete(123L, 7L));

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq(123L), eq(7L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("SET deleted_at = CURRENT_TIMESTAMP() WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void lockUserAcquiresSharedUserLock() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(7L))).thenReturn(List.of(7L));
        assertTrue(repository.lockUser(7L));

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(7L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertEquals("SELECT user_id FROM users WHERE user_id = ? LOCK IN SHARE MODE", normalized);
    }
}

