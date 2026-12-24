package com.moneylens.backend.wallet.transfer;

import com.moneylens.backend.wallet.transfer.WalletTransferRepository.WalletTransferRow;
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

class WalletTransferRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final WalletTransferRepository repository = new WalletTransferRepository(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void lockUserAndFindWalletUseForUpdateWhileIdempotencyLookupDoesNotGapLock() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L))).thenReturn(List.of(101L));
        assertTrue(repository.lockUser(101L));
        var lockSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(lockSql.capture(), any(RowMapper.class), eq(101L));
        assertTrue(lockSql.getValue().contains("FROM users WHERE user_id = ? FOR UPDATE"));

        clearInvocations(jdbc);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(5L))).thenReturn(List.of());
        assertTrue(repository.findWalletForUpdate(5L).isEmpty());
        var walletSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(walletSql.capture(), any(RowMapper.class), eq(5L));
        assertTrue(walletSql.getValue().contains("FROM wallets"));
        assertTrue(walletSql.getValue().contains("FOR UPDATE"));

        clearInvocations(jdbc);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L), eq("uuid-1"))).thenReturn(List.of());
        assertTrue(repository.findByUserIdAndClientUuid(101L, "uuid-1").isEmpty());
        var uuidSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(uuidSql.capture(), any(RowMapper.class), eq(101L), eq("uuid-1"));
        assertTrue(uuidSql.getValue().contains("FROM wallet_transfers"));
        assertFalse(uuidSql.getValue().contains("FOR UPDATE"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void listAndWalletScopedHistoryQueriesScopeByUserIdAndMapAllColumns() throws Exception {
        var rs = mock(ResultSet.class);
        when(rs.getLong("transfer_id")).thenReturn(11L);
        when(rs.getLong("user_id")).thenReturn(101L);
        when(rs.getLong("from_wallet_id")).thenReturn(1L);
        when(rs.getLong("to_wallet_id")).thenReturn(2L);
        when(rs.getLong("amount")).thenReturn(50000L);
        when(rs.getString("client_uuid")).thenReturn("11111111-1111-4111-8111-111111111111");
        when(rs.getBytes("request_hash")).thenReturn(new byte[]{1, 2, 3});
        when(rs.getString("note")).thenReturn("Top up");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.parse("2026-11-28T10:00:00Z")));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L), eq(1L), eq(1L))).thenAnswer(inv -> {
            RowMapper<WalletTransferRow> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        var rows = repository.findByUserIdAndWalletId(101L, 1L);
        assertEquals(1, rows.size());
        assertEquals(11L, rows.get(0).transferId());
        assertEquals(101L, rows.get(0).userId());
        assertEquals(1L, rows.get(0).fromWalletId());
        assertEquals(2L, rows.get(0).toWalletId());
        assertEquals(50000L, rows.get(0).amount());
        assertEquals("Top up", rows.get(0).note());

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(101L), eq(1L), eq(1L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE user_id = ? AND (from_wallet_id = ? OR to_wallet_id = ?)"));
        assertTrue(normalized.contains("ORDER BY created_at DESC, transfer_id DESC"));
    }
}
