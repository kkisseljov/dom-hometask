package dev.mugloar.backend.automation;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * Serializes automated runs across launchers connected to the same PostgreSQL database.
 */
@Component
@RequiredArgsConstructor
class AutoPlayRunLock {

    // PostgreSQL's two-int advisory key space is separate from the gameplay bigint key space.
    private static final String TRY_LOCK = "select pg_try_advisory_lock(1297434444, 1)";

    private final DataSourceProperties database;

    /**
     * Returns the run lease, or null when another connection already holds it.
     */
    Lease tryAcquire() throws SQLException {
        // This connection owns the lock until physical close and never enters the gameplay pool.
        var connection = DriverManager.getConnection(
                database.determineUrl(),
                database.determineUsername(),
                database.determinePassword()
        );

        boolean acquired = false;
        try {
            acquired = tryLock(connection);
            return acquired ? new Lease(connection) : null;
        } finally {
            if (!acquired) {
                connection.close();
            }
        }
    }

    /**
     * Tries the session advisory lock on the supplied connection with a bounded query timeout.
     */
    private boolean tryLock(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(5);

            try (var result = statement.executeQuery(TRY_LOCK)) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    /**
     * Owns the physical connection holding the run lock.
     */
    record Lease(Connection connection) implements AutoCloseable {

        /**
         * Checks whether the original lock connection is still usable.
         */
        boolean isValid() throws SQLException {
            return connection.isValid(2);
        }

        /**
         * Releases the run lock by closing its physical connection.
         */
        @Override
        public void close() throws SQLException {
            connection.close();
        }
    }
}
