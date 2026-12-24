package com.moneylens.backend.auth.session;

import java.sql.Connection;
import java.sql.SQLException;
import org.springframework.jdbc.datasource.AbstractDataSource;

/**
 * QA-only capability. No production bean implements this class.
 * Implementations must verify running container image mariadb:10.4.32, loopback,
 * dynamically mapped non-3306 port and moneylens_qa_* catalog BEFORE each connection,
 * then verify server identity before returning it. Never wrap a production pool.
 */
public abstract class SessionQaDataSource extends AbstractDataSource {
    protected abstract Connection openVerifiedConnection() throws SQLException;
    @Override public final Connection getConnection() throws SQLException {
        return openVerifiedConnection();
    }
    @Override public final Connection getConnection(String username, String password) throws SQLException {
        throw new SQLException("Explicit credentials forbidden for Session QA");
    }
}
