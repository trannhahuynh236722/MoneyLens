package com.moneylens.backend.savings;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class SavingsGoalRepository {

    private final JdbcTemplate jdbcTemplate;

    public SavingsGoalRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record SavingsGoalRow(
            long goalId,
            long userId,
            String clientUuid,
            String name,
            long targetAmount,
            long initialAmount,
            LocalDate targetDate,
            String iconKey,
            int colorIndex,
            String note,
            boolean active,
            Instant createdAt,
            Instant updatedAt,
            BigDecimal contributionsTotal
    ) {
        public SavingsGoalRow(
                long goalId,
                long userId,
                String clientUuid,
                String name,
                long targetAmount,
                long initialAmount,
                LocalDate targetDate,
                String iconKey,
                int colorIndex,
                String note,
                boolean active,
                Instant createdAt,
                Instant updatedAt
        ) {
            this(goalId, userId, clientUuid, name, targetAmount, initialAmount, targetDate,
                    iconKey, colorIndex, note, active, createdAt, updatedAt, BigDecimal.ZERO);
        }
    }

    public boolean lockUser(long userId) {
        return !jdbcTemplate.query(
                "SELECT user_id FROM users WHERE user_id = ? FOR UPDATE",
                (rs, rowNum) -> rs.getLong("user_id"),
                userId
        ).isEmpty();
    }

    public List<SavingsGoalRow> findByUserId(long userId, Boolean activeFilter) {
        var sql = new StringBuilder("""
                SELECT g.goal_id, g.user_id, g.client_uuid, g.name, g.target_amount, g.initial_amount,
                       g.target_date, g.icon_key, g.color_index, g.note, g.is_active, g.created_at, g.updated_at,
                       COALESCE(c.contributions_total, 0) AS contributions_total
                FROM savings_goals g
                LEFT JOIN (
                    SELECT goal_id, SUM(amount) AS contributions_total
                    FROM savings_contributions
                    WHERE user_id = ? AND deleted_at IS NULL
                    GROUP BY goal_id
                ) c ON c.goal_id = g.goal_id
                WHERE g.user_id = ?
                """);
        var params = new ArrayList<Object>();
        params.add(userId);
        params.add(userId);
        if (activeFilter != null) {
            sql.append(" AND g.is_active = ?");
            params.add(activeFilter ? 1 : 0);
        }
        sql.append("""
                 ORDER BY g.is_active DESC,
                          g.target_date ASC,
                          g.goal_id ASC
                """);
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapRowWithContributions(rs), params.toArray());
    }

    public Optional<SavingsGoalRow> findByIdAndUserId(long goalId, long userId) {
        return jdbcTemplate.query("""
                SELECT g.goal_id, g.user_id, g.client_uuid, g.name, g.target_amount, g.initial_amount,
                       g.target_date, g.icon_key, g.color_index, g.note, g.is_active, g.created_at, g.updated_at,
                       COALESCE((
                           SELECT SUM(sc.amount)
                           FROM savings_contributions sc
                           WHERE sc.goal_id = g.goal_id
                             AND sc.user_id = g.user_id
                             AND sc.deleted_at IS NULL
                       ), 0) AS contributions_total
                FROM savings_goals g
                WHERE g.goal_id = ? AND g.user_id = ?
                """, (rs, rowNum) -> mapRowWithContributions(rs), goalId, userId).stream().findFirst();
    }

    public Optional<SavingsGoalRow> findByIdForUpdate(long goalId) {
        return jdbcTemplate.query("""
                SELECT goal_id, user_id, client_uuid, name, target_amount, initial_amount,
                       target_date, icon_key, color_index, note, is_active, created_at, updated_at
                FROM savings_goals
                WHERE goal_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> mapRow(rs, BigDecimal.ZERO), goalId).stream().findFirst();
    }

    public Optional<SavingsGoalRow> findByUserIdAndClientUuid(long userId, String clientUuid) {
        return jdbcTemplate.query("""
                SELECT goal_id, user_id, client_uuid, name, target_amount, initial_amount,
                       target_date, icon_key, color_index, note, is_active, created_at, updated_at
                FROM savings_goals
                WHERE user_id = ? AND client_uuid = ?
                """, (rs, rowNum) -> mapRow(rs, BigDecimal.ZERO), userId, clientUuid).stream().findFirst();
    }

    public long insertGoal(
            long userId,
            String clientUuid,
            String name,
            long targetAmount,
            long initialAmount,
            LocalDate targetDate,
            String iconKey,
            int colorIndex,
            String note
    ) {
        String sql = """
                INSERT INTO savings_goals (
                    user_id, client_uuid, name, target_amount, initial_amount,
                    target_date, icon_key, color_index, note, is_active
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1)
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            if (clientUuid == null) statement.setNull(2, Types.CHAR);
            else statement.setString(2, clientUuid);
            statement.setString(3, name);
            statement.setLong(4, targetAmount);
            statement.setLong(5, initialAmount);
            statement.setDate(6, Date.valueOf(targetDate));
            statement.setString(7, iconKey);
            statement.setInt(8, colorIndex);
            if (note == null) statement.setNull(9, Types.VARCHAR);
            else statement.setString(9, note);
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (count != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("Savings goal creation did not return a generated ID");
        }
        return id.longValue();
    }

    public int updateGoal(
            long goalId,
            long userId,
            String name,
            long targetAmount,
            long initialAmount,
            LocalDate targetDate,
            String iconKey,
            int colorIndex,
            String note
    ) {
        return jdbcTemplate.update("""
                UPDATE savings_goals
                SET name = ?,
                    target_amount = ?,
                    initial_amount = ?,
                    target_date = ?,
                    icon_key = ?,
                    color_index = ?,
                    note = ?
                WHERE goal_id = ? AND user_id = ?
                """, name, targetAmount, initialAmount, Date.valueOf(targetDate),
                iconKey, colorIndex, note, goalId, userId);
    }

    public int updateArchiveState(long goalId, long userId, boolean active) {
        return jdbcTemplate.update("""
                UPDATE savings_goals
                SET is_active = ?
                WHERE goal_id = ? AND user_id = ?
                """, active ? 1 : 0, goalId, userId);
    }

    private static SavingsGoalRow mapRowWithContributions(ResultSet rs) throws SQLException {
        BigDecimal total = rs.getBigDecimal("contributions_total");
        return mapRow(rs, total == null ? BigDecimal.ZERO : total);
    }

    private static SavingsGoalRow mapRow(ResultSet rs, BigDecimal contributionsTotal) throws SQLException {
        Date rawDate = rs.getDate("target_date");
        return new SavingsGoalRow(
                rs.getLong("goal_id"),
                rs.getLong("user_id"),
                rs.getString("client_uuid"),
                rs.getString("name"),
                rs.getLong("target_amount"),
                rs.getLong("initial_amount"),
                rawDate == null ? null : rawDate.toLocalDate(),
                rs.getString("icon_key"),
                rs.getInt("color_index"),
                rs.getString("note"),
                rs.getBoolean("is_active"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")),
                contributionsTotal
        );
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
