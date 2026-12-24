package com.moneylens.backend.savings;

import com.moneylens.backend.savings.SavingsGoalRepository.SavingsGoalRow;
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

class SavingsGoalRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SavingsGoalRepository repository = new SavingsGoalRepository(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void lockOrderUsesForUpdateOnUserAndGoalWhileClientUuidLookupIsNonLocking() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L))).thenReturn(List.of(101L));
        assertTrue(repository.lockUser(101L));
        var lockSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(lockSql.capture(), any(RowMapper.class), eq(101L));
        assertTrue(lockSql.getValue().contains("FROM users WHERE user_id = ? FOR UPDATE"));

        clearInvocations(jdbc);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(55L))).thenReturn(List.of());
        assertTrue(repository.findByIdForUpdate(55L).isEmpty());
        var goalLockSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(goalLockSql.capture(), any(RowMapper.class), eq(55L));
        assertTrue(goalLockSql.getValue().contains("FROM savings_goals"));
        assertTrue(goalLockSql.getValue().contains("WHERE goal_id = ?"));
        assertTrue(goalLockSql.getValue().contains("FOR UPDATE"));

        clearInvocations(jdbc);
        String uuid = "11111111-1111-4111-8111-111111111111";
        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L), eq(uuid))).thenReturn(List.of());
        assertTrue(repository.findByUserIdAndClientUuid(101L, uuid).isEmpty());
        var uuidSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(uuidSql.capture(), any(RowMapper.class), eq(101L), eq(uuid));
        assertTrue(uuidSql.getValue().contains("WHERE user_id = ? AND client_uuid = ?"));
        assertFalse(uuidSql.getValue().contains("FOR UPDATE"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void listAndGetQueriesScopeByUserIdAndFilterActiveOrArchivedRows() throws Exception {
        var rs = mock(ResultSet.class);
        when(rs.getLong("goal_id")).thenReturn(7L);
        when(rs.getLong("user_id")).thenReturn(101L);
        when(rs.getString("client_uuid")).thenReturn("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        when(rs.getString("name")).thenReturn("Emergency Fund");
        when(rs.getLong("target_amount")).thenReturn(10_000_000L);
        when(rs.getLong("initial_amount")).thenReturn(2_500_000L);
        when(rs.getDate("target_date")).thenReturn(Date.valueOf(LocalDate.of(2027, 6, 30)));
        when(rs.getString("icon_key")).thenReturn("target");
        when(rs.getInt("color_index")).thenReturn(2);
        when(rs.getString("note")).thenReturn("6 months expenses");
        when(rs.getBoolean("is_active")).thenReturn(false);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(Instant.parse("2026-11-29T08:00:00Z")));
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(Instant.parse("2026-11-29T09:00:00Z")));
        when(rs.getBigDecimal("contributions_total")).thenReturn(java.math.BigDecimal.valueOf(1_500_000L));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(101L), eq(101L), eq(0))).thenAnswer(inv -> {
            RowMapper<SavingsGoalRow> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        var archivedRows = repository.findByUserId(101L, false);
        assertEquals(1, archivedRows.size());
        assertEquals(7L, archivedRows.get(0).goalId());
        assertEquals(101L, archivedRows.get(0).userId());
        assertEquals(2_500_000L, archivedRows.get(0).initialAmount());
        assertEquals(java.math.BigDecimal.valueOf(1_500_000L), archivedRows.get(0).contributionsTotal());
        assertEquals(LocalDate.of(2027, 6, 30), archivedRows.get(0).targetDate());
        assertEquals(2, archivedRows.get(0).colorIndex());
        assertFalse(archivedRows.get(0).active());

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(101L), eq(101L), eq(0));
        String normalized = sql.getValue().replaceAll("\\s+", " ").trim();
        assertTrue(normalized.contains("FROM savings_goals g LEFT JOIN"));
        assertTrue(normalized.contains("FROM savings_contributions WHERE user_id = ? AND deleted_at IS NULL GROUP BY goal_id"));
        assertTrue(normalized.contains("WHERE g.user_id = ? AND g.is_active = ?"));
        assertFalse(normalized.contains("wallets"));
        assertFalse(normalized.contains("transactions"));
        assertFalse(normalized.contains("wallet_transfers"));
    }

    @Test
    void insertUpdateAndArchiveOnlyMutateSavingsGoalsOwnedByUser() throws Exception {
        var conn = mock(Connection.class);
        var ps = mock(PreparedStatement.class);
        when(conn.prepareStatement(anyString(), eq(java.sql.Statement.RETURN_GENERATED_KEYS))).thenReturn(ps);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            psc.createPreparedStatement(conn);
            KeyHolder kh = inv.getArgument(1);
            kh.getKeyList().add(java.util.Map.of("GENERATED_KEY", 42L));
            return 1;
        });

        long id = repository.insertGoal(
                101L,
                "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
                "Laptop",
                30_000_000L,
                5_000_000L,
                LocalDate.of(2027, 1, 15),
                "study",
                1,
                "Work upgrade"
        );
        assertEquals(42L, id);

        var insertSql = ArgumentCaptor.forClass(String.class);
        verify(conn).prepareStatement(insertSql.capture(), eq(java.sql.Statement.RETURN_GENERATED_KEYS));
        assertTrue(insertSql.getValue().contains("INSERT INTO savings_goals"));

        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        assertEquals(1, repository.updateGoal(
                42L, 101L, "Laptop Pro", 35_000_000L, 5_000_000L,
                LocalDate.of(2027, 2, 1), "study", 3, "Updated note"));

        when(jdbc.update(anyString(), eq(0), eq(42L), eq(101L))).thenReturn(1);
        assertEquals(1, repository.updateArchiveState(42L, 101L, false));
    }
}
