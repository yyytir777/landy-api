package com.landy.core.rental.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;

/** V41(expand 백필)·V42(contract 재백필·필수화)와 원장 불변식을 실제 PostgreSQL에서 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
class PaymentAllocationPostgresMigrationTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static JdbcClient jdbcClient;
    private static long monthlyPartialPaymentId;
    private static long rentOnlyPaymentId;
    private static long yearlyMaintenancePaymentId;
    private static long explicitPaymentId;
    private static long preContractPaymentId;
    private static long rollingWindowPaymentId;
    private static long nextRoomId = 1L;

    @BeforeAll
    static void migrateAroundUnallocatedPayments() {
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("40"))
                .load()
                .migrate();
        jdbcClient = JdbcClient.create(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

        // 현재 tenant 값이나 미래 정책이 아니라 납부 귀속월에 유효한 1월 정책(관리비 5만원)을 써야 한다.
        long monthlyTenantId = insertTenant(500_000L, 90_000L, "MONTHLY", "2026-01-01");
        insertPolicy(monthlyTenantId, 500_000L, 50_000L, "MONTHLY", "2026-01-01");
        insertPolicy(monthlyTenantId, 500_000L, 80_000L, "MONTHLY", "2026-07-01");
        monthlyPartialPaymentId = insertUnallocatedPayment(monthlyTenantId, "2026-05-01", 300_000L);
        explicitPaymentId = insertAllocatedPayment(monthlyTenantId, "2026-06-01", 250_000L, 200_000L, 50_000L);

        long rentOnlyTenantId = insertTenant(500_000L, 0L, "MONTHLY", "2026-01-01");
        insertPolicy(rentOnlyTenantId, 500_000L, 0L, "MONTHLY", "2026-01-01");
        rentOnlyPaymentId = insertUnallocatedPayment(rentOnlyTenantId, "2026-05-01", 300_000L);

        long yearlyTenantId = insertTenant(10_000_000L, 100_000L, "YEARLY", "2026-03-01");
        insertPolicy(yearlyTenantId, 10_000_000L, 100_000L, "YEARLY", "2026-03-01");
        yearlyMaintenancePaymentId = insertUnallocatedPayment(yearlyTenantId, "2026-06-01", 80_000L);

        // 재계약으로 계약 시작일이 뒤로 이동해, 과거 계약 구간의 초기 이력이 현재 계약 시작 전에 남은 케이스.
        long renewedTenantId = insertTenant(70_000L, 0L, "MONTHLY", "2026-05-18");
        insertPolicy(renewedTenantId, 70_000L, 0L, "MONTHLY", "2023-12-01");
        preContractPaymentId = insertUnallocatedPayment(renewedTenantId, "2024-01-01", 70_000L);

        // expand 배포 시점까지 적용 (V41 백필)
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("41"))
                .load()
                .migrate();

        // expand 롤링 창에서 V41 미포함 구버전 인스턴스가 배분 없이 남긴 행: V42가 재백필해야 한다.
        rollingWindowPaymentId = insertUnallocatedPayment(monthlyTenantId, "2026-04-01", 550_000L);

        // contract 배포 시점 적용 (V42 재백필 + NOT NULL + 합계 필수 CHECK)
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("42"))
                .load()
                .migrate();
    }

    @Test
    @DisplayName("contract 이후 두 배분 컬럼은 필수값이다")
    void makesAllocationColumnsNotNull() {
        Integer nullableColumns = jdbcClient.sql("""
                    select count(*)
                    from information_schema.columns
                    where table_schema = 'public'
                      and table_name = 'payments'
                      and column_name in ('rent_amount', 'maintenance_amount')
                      and is_nullable = 'YES'
                    """).query(Integer.class).single();
        assertThat(nullableColumns).isZero();

        assertThatThrownBy(() -> jdbcClient.sql("""
                        insert into payments (
                            user_id, tenant_id, billing_month, paid_at, amount,
                            payment_source, created_at, updated_at
                        ) values (1, 999, date '2030-01-01', date '2030-01-05', 100000,
                            'MANUAL', now(), now())
                        """).update()).hasMessageContaining("rent_amount");
    }

    private static long insertTenant(long rentPrice, long maintenanceFee, String cycle, String startDate) {
        long roomId = nextRoomId++;
        return jdbcClient
                .sql("""
                    insert into tenants (
                        user_id, property_id, room_id, name, phone, rent_price, maintenance_fee,
                        deposit_amount, payment_day, billing_timing, rent_billing_cycle,
                        start_date, notify_enabled, created_at, updated_at
                    ) values (
                        1, 1, :roomId, '백필 임차인', '010-1234-5678', :rentPrice, :maintenanceFee,
                        0, 5, 'PREPAID', :cycle, cast(:startDate as date), true, now(), now()
                    )
                    returning tenant_id
                    """)
                .param("rentPrice", rentPrice)
                .param("maintenanceFee", maintenanceFee)
                .param("roomId", roomId)
                .param("cycle", cycle)
                .param("startDate", startDate)
                .query(Long.class)
                .single();
    }

    private static void insertPolicy(
            long tenantId, long rentPrice, long maintenanceFee, String cycle, String effectiveFromMonth) {
        jdbcClient
                .sql("""
                    insert into tenant_billing_policies (
                        tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day,
                        billing_timing, rent_billing_cycle, created_at, updated_at
                    ) values (
                        :tenantId, cast(:effectiveFromMonth as date), :rentPrice, :maintenanceFee, 5,
                        'PREPAID', :cycle, now(), now()
                    )
                    """)
                .param("tenantId", tenantId)
                .param("effectiveFromMonth", effectiveFromMonth)
                .param("rentPrice", rentPrice)
                .param("maintenanceFee", maintenanceFee)
                .param("cycle", cycle)
                .update();
    }

    private static long insertUnallocatedPayment(long tenantId, String billingMonth, long amount) {
        return jdbcClient
                .sql("""
                    insert into payments (
                        user_id, tenant_id, billing_month, paid_at, amount,
                        payment_source, created_at, updated_at
                    ) values (
                        1, :tenantId, cast(:billingMonth as date), cast(:billingMonth as date), :amount,
                        'MANUAL', now(), now()
                    )
                    returning payment_id
                    """)
                .param("tenantId", tenantId)
                .param("billingMonth", billingMonth)
                .param("amount", amount)
                .query(Long.class)
                .single();
    }

    private static long insertAllocatedPayment(
            long tenantId, String billingMonth, long amount, long rentAmount, long maintenanceAmount) {
        return jdbcClient
                .sql("""
                    insert into payments (
                        user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                        maintenance_amount, payment_source, created_at, updated_at
                    ) values (
                        1, :tenantId, cast(:billingMonth as date), cast(:billingMonth as date), :amount,
                        :rentAmount, :maintenanceAmount, 'MANUAL', now(), now()
                    )
                    returning payment_id
                    """)
                .param("tenantId", tenantId)
                .param("billingMonth", billingMonth)
                .param("amount", amount)
                .param("rentAmount", rentAmount)
                .param("maintenanceAmount", maintenanceAmount)
                .query(Long.class)
                .single();
    }

    private record Allocation(long rentAmount, long maintenanceAmount) {}
}
