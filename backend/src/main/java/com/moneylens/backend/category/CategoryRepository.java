package com.moneylens.backend.category;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class CategoryRepository {

    private final JdbcTemplate jdbcTemplate;

    public CategoryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record CategoryRow(
            long categoryId,
            Long userId,
            String name,
            String type,
            String iconKey,
            String colorHex,
            boolean defaultCategory,
            boolean active
    ) {}

    public boolean lockUser(long userId) {
        return !jdbcTemplate.query(
                "SELECT user_id FROM users WHERE user_id = ? FOR UPDATE",
                (rs, rowNum) -> rs.getLong("user_id"),
                userId
        ).isEmpty();
    }

    public List<CategoryRow> findVisibleCategories(long userId, String typeFilter, boolean includeArchived) {
        var sql = new StringBuilder("""
                SELECT category_id, user_id, name, type, icon_key, color_hex, is_default, is_active
                FROM categories
                WHERE (user_id = ? OR (user_id IS NULL AND is_active = 1))
                """);
        var params = new ArrayList<Object>();
        params.add(userId);
        if (!includeArchived) {
            sql.append(" AND is_active = 1");
        }
        if (typeFilter != null) {
            sql.append(" AND type = ?");
            params.add(typeFilter);
        }
        sql.append("""
                 ORDER BY CASE WHEN user_id IS NULL THEN 0 ELSE 1 END ASC,
                          type ASC,
                          is_active DESC,
                          is_default DESC,
                          category_id ASC
                """);
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapRow(rs), params.toArray());
    }

    public List<CategoryRow> findUserCategories(long userId) {
        return jdbcTemplate.query("""
                SELECT category_id, user_id, name, type, icon_key, color_hex, is_default, is_active
                FROM categories
                WHERE user_id = ?
                ORDER BY category_id ASC
                """, (rs, rowNum) -> mapRow(rs), userId);
    }

    public Optional<CategoryRow> findByIdForUpdate(long categoryId) {
        return jdbcTemplate.query("""
                SELECT category_id, user_id, name, type, icon_key, color_hex, is_default, is_active
                FROM categories
                WHERE category_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> mapRow(rs), categoryId).stream().findFirst();
    }

    public Optional<CategoryRow> findByIdAndUserId(long categoryId, long userId) {
        return jdbcTemplate.query("""
                SELECT category_id, user_id, name, type, icon_key, color_hex, is_default, is_active
                FROM categories
                WHERE category_id = ? AND user_id = ?
                """, (rs, rowNum) -> mapRow(rs), categoryId, userId).stream().findFirst();
    }

    public boolean isReferencedByActiveTransactions(long categoryId, long userId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM transactions
                WHERE category_id = ? AND user_id = ? AND deleted_at IS NULL
                """, Integer.class, categoryId, userId);
        return count != null && count > 0;
    }

    public int countOtherActiveVisibleCategories(long userId, String type, long excludeCategoryId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM categories
                WHERE (user_id = ? OR user_id IS NULL)
                  AND type = ?
                  AND is_active = 1
                  AND category_id <> ?
                """, Integer.class, userId, type, excludeCategoryId);
        return count == null ? 0 : count;
    }

    public Optional<Long> findFirstOtherActiveUserExpenseCategory(long userId, long excludeCategoryId) {
        return jdbcTemplate.query("""
                SELECT category_id
                FROM categories
                WHERE user_id = ?
                  AND type = 'EXPENSE'
                  AND is_active = 1
                  AND category_id <> ?
                ORDER BY category_id ASC
                LIMIT 1
                """, (rs, rowNum) -> rs.getLong("category_id"), userId, excludeCategoryId)
                .stream().findFirst();
    }

    public boolean existsActiveSystemDefaultExpense() {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM categories
                WHERE user_id IS NULL
                  AND type = 'EXPENSE'
                  AND is_active = 1
                  AND is_default = 1
                """, Integer.class);
        return count != null && count > 0;
    }

    public int clearDefaultExpenseCategory(long userId) {
        return jdbcTemplate.update("""
                UPDATE categories
                SET is_default = 0
                WHERE user_id = ? AND type = 'EXPENSE' AND is_default = 1
                """, userId);
    }

    public int clearDefaultExpenseCategoryExcept(long userId, long excludeCategoryId) {
        return jdbcTemplate.update("""
                UPDATE categories
                SET is_default = 0
                WHERE user_id = ? AND type = 'EXPENSE' AND is_default = 1 AND category_id <> ?
                """, userId, excludeCategoryId);
    }

    public int setDefaultCategory(long categoryId, long userId, boolean defaultCategory) {
        return jdbcTemplate.update("""
                UPDATE categories
                SET is_default = ?
                WHERE category_id = ? AND user_id = ?
                """, defaultCategory ? 1 : 0, categoryId, userId);
    }

    public long insertUserCategory(
            long userId,
            String name,
            String type,
            String iconKey,
            String colorHex,
            boolean defaultCategory
    ) {
        String sql = """
                INSERT INTO categories (user_id, name, type, icon_key, color_hex, is_default, is_active)
                VALUES (?, ?, ?, ?, ?, ?, 1)
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            statement.setString(2, name);
            statement.setString(3, type);
            if (iconKey == null) statement.setNull(4, Types.VARCHAR);
            else statement.setString(4, iconKey);
            if (colorHex == null) statement.setNull(5, Types.CHAR);
            else statement.setString(5, colorHex);
            statement.setBoolean(6, defaultCategory);
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (count != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("Category creation did not return a generated ID");
        }
        return id.longValue();
    }

    public int updateUserCategory(
            long categoryId,
            long userId,
            String name,
            String type,
            String iconKey,
            String colorHex,
            boolean defaultCategory
    ) {
        String sql = """
                UPDATE categories
                SET name = ?,
                    type = ?,
                    icon_key = ?,
                    color_hex = ?,
                    is_default = ?
                WHERE category_id = ? AND user_id = ?
                """;
        return jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql);
            statement.setString(1, name);
            statement.setString(2, type);
            if (iconKey == null) statement.setNull(3, Types.VARCHAR);
            else statement.setString(3, iconKey);
            if (colorHex == null) statement.setNull(4, Types.CHAR);
            else statement.setString(4, colorHex);
            statement.setBoolean(5, defaultCategory);
            statement.setLong(6, categoryId);
            statement.setLong(7, userId);
            return statement;
        });
    }

    public int updateArchiveState(long categoryId, long userId, boolean active, boolean defaultCategory) {
        return jdbcTemplate.update("""
                UPDATE categories
                SET is_active = ?,
                    is_default = ?
                WHERE category_id = ? AND user_id = ?
                """, active ? 1 : 0, defaultCategory ? 1 : 0, categoryId, userId);
    }

    private static CategoryRow mapRow(ResultSet rs) throws SQLException {
        return new CategoryRow(
                rs.getLong("category_id"),
                rs.getObject("user_id", Long.class),
                rs.getString("name"),
                rs.getString("type"),
                rs.getString("icon_key"),
                rs.getString("color_hex"),
                rs.getBoolean("is_default"),
                rs.getBoolean("is_active")
        );
    }
}
