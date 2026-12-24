package com.moneylens.backend.wallet.balance;

import com.moneylens.backend.wallet.balance.WalletBalanceRepository.WalletBalanceAggregateRow;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WalletBalanceRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final WalletBalanceRepository repository = new WalletBalanceRepository(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void findWalletBalanceByIdAndUserIdUsesSingleOwnershipScopedNonLockingAggregateQuery() throws Exception {
        var rs = mock(ResultSet.class);
        when(rs.getLong("wallet_id")).thenReturn(7L);
        when(rs.getString("name")).thenReturn("Ví chính");
        when(rs.getString("kind")).thenReturn("BANK");
        when(rs.getLong("opening_balance")).thenReturn(1500000L);
        when(rs.getBoolean("is_default")).thenReturn(true);
        when(rs.getBoolean("is_active")).thenReturn(true);
        when(rs.getBigDecimal("total_assigned_income")).thenReturn(new BigDecimal("250000.00"));
        when(rs.getBigDecimal("total_assigned_expense")).thenReturn(new BigDecimal("75000.00"));
        when(rs.getLong("fractional_transaction_count")).thenReturn(0L);
        when(rs.getLong("assigned_transaction_count")).thenReturn(3L);
        when(rs.getBigDecimal("total_incoming_transfers")).thenReturn(new BigDecimal("100000"));
        when(rs.getBigDecimal("total_outgoing_transfers")).thenReturn(new BigDecimal("25000"));

        when(jdbc.query(anyString(), any(RowMapper.class),
                eq(101L), eq(7L), eq(101L), eq(7L), eq(101L), eq(7L), eq(7L), eq(101L)))
                .thenAnswer(invocation -> {
                    RowMapper<WalletBalanceAggregateRow> mapper = invocation.getArgument(1);
                    return List.of(mapper.mapRow(rs, 0));
                });

        var result = repository.findWalletBalanceByIdAndUserId(7L, 101L);
        assertTrue(result.isPresent());
        WalletBalanceAggregateRow row = result.get();
        assertEquals(7L, row.walletId());
        assertEquals("Ví chính", row.name());
        assertEquals("BANK", row.kind());
        assertEquals(1500000L, row.openingBalance());
        assertTrue(row.defaultWallet());
        assertTrue(row.active());
        assertEquals(0, new BigDecimal("250000.00").compareTo(row.totalAssignedIncome()));
        assertEquals(0, new BigDecimal("75000.00").compareTo(row.totalAssignedExpense()));
        assertEquals(0L, row.fractionalTransactionCount());
        assertEquals(3L, row.assignedTransactionCount());
        assertEquals(0, new BigDecimal("100000").compareTo(row.totalIncomingTransfers()));
        assertEquals(0, new BigDecimal("25000").compareTo(row.totalOutgoingTransfers()));

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class),
                eq(101L), eq(7L), eq(101L), eq(7L), eq(101L), eq(7L), eq(7L), eq(101L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("FROM wallets w"));
        assertTrue(normalized.contains("FROM transaction_wallet_assignments twa"));
        assertTrue(normalized.contains("INNER JOIN transactions t ON t.transaction_id = twa.transaction_id AND t.user_id = twa.user_id AND t.deleted_at IS NULL"));
        assertTrue(normalized.contains("FROM wallet_transfers WHERE user_id = ? AND to_wallet_id = ? GROUP BY to_wallet_id"));
        assertTrue(normalized.contains("FROM wallet_transfers WHERE user_id = ? AND from_wallet_id = ? GROUP BY from_wallet_id"));
        assertTrue(normalized.contains("WHERE w.wallet_id = ? AND w.user_id = ?"));
        assertTrue(normalized.contains("TRUNCATE(t.amount, 0)"));
        assertFalse(normalized.contains("FOR UPDATE"));
        assertFalse(normalized.contains("current_balance"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findWalletBalancesByUserIdSupportsIncludeArchivedAndUsesGroupedQueryWithoutNPlusOne() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        repository.findWalletBalancesByUserId(101L, true);
        var sqlAll = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlAll.capture(), any(RowMapper.class), eq(101L), eq(101L), eq(101L), eq(101L));
        String normalizedAll = sqlAll.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalizedAll.contains("FROM wallet_transfers WHERE user_id = ? GROUP BY to_wallet_id"));
        assertTrue(normalizedAll.contains("FROM wallet_transfers WHERE user_id = ? GROUP BY from_wallet_id"));
        assertTrue(normalizedAll.contains("WHERE w.user_id = ? ORDER BY"));
        assertFalse(normalizedAll.contains("AND w.is_active = 1"));
        assertFalse(normalizedAll.contains("FOR UPDATE"));

        clearInvocations(jdbc);
        repository.findWalletBalancesByUserId(101L, false);
        var sqlActive = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlActive.capture(), any(RowMapper.class), eq(101L), eq(101L), eq(101L), eq(101L));
        String normalizedActive = sqlActive.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalizedActive.contains("WHERE w.user_id = ? AND w.is_active = 1 ORDER BY"));
    }
}
