package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.List;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;

/** V39의 기존 데이터 보존과 V78의 일시납 전환·실패 시 원장 보존을 같은 PostgreSQL에서 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
class RentBillingCyclePostgresMigrationTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static JdbcClient jdbcClient;
    private static long tenantId;
    private static long billingPolicyId;
    private static long attachedMemoId;
    private static long emptyMemoId;
    private static long paymentId;

    @BeforeAll
    static void migrateAroundLegacyRows() {
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("38"))
                .load()
                .migrate();
        jdbcClient = JdbcClient.create(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

        tenantId = jdbcClient.sql("""
                    insert into tenants (
                        user_id, property_id, room_id, name, phone, rent_price, maintenance_fee,
                        deposit_amount, payment_day, start_date, notify_enabled, created_at, updated_at
                    ) values (
                        1, 1, 1, '기존 임차인', '010-1234-5678', 500000, 50000,
                        10000000, 5, date '2026-01-01', true, now(), now()
                    )
                    returning tenant_id
                    """).query(Long.class).single();
        billingPolicyId = jdbcClient
                .sql("""
                    insert into tenant_billing_policies (
                        tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day,
                        created_at, updated_at
                    ) values (:tenantId, date '2026-01-01', 500000, 50000, 5, now(), now())
                    returning tenant_billing_policy_id
                    """)
                .param("tenantId", tenantId)
                .query(Long.class)
                .single();
        attachedMemoId = insertMemo(tenantId, "첨부 메모");
        emptyMemoId = insertMemo(null, "공실 메모");
        paymentId = jdbcClient
                .sql("""
                    insert into payments (
                        user_id, tenant_id, billing_month, paid_at, amount, payment_source,
                        created_at, updated_at
                    ) values (1, :tenantId, date '2026-01-01', date '2026-01-05', 550000, 'MANUAL', now(), now())
                    returning payment_id
                    """)
                .param("tenantId", tenantId)
                .query(Long.class)
                .single();

        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("77"))
                .load()
                .migrate();
    }

    @Test
    @DisplayName("V43이 CHECK를 non-negative로 완화해 월세 0원 청구 정책을 저장할 수 있다")
    void allowsZeroRentPricePolicy() {
        Long zeroRentPolicyId = jdbcClient
                .sql("""
                    insert into tenant_billing_policies (
                        tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day,
                        billing_timing, rent_billing_cycle, created_at, updated_at
                    ) values (:tenantId, date '2031-01-01', 0, 0, 5, 'PREPAID', 'MONTHLY', now(), now())
                    returning tenant_billing_policy_id
                    """)
                .param("tenantId", tenantId)
                .query(Long.class)
                .single();
        assertThat(zeroRentPolicyId).isNotNull();

        assertThatThrownBy(() -> jdbcClient.sql("""
                    insert into tenant_billing_policies (
                        tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day,
                        billing_timing, rent_billing_cycle, created_at, updated_at
                    ) values (:tenantId, date '2031-02-01', -1, 0, 5, 'PREPAID', 'MONTHLY', now(), now())
                    """).param("tenantId", tenantId).update())
                .hasMessageContaining("rent_price_non_negative");

        jdbcClient
                .sql("delete from tenant_billing_policies where tenant_billing_policy_id = :policyId")
                .param("policyId", zeroRentPolicyId)
                .update();
    }

    @Test
    @DisplayName("임차인·적용월당 미삭제 청구 정책은 하나만 허용하고 soft delete된 행은 중복으로 보지 않는다")
    void allowsOnlyOneActivePolicyPerTenantAndMonth() {
        // @BeforeAll이 (tenantId, 2026-01-01)의 활성 정책을 이미 저장했다.
        assertThatThrownBy(() -> jdbcClient.sql("""
                    insert into tenant_billing_policies (
                        tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day,
                        created_at, updated_at
                    ) values (:tenantId, date '2026-01-01', 600000, 0, 5, now(), now())
                    """).param("tenantId", tenantId).update())
                .hasMessageContaining("ux_tenant_billing_policies_tenant_effective_from_month_active");

        Long deletedDuplicateId = jdbcClient
                .sql("""
                    insert into tenant_billing_policies (
                        tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day,
                        created_at, updated_at, deleted_at
                    ) values (:tenantId, date '2026-01-01', 600000, 0, 5, now(), now(), now())
                    returning tenant_billing_policy_id
                    """)
                .param("tenantId", tenantId)
                .query(Long.class)
                .single();
        assertThat(deletedDuplicateId).isNotNull();

        jdbcClient
                .sql("delete from tenant_billing_policies where tenant_billing_policy_id = :policyId")
                .param("policyId", deletedDuplicateId)
                .update();
    }

    @Test
    @DisplayName("연 주기 임차인은 선불만 저장할 수 있고 YEARLY+POSTPAID는 스키마가 거절한다")
    void rejectsYearlyPostpaidCombination() {
        assertThatThrownBy(() -> jdbcClient.sql("""
                        insert into tenants (
                            user_id, property_id, room_id, name, phone, rent_price, maintenance_fee,
                            deposit_amount, payment_day, billing_timing, rent_billing_cycle,
                            start_date, notify_enabled, created_at, updated_at
                        ) values (
                            1, 1, 3, '연세 후불 임차인', '010-3333-3333', 10000000, 0,
                            0, 5, 'POSTPAID', 'YEARLY', date '2031-01-01', true, now(), now()
                        )
                        """).update()).hasMessageContaining("tenants_yearly_prepaid_check");

        Long yearlyPrepaidTenantId = jdbcClient.sql("""
                    insert into tenants (
                        user_id, property_id, room_id, name, phone, rent_price, maintenance_fee,
                        deposit_amount, payment_day, billing_timing, rent_billing_cycle,
                        start_date, end_date, notify_enabled, created_at, updated_at
                    ) values (
                        1, 1, 3, '연세 임차인', '010-4444-4444', 10000000, 0,
                        0, 5, 'PREPAID', 'YEARLY', date '2031-01-01', date '2031-12-31', true, now(), now()
                    )
                    returning tenant_id
                    """).query(Long.class).single();
        assertThat(findCycle("tenants", "tenant_id", yearlyPrepaidTenantId)).isEqualTo("YEARLY");
    }

    @Test
    @DisplayName("스키마는 배분의 두 몫을 필수로 하고 합계가 총액과 같도록 강제한다")
    void enforcesAllocationInvariantOnPayments() {
        // 합계 불일치
        assertThatThrownBy(() -> jdbcClient.sql("""
                        insert into payments (
                            user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                            maintenance_amount, payment_source, created_at, updated_at
                        ) values (1, :tenantId, date '2026-02-01', date '2026-02-05', 550000, 500000,
                            40000, 'MANUAL', now(), now())
                        """).param("tenantId", tenantId).update())
                .hasMessageContaining("payments_allocation_check");
        // 한쪽 누락
        assertThatThrownBy(() -> jdbcClient.sql("""
                        insert into payments (
                            user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                            payment_source, created_at, updated_at
                        ) values (1, :tenantId, date '2026-03-01', date '2026-03-05', 550000, 550000,
                            'MANUAL', now(), now())
                        """).param("tenantId", tenantId).update())
                .hasMessageContaining("maintenance_amount");

        Boolean validAllocationStored = jdbcClient
                .sql("""
                    insert into payments (
                        user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                        maintenance_amount, payment_source, created_at, updated_at
                    ) values (1, :tenantId, date '2026-04-01', date '2026-04-05', 550000, 500000,
                        50000, 'MANUAL', now(), now())
                    returning rent_amount = 500000 and maintenance_amount = 50000
                    """)
                .param("tenantId", tenantId)
                .query(Boolean.class)
                .single();
        assertThat(validAllocationStored).isTrue();
    }

    @Nested
    @DisplayName("V78 ONE_TIME 최종 전환")
    class OneTimeMigration {

        private Connection connection;
        private JdbcClient migrationJdbc;

        @BeforeEach
        void openIsolatedMigrationTransaction() throws Exception {
            connection =
                    DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
            connection.setAutoCommit(false);
            migrationJdbc = JdbcClient.create(new SingleConnectionDataSource(connection, true));
        }

        @AfterEach
        void restorePreMigrationSchemaAndRows() throws Exception {
            if (connection != null) {
                try {
                    connection.rollback();
                } finally {
                    connection.close();
                }
            }
        }

        @Test
        @DisplayName("최종 CHECK는 YEARLY·일시납 후불·종료일 삭제를 거절하고 메모 null은 허용한다")
        void enforcesFinalCycleTimingAndEndDateChecks() throws Exception {
            long tenant = insertYearlyTenant("2026-03-20", "2026-11-19", 8_000_000L, false);
            long policy = insertPolicy(tenant, "2026-03-01", 8_000_000L, 0L, 5, false);
            long memo = insertSnapshot(tenant, "YEARLY", false);
            applyOneTimeMigration();

            assertRejected(
                    "update tenants set rent_billing_cycle = 'YEARLY' where tenant_id = " + tenant,
                    "tenants_rent_billing_cycle_check");
            assertRejected(
                    "update tenant_billing_policies set rent_billing_cycle = 'YEARLY' where tenant_billing_policy_id = "
                            + policy,
                    "tenant_billing_policies_rent_billing_cycle_check");
            assertRejected(
                    "update room_memos set rent_billing_cycle = 'YEARLY' where room_memo_id = " + memo,
                    "room_memos_rent_billing_cycle_check");
            assertRejected(
                    "update tenants set billing_timing = 'POSTPAID' where tenant_id = " + tenant,
                    "tenants_one_time_prepaid_check");
            assertRejected(
                    "update tenant_billing_policies set billing_timing = 'POSTPAID' where tenant_billing_policy_id = "
                            + policy,
                    "tenant_billing_policies_one_time_prepaid_check");
            assertRejected(
                    "update tenants set end_date = null where tenant_id = " + tenant,
                    "tenants_one_time_end_date_required");
            migrationJdbc
                    .sql("update room_memos set rent_billing_cycle = null where room_memo_id = :id")
                    .param("id", memo)
                    .update();
        }

        private void applyOneTimeMigration() throws Exception {
            String sql = new ClassPathResource("db/migration/V78__replace_yearly_rent_with_one_time.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }

        private void assertRejected(String sql, String constraint) throws Exception {
            Savepoint beforeWrite = connection.setSavepoint();
            assertThatThrownBy(() -> migrationJdbc.sql(sql).update()).hasMessageContaining(constraint);
            connection.rollback(beforeWrite);
        }

        private long insertYearlyTenant(String start, String end, long rent, boolean deleted) {
            return migrationJdbc
                    .sql("""
                        insert into tenants (
                            user_id, property_id, room_id, name, phone, rent_price, maintenance_fee,
                            deposit_amount, payment_day, billing_timing, rent_billing_cycle, start_date,
                            end_date, notify_enabled, created_at, updated_at, deleted_at
                        ) values (
                            1, 1, 10000, '이관 계약', '010-0000-0000', :rent, 50000, 0, 5,
                            'PREPAID', 'YEARLY', cast(:start as date), cast(:end as date), true,
                            timestamp '2026-01-01 10:00:00', timestamp '2026-02-01 11:00:00',
                            case when :deleted then timestamp '2026-02-02 12:00:00' else null end
                        ) returning tenant_id
                        """)
                    .param("rent", rent)
                    .param("start", start)
                    .param("end", end)
                    .param("deleted", deleted)
                    .query(Long.class)
                    .single();
        }

        private long insertPolicy(long tenant, String month, long rent, long fee, int day, boolean deleted) {
            return migrationJdbc
                    .sql("""
                        insert into tenant_billing_policies (
                            tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day,
                            billing_timing, rent_billing_cycle, created_at, updated_at, deleted_at
                        ) values (
                            :tenant, cast(:month as date), :rent, :fee, :day, 'PREPAID', 'YEARLY',
                            timestamp '2026-01-01 10:00:00', timestamp '2026-02-01 11:00:00',
                            case when :deleted then timestamp '2026-02-02 12:00:00' else null end
                        ) returning tenant_billing_policy_id
                        """)
                    .param("tenant", tenant)
                    .param("month", month)
                    .param("rent", rent)
                    .param("fee", fee)
                    .param("day", day)
                    .param("deleted", deleted)
                    .query(Long.class)
                    .single();
        }

        private long insertSnapshot(Long tenant, String cycle, boolean deleted) {
            return migrationJdbc
                    .sql("""
                        insert into room_memos (
                            user_id, room_id, content, tenant_id, tenant_name, payment_day, rent_billing_cycle,
                            created_at, updated_at, deleted_at
                        ) values (
                            1, 10000, '이관 스냅샷', :tenant, :name, 5, :cycle,
                            timestamp '2026-01-01 10:00:00', timestamp '2026-02-01 11:00:00',
                            case when :deleted then timestamp '2026-02-02 12:00:00' else null end
                        ) returning room_memo_id
                        """)
                    .param("tenant", tenant)
                    .param("name", tenant == null ? null : "이관 계약")
                    .param("cycle", cycle)
                    .param("deleted", deleted)
                    .query(Long.class)
                    .single();
        }

        private List<String> snapshot(String table, String id, boolean omitCycle) {
            String expression = omitCycle ? "to_jsonb(snapshot_row) - 'rent_billing_cycle'" : "to_jsonb(snapshot_row)";
            return migrationJdbc
                    .sql("select (" + expression + ")::text from " + table + " snapshot_row order by " + id)
                    .query(String.class)
                    .list();
        }

        private String cycle(String table, String id, long value) {
            return migrationJdbc
                    .sql("select rent_billing_cycle from " + table + " where " + id + " = :id")
                    .param("id", value)
                    .query(String.class)
                    .single();
        }
    }

    private static long insertMemo(Long attachedTenantId, String content) {
        return jdbcClient
                .sql("""
                    insert into room_memos (
                        user_id, room_id, content, tenant_id, tenant_name, payment_day, created_at, updated_at
                    ) values (1, 1, :content, :tenantId, :tenantName, 5, now(), now())
                    returning room_memo_id
                    """)
                .param("content", content)
                .param("tenantId", attachedTenantId)
                .param("tenantName", attachedTenantId != null ? "기존 임차인" : null)
                .query(Long.class)
                .single();
    }

    private static String findCycle(String table, String idColumn, long id) {
        return jdbcClient
                .sql("select rent_billing_cycle from %s where %s = :id".formatted(table, idColumn))
                .param("id", id)
                .query(String.class)
                .single();
    }
}
