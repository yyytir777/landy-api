package com.landy.core.rental.room.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class RoomSchemaContractPostgresMigrationTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static JdbcClient jdbcClient;

    @BeforeAll
    static void migrate() {
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbcClient = JdbcClient.create(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @Test
    @DisplayName("계약 기간 중복 승인 스키마는 room_id NOT NULL을 유지하고 강제 겹침 제약을 제거한다")
    void keepsCanonicalRoomIdConstraints() {
        assertThat(isColumnNullable("tenants", "room_id")).isFalse();
        assertThat(countConstraint("ex_tenants_room_contract_overlap")).isZero();
        assertThat(countConstraint("ex_tenants_property_room_contract_overlap")).isZero();
        assertThat(countIndex("ux_tenants_property_room_active")).isZero();
    }

    @Test
    @DisplayName("호실 메모의 고정 시각은 nullable이고 기본값을 두지 않는다")
    void roomMemoPinnedAtIsNullable() {
        assertThat(countColumn("room_memos", "pinned_at")).isOne();
        assertThat(isColumnNullable("room_memos", "pinned_at")).isTrue();
        assertThat(hasNoColumnDefault("room_memos", "pinned_at")).isTrue();
    }

    private int countColumn(String tableName, String columnName) {
        return jdbcClient
                .sql("""
                    select count(*) from information_schema.columns
                    where table_schema = 'public' and table_name = :tableName and column_name = :columnName
                    """)
                .param("tableName", tableName)
                .param("columnName", columnName)
                .query(Integer.class)
                .single();
    }

    private boolean isColumnNullable(String tableName, String columnName) {
        return jdbcClient
                .sql("""
                    select is_nullable = 'YES' from information_schema.columns
                    where table_schema = 'public' and table_name = :tableName and column_name = :columnName
                    """)
                .param("tableName", tableName)
                .param("columnName", columnName)
                .query(Boolean.class)
                .single();
    }

    private boolean hasNoColumnDefault(String tableName, String columnName) {
        return jdbcClient
                .sql("""
                    select column_default is null from information_schema.columns
                    where table_schema = 'public' and table_name = :tableName and column_name = :columnName
                    """)
                .param("tableName", tableName)
                .param("columnName", columnName)
                .query(Boolean.class)
                .single();
    }

    private int countConstraint(String constraintName) {
        return jdbcClient
                .sql("select count(*) from pg_constraint where conname = :constraintName")
                .param("constraintName", constraintName)
                .query(Integer.class)
                .single();
    }

    private int countIndex(String indexName) {
        return jdbcClient
                .sql("select count(*) from pg_indexes where schemaname = 'public' and indexname = :indexName")
                .param("indexName", indexName)
                .query(Integer.class)
                .single();
    }
}
