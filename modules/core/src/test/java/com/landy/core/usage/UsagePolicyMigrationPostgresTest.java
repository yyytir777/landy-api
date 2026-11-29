package com.landy.core.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class UsagePolicyMigrationPostgresTest {
    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @Test
    void transitionPreservesExistingAndReservedCreditsWhileNewRowsReceiveZeroAlimtalk() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE users (user_id BIGINT, user_status TEXT, deleted_at TIMESTAMP)");
            statement.execute("INSERT INTO users VALUES (1,'VERIFIED',NULL),(2,'ONBOARDED',NULL),(3,'ONBOARDED',NULL)");
            statement.execute(resource("V94__add_usage_allowances.sql"));
            statement.execute(
                    "UPDATE usage_allowances SET alimtalk_remaining=7, alimtalk_reserved=2, contract_remaining=1, contract_reserved=2 WHERE user_id=1");
            statement.execute("UPDATE usage_allowances SET alimtalk_remaining=0, contract_remaining=0 WHERE user_id=2");
            statement.execute("UPDATE usage_allowances SET deleted_at=CURRENT_TIMESTAMP WHERE user_id=3");
            statement.execute(resource("V96__one_time_free_allowances.sql"));
            try (ResultSet rows = statement.executeQuery(
                    "SELECT user_id,alimtalk_remaining,alimtalk_reserved,alimtalk_free_limit,contract_remaining,contract_reserved FROM usage_allowances ORDER BY user_id")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(2)).isEqualTo(7);
                assertThat(rows.getInt(3)).isEqualTo(2);
                assertThat(rows.getInt(4)).isEqualTo(30);
                assertThat(rows.getInt(5)).isEqualTo(1);
                assertThat(rows.getInt(6)).isEqualTo(2);
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(2)).isZero();
                assertThat(rows.getInt(4)).isEqualTo(30);
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(2)).isEqualTo(30);
                assertThat(rows.getInt(4)).isEqualTo(30);
            }
            statement.execute("INSERT INTO usage_allowances(user_id) VALUES (4)");
            try (ResultSet row = statement.executeQuery(
                    "SELECT alimtalk_remaining,alimtalk_free_limit,contract_remaining FROM usage_allowances WHERE user_id=4")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getInt(1)).isZero();
                assertThat(row.getInt(2)).isZero();
                assertThat(row.getInt(3)).isEqualTo(5);
            }
            assertThatThrownBy(() ->
                            statement.execute("UPDATE usage_allowances SET alimtalk_remaining=30 WHERE user_id=4"))
                    .isInstanceOf(SQLException.class);
            statement.execute("UPDATE usage_allowances SET alimtalk_reserved=1,alimtalk_remaining=8 WHERE user_id=1");
            try (ResultSet columns = statement.executeQuery(
                    "SELECT count(*) FROM information_schema.columns WHERE table_name='usage_allowances' AND column_name='contract_refill_month'")) {
                assertThat(columns.next()).isTrue();
                assertThat(columns.getInt(1)).isZero();
            }
        }
    }

    private String resource(String name) throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/db/migration/" + name)) {
            if (stream == null) throw new IllegalStateException(name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
