package com.moneylens.backend.wallet;

import com.moneylens.backend.wallet.WalletRepository.WalletRow;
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

class WalletRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final WalletRepository repository = new WalletRepository(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void findByUserIdScopesOwnerAndMapsColumnsCorrectly() throws Exception {
        var ts = Timestamp.from(Instant.parse("2026-11-28T10:15:30Z"));
        var rs = mock(ResultSet.class);
        when(rs.getLong("wallet_id")).thenReturn(7L);
        when(rs.getLong("user_id")).thenReturn(101L);
        when(rs.getString("client_uuid")).thenReturn("11111111-1111-4111-8111-111111111111");
        when(rs.getString("name")).thenReturn("Ví chính");
        when(rs.getString("kind")).thenReturn("BANK");
        when(rs.getLong("opening_balance")).thenReturn(1500000L);
        when(rs.getString("icon_key")).thenReturn("wallet");
        when(rs.getBoolean("is_default")).thenReturn(true);
        when(rs.getBoolean("is_active")).thenReturn(true);
        when(rs.getTimestamp("created_at")).thenReturn(ts);
        when(rs.getTimestamp("updated_at")).thenReturn(ts);

        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(invocation -> {
            RowMapper<WalletRow> mapper = invocation.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        var rows = repository.findByUserId(101L, false);
        assertEquals(1, rows.size());
        assertEquals(7L, rows.getFirst().walletId());
        assertEquals(101L, rows.getFirst().userId());
        assertEquals("BANK", rows.getFirst().kind());
        assertEquals(1500000L, rows.getFirst().openingBalance());
        assertTrue(rows.getFirst().defaultWallet());
        assertTrue(rows.getFirst().active());

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(101L));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("FROM wallets WHERE user_id = ? AND is_active = 1"));
        assertFalse(normalized.contains("current_balance"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void userAndMutationQueriesScopeByUserIdWithoutGapLocking() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L))).thenReturn(List.of());
        repository.findUserWallets(101L);

        var listSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(listSql.capture(), any(RowMapper.class), eq(101L));
        String normalizedList = listSql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalizedList.contains("WHERE user_id = ? ORDER BY wallet_id ASC"));
        assertFalse(normalizedList.contains("FOR UPDATE"));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L), eq("uuid-1"))).thenReturn(List.of());
        repository.findByUserIdAndClientUuid(101L, "uuid-1");
        var uuidSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(uuidSql.capture(), any(RowMapper.class), eq(101L), eq("uuid-1"));
        String normalizedUuid = uuidSql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalizedUuid.contains("WHERE user_id = ? AND client_uuid = ?"));
        assertFalse(normalizedUuid.contains("FOR UPDATE"));

        when(jdbc.update(anyString(), eq(0), eq(0), eq(7L), eq(101L))).thenReturn(1);
        assertEquals(1, repository.updateArchiveState(7L, 101L, false, false));

        var archiveSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(archiveSql.capture(), eq(0), eq(0), eq(7L), eq(101L));
        assertTrue(archiveSql.getValue().replaceAll("\\s+", " ").trim().contains("WHERE wallet_id = ? AND user_id = ?"));
    }
}
