package com.moneylens.backend.user;

import java.sql.Statement;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import java.util.Optional;

@Repository
public class UserRepository {

    private final JdbcTemplate jdbcTemplate;

    public UserRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long createLocalUser(
            String fullName,
            String email,
            String passwordHash
    ) {
        String sql = """
            INSERT INTO users
            (full_name, email, password_hash,
             auth_provider, account_status)
            VALUES (?, ?, ?, 'LOCAL', 'ACTIVE')
            """;

        KeyHolder keyHolder = new GeneratedKeyHolder();

        jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(
                    sql,
                    Statement.RETURN_GENERATED_KEYS
            );

            statement.setString(1, fullName);
            statement.setString(2, email);
            statement.setString(3, passwordHash);

            return statement;
        }, keyHolder);

        if (keyHolder.getKey() == null) {
            throw new IllegalStateException(
                    "Khong lay duoc ID nguoi dung"
            );
        }

        return keyHolder.getKey().longValue();
    }

    public record LocalUser(
            long userId,
            String fullName,
            String email,
            String passwordHash,
            String accountStatus
    ) {}

    public Optional<LocalUser> findLocalUserByEmail(String email) {

        String sql = """
        SELECT user_id, full_name, email,
               password_hash, account_status
        FROM users
        WHERE email = ?
          AND auth_provider = 'LOCAL'
        LIMIT 1
        """;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new LocalUser(
                        rs.getLong("user_id"),
                        rs.getString("full_name"),
                        rs.getString("email"),
                        rs.getString("password_hash"),
                        rs.getString("account_status")
                ),
                email
        ).stream().findFirst();
    }

    public boolean updatePasswordHash(long userId, String newPasswordHash) {
        String sql = """
            UPDATE users
            SET password_hash = ?
            WHERE user_id = ?
              AND auth_provider = 'LOCAL'
              AND account_status = 'ACTIVE'
            """;
        int updated = jdbcTemplate.update(sql, newPasswordHash, userId);
        return updated > 0;
    }

    public record GoogleUser(
            long userId,
            String fullName,
            String email,
            String googleId,
            String accountStatus
    ) {}

    public Optional<GoogleUser> findGoogleUserByGoogleId(String googleId) {
        String sql = """
            SELECT user_id, full_name, email,
                   google_id, account_status
            FROM users
            WHERE google_id = ?
              AND auth_provider = 'GOOGLE'
            LIMIT 1
            """;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new GoogleUser(
                        rs.getLong("user_id"),
                        rs.getString("full_name"),
                        rs.getString("email"),
                        rs.getString("google_id"),
                        rs.getString("account_status")
                ),
                googleId
        ).stream().findFirst();
    }

    public long createGoogleUser(
            String fullName,
            String email,
            String googleId
    ) {
        String sql = """
            INSERT INTO users
            (full_name, email, password_hash,
             auth_provider, google_id, account_status)
            VALUES (?, ?, NULL, 'GOOGLE', ?, 'ACTIVE')
            """;

        KeyHolder keyHolder = new GeneratedKeyHolder();

        jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(
                    sql,
                    Statement.RETURN_GENERATED_KEYS
            );

            statement.setString(1, fullName);
            statement.setString(2, email);
            statement.setString(3, googleId);

            return statement;
        }, keyHolder);

        if (keyHolder.getKey() == null) {
            throw new IllegalStateException(
                    "Khong lay duoc ID nguoi dung"
            );
        }

        return keyHolder.getKey().longValue();
    }

    public record UserSummary(
            long userId,
            String fullName,
            String email,
            String authProvider,
            String accountStatus
    ) {}

    public Optional<UserSummary> findUserSummaryByEmail(String email) {
        String sql = """
            SELECT user_id, full_name, email,
                   auth_provider, account_status
            FROM users
            WHERE email = ?
            LIMIT 1
            """;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new UserSummary(
                        rs.getLong("user_id"),
                        rs.getString("full_name"),
                        rs.getString("email"),
                        rs.getString("auth_provider"),
                        rs.getString("account_status")
                ),
                email
        ).stream().findFirst();
    }
}
