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
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class SavingsContributionRepository {

    private final JdbcTemplate jdbcTemplate;

    public SavingsContributionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record SavingsContributionRow(
            long contributionId,
            long userId,
            long goalId,
            String clientUuid,
            long amount,
            LocalDate contributionDate,
            String note,
            Long walletId,
            Instant createdAt,
            Instant updatedAt,
            Instant deletedAt
    ) {}

    public record GoalOwnerRow(
            long goalId,
            long userId,
            long initialAmount,
            boolean active
    ) {}

    public record WalletOwnerRow(
            long walletId,
            long userId,
            boolean active
    ) {}

    public boolean lockUser(long userId) {
        return !jdbcTemplate.query(
                "SELECT user_id FROM users WHERE user_id = ? FOR UPDATE",
                (rs, rowNum) -> rs.getLong("user_id"),
                userId
        ).isEmpty();
    }

    public Optional<GoalOwnerRow> findGoalByIdAndUserId(long goalId, long userId) {
        return jdbcTemplate.query("""
                SELECT goal_id, user_id, initial_amount, is_active
                FROM savings_goals
                WHERE goal_id = ? AND user_id = ?
                """, (rs, rowNum) -> new GoalOwnerRow(
                rs.getLong("goal_id"),
                rs.getLong("user_id"),
                rs.getLong("initial_amount"),
                rs.getBoolean("is_active")
        ), goalId, userId).stream().findFirst();
    }

    public Optional<GoalOwnerRow> findGoalForUpdate(long goalId) {
        return jdbcTemplate.query("""
                SELECT goal_id, user_id, initial_amount, is_active
                FROM savings_goals
                WHERE goal_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new GoalOwnerRow(
                rs.getLong("goal_id"),
                rs.getLong("user_id"),
                rs.getLong("initial_amount"),
                rs.getBoolean("is_active")
        ), goalId).stream().findFirst();
    }

    public Optional<WalletOwnerRow> findWalletForUpdate(long walletId) {
        return jdbcTemplate.query("""
                SELECT wallet_id, user_id, is_active
                FROM wallets
                WHERE wallet_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new WalletOwnerRow(
                rs.getLong("wallet_id"),
                rs.getLong("user_id"),
                rs.getBoolean("is_active")
        ), walletId).stream().findFirst();
    }

    public BigDecimal sumActiveContributionsForGoal(long goalId, long userId) {
        BigDecimal total = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount), 0)
                FROM savings_contributions
                WHERE goal_id = ? AND user_id = ? AND deleted_at IS NULL
                """, BigDecimal.class, goalId, userId);
        return total == null ? BigDecimal.ZERO : total;
    }

    public List<SavingsContributionRow> findActiveByGoalIdAndUserId(long goalId, long userId) {
        return jdbcTemplate.query("""
                SELECT contribution_id, user_id, goal_id, client_uuid, amount, contribution_date,
                       note, wallet_id, created_at, updated_at, deleted_at
                FROM savings_contributions
                WHERE goal_id = ? AND user_id = ? AND deleted_at IS NULL
                ORDER BY contribution_date DESC, contribution_id DESC
                """, (rs, rowNum) -> mapRow(rs), goalId, userId);
    }

    public Optional<SavingsContributionRow> findActiveByIdGoalIdAndUserId(
            long contributionId,
            long goalId,
            long userId
    ) {
        return jdbcTemplate.query("""
                SELECT contribution_id, user_id, goal_id, client_uuid, amount, contribution_date,
                       note, wallet_id, created_at, updated_at, deleted_at
                FROM savings_contributions
                WHERE contribution_id = ? AND goal_id = ? AND user_id = ? AND deleted_at IS NULL
                """, (rs, rowNum) -> mapRow(rs), contributionId, goalId, userId).stream().findFirst();
    }

    public Optional<SavingsContributionRow> findByIdForUpdate(long contributionId) {
        return jdbcTemplate.query("""
                SELECT contribution_id, user_id, goal_id, client_uuid, amount, contribution_date,
                       note, wallet_id, created_at, updated_at, deleted_at
                FROM savings_contributions
                WHERE contribution_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> mapRow(rs), contributionId).stream().findFirst();
    }

    public Optional<SavingsContributionRow> findByUserIdAndClientUuid(long userId, String clientUuid) {
        return jdbcTemplate.query("""
                SELECT contribution_id, user_id, goal_id, client_uuid, amount, contribution_date,
                       note, wallet_id, created_at, updated_at, deleted_at
                FROM savings_contributions
                WHERE user_id = ? AND client_uuid = ?
                """, (rs, rowNum) -> mapRow(rs), userId, clientUuid).stream().findFirst();
    }

    public long insertContribution(
            long userId,
            long goalId,
            String clientUuid,
            long amount,
            LocalDate contributionDate,
            String note,
            Long walletId
    ) {
        String sql = """
                INSERT INTO savings_contributions (
                    user_id, goal_id, client_uuid, amount, contribution_date, note, wallet_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            statement.setLong(2, goalId);
            if (clientUuid == null) statement.setNull(3, Types.CHAR);
            else statement.setString(3, clientUuid);
            statement.setLong(4, amount);
            statement.setDate(5, Date.valueOf(contributionDate));
            if (note == null) statement.setNull(6, Types.VARCHAR);
            else statement.setString(6, note);
            if (walletId == null) statement.setNull(7, Types.BIGINT);
            else statement.setLong(7, walletId);
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (count != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("Savings contribution creation did not return a generated ID");
        }
        return id.longValue();
    }

    public int softDeleteContribution(long contributionId, long goalId, long userId) {
        return jdbcTemplate.update("""
                UPDATE savings_contributions
                SET deleted_at = CURRENT_TIMESTAMP()
                WHERE contribution_id = ? AND goal_id = ? AND user_id = ? AND deleted_at IS NULL
                """, contributionId, goalId, userId);
    }

    private static SavingsContributionRow mapRow(ResultSet rs) throws SQLException {
        Date rawDate = rs.getDate("contribution_date");
        long rawWalletId = rs.getLong("wallet_id");
        Long walletId = rs.wasNull() ? null : rawWalletId;
        return new SavingsContributionRow(
                rs.getLong("contribution_id"),
                rs.getLong("user_id"),
                rs.getLong("goal_id"),
                rs.getString("client_uuid"),
                rs.getLong("amount"),
                rawDate == null ? null : rawDate.toLocalDate(),
                rs.getString("note"),
                walletId,
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")),
                toInstant(rs.getTimestamp("deleted_at"))
        );
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
