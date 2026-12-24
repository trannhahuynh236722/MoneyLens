package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.CreateTransactionRequest;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.support.KeyHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TransactionCreateRepositoryTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TransactionRepository repository = new TransactionRepository(jdbc);

    @Test void categoryQueryScopesPersonalOrSharedRowsAndLocksThem() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("type")).thenReturn("EXPENSE");
        when(rs.getBoolean("is_active")).thenReturn(true);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(9L), eq(7L))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            assertTrue(sql.replaceAll("\\s+", " ").contains(
                    "WHERE category_id = ? AND (user_id = ? OR user_id IS NULL) FOR UPDATE"));
            RowMapper<?> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertEquals(new TransactionRepository.CategoryForCreation("EXPENSE", true),
                repository.findVisibleCategoryForUpdate(9, 7).orElseThrow());
        when(jdbc.query(anyString(), any(RowMapper.class), eq(999L), eq(7L))).thenReturn(List.of());
        assertTrue(repository.findVisibleCategoryForUpdate(999, 7).isEmpty());
    }

    @Test void bindsAllValuesWithoutConcatenationAndUsesGeneratedKeys() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString(), eq(Statement.RETURN_GENERATED_KEYS))).thenReturn(statement);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(invocation -> {
            PreparedStatementCreator creator = invocation.getArgument(0);
            assertSame(statement, creator.createPreparedStatement(connection));
            KeyHolder keys = invocation.getArgument(1);
            keys.getKeyList().add(Map.of("transaction_id", 91L));
            return 1;
        });
        var date = LocalDateTime.of(2026, 11, 21, 8, 30);
        var input = new CreateTransactionRequest("EXPENSE", "O'Brien ?", new BigDecimal("35000.50"), date, null, "Note");
        assertEquals(91, repository.insertManual(7, input));
        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(sql.capture(), eq(Statement.RETURN_GENERATED_KEYS));
        assertTrue(sql.getValue().contains("'MANUAL', NULL, NULL, NULL"));
        assertFalse(sql.getValue().contains(input.title()));
        verify(statement).setLong(1, 7);
        verify(statement).setNull(2, Types.BIGINT);
        verify(statement).setString(3, "EXPENSE");
        verify(statement).setString(4, input.title());
        verify(statement).setBigDecimal(5, input.amount());
        verify(statement).setObject(6, date);
        verify(statement).setString(7, "Note");
        clearInvocations(statement);
        repository.insertManual(7, new CreateTransactionRequest("EXPENSE", input.title(), input.amount(), date, 9L, null));
        verify(statement).setLong(2, 9);
    }

    @Test void missingGeneratedKeyFailsRatherThanInventingId() {
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenReturn(1);
        assertThrows(IllegalStateException.class, () -> repository.insertManual(7,
                new CreateTransactionRequest("INCOME", "Salary", BigDecimal.ONE, LocalDateTime.now(), null, null)));
    }

    @Test void createdRowReadbackIsScopedToGeneratedIdAndOwner() {
        repository.findCreatedByIdAndUserId(91, 7);
        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sql.capture(), any(RowMapper.class), eq(91L), eq(7L));
        assertTrue(sql.getValue().replaceAll("\\s+", " ").contains(
                "WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL"));
    }
}
