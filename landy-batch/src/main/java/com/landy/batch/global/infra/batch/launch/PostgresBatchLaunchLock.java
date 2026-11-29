package com.landy.batch.global.infra.batch.launch;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.springframework.stereotype.Component;

/** JobExecution 생성 구간을 timeout이 있는 PostgreSQL transaction advisory lock으로 직렬화한다. */
@Component
public class PostgresBatchLaunchLock implements BatchLaunchLock {

    private static final String LOCK_TIMEOUT = "5s";

    private final DataSource dataSource;

    public PostgresBatchLaunchLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void execute(long lockKey, Runnable launch) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                setLockTimeout(connection);
                acquireTransactionLock(connection, lockKey);
                launch.run();
                connection.commit();
            } catch (RuntimeException | Error exception) {
                rollback(connection, exception);
                throw exception;
            } catch (SQLException exception) {
                rollback(connection, exception);
                throw new IllegalStateException("Batch 시작 lock을 처리할 수 없습니다: lockKey=" + lockKey, exception);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Batch 시작 lock 연결을 처리할 수 없습니다: lockKey=" + lockKey, exception);
        }
    }

    private void setLockTimeout(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("select set_config('lock_timeout', ?, true)")) {
            statement.setString(1, LOCK_TIMEOUT);
            statement.executeQuery();
        }
    }

    private void acquireTransactionLock(Connection connection, long lockKey) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("select pg_advisory_xact_lock(?)")) {
            statement.setLong(1, lockKey);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new SQLException("PostgreSQL advisory lock 결과가 없습니다.");
                }
            }
        }
    }

    private void rollback(Connection connection, Throwable failure) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
        }
    }
}
