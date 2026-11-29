package com.landy.core.rental.tenant.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

/** 승인된 기간 중복을 저장하는 V75가 기존 계약과 나머지 공간·계약 제약을 보존하는지 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
class TenantContractOverlapApprovalMigrationPostgresTest {
    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private JdbcTemplate jdbc;

    @BeforeEach
    void prepareBeforeApprovalMigration() {
        flyway("73").clean();
        flyway("73").migrate();
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @Test
    void dropsOnlyPeriodExclusionAndPreservesExistingRowsAndOtherConstraints() {
        long room = room();
        LocalDate boundary = LocalDate.of(2026, 12, 25);
        long first = tenant(room, boundary.minusYears(1), boundary);
        assertThatThrownBy(() -> tenant(room, boundary, boundary.plusYears(1)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ex_tenants_room_contract_overlap");

        flyway("75").migrate();

        long next = tenant(room, boundary, boundary.plusYears(1));
        long openEnded = tenant(room, boundary, null);
        assertThat(next).isNotEqualTo(first).isNotEqualTo(openEnded);
        assertThat(jdbc.queryForObject("select end_date from tenants where tenant_id=?", LocalDate.class, first))
                .isEqualTo(boundary);
        assertThat(jdbc.queryForObject("select count(*) from tenants where room_id=?", Integer.class, room))
                .isEqualTo(3);
        assertThatThrownBy(this::room)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("ux_rooms_property_name_active");
        assertThatThrownBy(() -> jdbc.update("update tenants set room_id=null where tenant_id=?", first))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "update tenants set rent_billing_cycle='YEARLY',billing_timing='POSTPAID' where tenant_id=?",
                        first))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private long room() {
        return jdbc.queryForObject(
                "insert into rooms(user_id,property_id,name,created_at,updated_at) values(1,1,'101',now(),now()) returning room_id",
                Long.class);
    }

    private long tenant(long room, LocalDate start, LocalDate end) {
        return jdbc.queryForObject("""
                insert into tenants(user_id,property_id,room_id,name,phone,rent_price,maintenance_fee,deposit_amount,payment_day,
                    start_date,end_date,notify_enabled,created_at,updated_at)
                values(1,1,?,'임차인','010-1234-5678',500000,0,0,25,?,?,true,now(),now()) returning tenant_id
                """, Long.class, room, start, end);
    }

    private Flyway flyway(String target) {
        return PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .target(target)
                .load();
    }
}
