package com.moneylens.backend.wallet.assignment;

import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.TransactionWalletView;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TransactionWalletRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TransactionWalletRepository repository = new TransactionWalletRepository(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void findActiveViewFiltersOwnerAndSoftDeleteAndMapsUnassignedNullWalletActive() throws Exception {
        var ts = Timestamp.from(Instant.parse("2026-11-28T12:00:00Z"));
        var unassignedRs = mock(ResultSet.class);
        when(unassignedRs.getLong("transaction_id")).thenReturn(50L);
        when(unassignedRs.getObject("wallet_id", Long.class)).thenReturn(null);
        when(unassignedRs.getString("wallet_name")).thenReturn(null);
        when(unassignedRs.getString("wallet_kind")).thenReturn(null);
        when(unassignedRs.getBoolean("wallet_active")).thenReturn(false);
        when(unassignedRs.getTimestamp("assigned_at")).thenReturn(null);
        when(unassignedRs.getTimestamp("updated_at")).thenReturn(null);

        var assignedRs = mock(ResultSet.class);
        when(assignedRs.getLong("transaction_id")).thenReturn(51L);
        when(assignedRs.getObject("wallet_id", Long.class)).thenReturn(7L);
        when(assignedRs.getString("wallet_name")).thenReturn("Cash");
        when(assignedRs.getString("wallet_kind")).thenReturn("CASH");
        when(assignedRs.getBoolean("wallet_active")).thenReturn(true);
        when(assignedRs.getTimestamp("assigned_at")).thenReturn(ts);
        when(assignedRs.getTimestamp("updated_at")).thenReturn(ts);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(50L), eq(101L))).thenAnswer(invocation -> {
            RowMapper<TransactionWalletView> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(unassignedRs, 0));
        });
        when(jdbc.query(anyString(), any(RowMapper.class), eq(51L), eq(101L))).thenAnswer(invocation -> {
            RowMapper<TransactionWalletView> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(assignedRs, 0));
        });

        var unassigned = repository.findActiveTransactionWalletView(50L, 101L).orElseThrow();
        assertNull(unassigned.walletId());
        assertNull(unassigned.walletActive());

        var assigned = repository.findActiveTransactionWalletView(51L, 101L).orElseThrow();
        assertEquals(7L, assigned.walletId());
        assertTrue(assigned.walletActive());

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(50L), eq(101L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("t.transaction_id = ? AND t.user_id = ? AND t.deleted_at IS NULL"));
        assertTrue(normalized.contains("twa.user_id = t.user_id"));
        assertTrue(normalized.contains("w.user_id = twa.user_id"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void lockAndWriteQueriesUseForUpdateAndUserIdScoping() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(7L))).thenReturn(List.of());
        repository.findWalletForUpdate(7L);

        var walletSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(walletSql.capture(), any(RowMapper.class), eq(7L));
        assertTrue(walletSql.getValue().replaceAll("\\s+", " ").trim().contains("FROM wallets WHERE wallet_id = ? FOR UPDATE"));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(50L))).thenReturn(List.of());
        repository.findTransactionForUpdate(50L);

        var txSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(txSql.capture(), any(RowMapper.class), eq(50L));
        assertTrue(txSql.getValue().replaceAll("\\s+", " ").trim().contains("FROM transactions WHERE transaction_id = ? FOR UPDATE"));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(50L))).thenReturn(List.of());
        repository.findAssignment(50L);
        var assignSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(2)).query(assignSql.capture(), any(RowMapper.class), eq(50L));
        String normalizedAssign = assignSql.getAllValues().get(1).replaceAll("\\s+", " ").trim();
        assertTrue(normalizedAssign.contains("FROM transaction_wallet_assignments WHERE transaction_id = ?"));
        assertFalse(normalizedAssign.contains("FOR UPDATE"));

        when(jdbc.update(anyString(), eq(7L), eq(50L), eq(101L))).thenReturn(1);
        assertEquals(1, repository.updateAssignment(50L, 7L, 101L));
        var updateSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(updateSql.capture(), eq(7L), eq(50L), eq(101L));
        assertTrue(updateSql.getValue().replaceAll("\\s+", " ").trim().contains("WHERE transaction_id = ? AND user_id = ?"));
    }
}
