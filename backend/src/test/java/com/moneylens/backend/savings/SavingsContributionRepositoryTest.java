package com.moneylens.backend.savings;

import com.moneylens.backend.savings.SavingsContributionRepository.SavingsContributionRow;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.KeyHolder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SavingsContributionRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SavingsContributionRepository repository = new SavingsContributionRepository(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void lockOrderUsesForUpdateOnUserGoalWalletContributionWhileClientUuidLookupIsNonLocking() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L))).thenReturn(List.of(101L));
        assertTrue(repository.lockUser(101L));
        var lockSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(lockSql.capture(), any(RowMapper.class), eq(101L));
        assertTrue(lockSql.getValue().contains("FROM users WHERE user_id = ? FOR UPDATE"));

        clearInvocations(jdbc);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(10L))).thenReturn(List.of());
        assertTrue(repository.findGoalForUpdate(10L).isEmpty());
        var goalLockSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(goalLockSql.capture(), any(RowMapper.class), eq(10L));
        assertTrue(goalLockSql.getValue().contains("FROM savings_goals"));
        assertTrue(goalLockSql.getValue().contains("FOR UPDATE"));

        clearInvocations(jdbc);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(20L))).thenReturn(List.of());
        assertTrue(repository.findWalletForUpdate(20L).isEmpty());
        var walletLockSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(walletLockSql.capture(), any(RowMapper.class), eq(20L));
        assertTrue(walletLockSql.getValue().contains("FROM wallets"));
        assertTrue(walletLockSql.getValue().contains("FOR UPDATE"));

        clearInvocations(jdbc);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(30L))).thenReturn(List.of());
        assertTrue(repository.findByIdForUpdate(30L).isEmpty());
        var contribLockSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(contribLockSql.capture(), any(RowMapper.class), eq(30L));
        assertTrue(contribLockSql.getValue().contains("FROM savings_contributions"));
        assertTrue(contribLockSql.getValue().contains("FOR UPDATE"));

        clearInvocations(jdbc);
        String uuid = "11111111-1111-4111-8111-111111111111";
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L), eq(uuid))).thenReturn(List.of());
        assertTrue(repository.findByUserIdAndClientUuid(101L, uuid).isEmpty());
        var uuidSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(uuidSql.capture(), any(RowMapper.class), eq(101L), eq(uuid));
        assertTrue(uuidSql.getValue().contains("WHERE user_id = ? AND client_uuid = ?"));
        assertFalse(uuidSql.getValue().contains("FOR UPDATE"));
        assertFalse(uuidSql.getValue().contains("deleted_at IS NULL"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void activeReadsAndSumFilterByUserGoalAndDeletedAtNullWithoutTouchingTransactionsOrTransfers() throws Exception {
        var rs = mock(ResultSet.class);
        when(rs.getLong("contribution_id")).thenReturn(55L);
        when(rs.getLong("user_id")).thenReturn(101L);
        when(rs.getLong("goal_id")).thenReturn(10L);
        when(rs.getString("client_uuid")).thenReturn("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        when(rs.getLong("amount")).thenReturn(500_000L);
        when(rs.getDate("contribution_date")).thenReturn(Date.valueOf(LocalDate.of(2026, 11, 29)));
        when(rs.getString("note")).thenReturn("Bonus");
        when(rs.getLong("wallet_id")).thenReturn(3L);
        when(rs.wasNull()).thenReturn(false);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.parse("2026-11-29T10:00:00Z")));
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(Instant.parse("2026-11-29T10:00:00Z")));
        when(rs.getTimestamp("deleted_at")).thenReturn(null);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(10L), eq(101L))).thenAnswer(inv -> {
            RowMapper<SavingsContributionRow> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        var list = repository.findActiveByGoalIdAndUserId(10L, 101L);
        assertEquals(1, list.size());
        assertEquals(55L, list.get(0).contributionId());
        assertEquals(3L, list.get(0).walletId());
        assertEquals(500_000L, list.get(0).amount());

        var listSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(listSql.capture(), any(RowMapper.class), eq(10L), eq(101L));
        String normalized = listSql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("WHERE goal_id = ? AND user_id = ? AND deleted_at IS NULL"));
        assertTrue(normalized.contains("ORDER BY contribution_date DESC, contribution_id DESC"));
        assertFalse(normalized.contains("transactions"));
        assertFalse(normalized.contains("wallet_transfers"));

        when(jdbc.queryForObject(anyString(), eq(BigDecimal.class), eq(10L), eq(101L)))
                .thenReturn(BigDecimal.valueOf(1_250_000L));
        assertEquals(BigDecimal.valueOf(1_250_000L), repository.sumActiveContributionsForGoal(10L, 101L));
    }

    @Test
    void insertAndSoftDeleteAreScopedByUserAndGoal() throws Exception {
        var conn = mock(Connection.class);
        var ps = mock(PreparedStatement.class);
        when(conn.prepareStatement(anyString(), eq(java.sql.Statement.RETURN_GENERATED_KEYS))).thenReturn(ps);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            psc.createPreparedStatement(conn);
            KeyHolder kh = inv.getArgument(1);
            kh.getKeyList().add(java.util.Map.of("GENERATED_KEY", 77L));
            return 1;
        });

        long id = repository.insertContribution(
                101L, 10L, "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
                250_000L, LocalDate.of(2026, 11, 29), "Top up", 9L);
        assertEquals(77L, id);

        var insertSql = ArgumentCaptor.forClass(String.class);
        verify(conn).prepareStatement(insertSql.capture(), eq(java.sql.Statement.RETURN_GENERATED_KEYS));
        assertTrue(insertSql.getValue().contains("INSERT INTO savings_contributions"));

        when(jdbc.update(anyString(), eq(77L), eq(10L), eq(101L))).thenReturn(1);
        assertEquals(1, repository.softDeleteContribution(77L, 10L, 101L));
        var delSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(delSql.capture(), eq(77L), eq(10L), eq(101L));
        assertTrue(delSql.getValue().contains("SET deleted_at = CURRENT_TIMESTAMP()"));
        assertTrue(delSql.getValue().contains("AND deleted_at IS NULL"));
    }
}
