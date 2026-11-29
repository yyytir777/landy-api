package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class BillingTimingPostgresMigrationTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static JdbcClient jdbcClient;
    private static long tenantId;
    private static long billingPolicyId;
    private static long attachedMemoId;
    private static long emptyMemoId;

    @BeforeAll
    static void migrateAroundLegacyRows() {
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("37"))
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
                        10000000, 31, date '2026-01-01', true, now(), now()
                    )
                    returning tenant_id
                    """).query(Long.class).single();
        billingPolicyId = jdbcClient
                .sql("""
                    insert into tenant_billing_policies (
                        tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day,
                        created_at, updated_at
                    ) values (
                        :tenantId, date '2026-01-01', 500000, 50000, 31, now(), now()
                    )
                    returning tenant_billing_policy_id
                    """)
                .param("tenantId", tenantId)
                .query(Long.class)
                .single();
        attachedMemoId = insertMemo(tenantId, "첨부 메모");
        emptyMemoId = insertMemo(null, "공실 메모");

        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @Test
    @DisplayName("V38은 신버전의 명시 POSTPAID·공실 null을 보존하고 호환 trigger를 만들지 않는다")
    void preservesExplicitNewShapeWithoutCompatibilityTriggers() {
        long explicitPostpaidTenantId = jdbcClient.sql("""
                    insert into tenants (
                        user_id, property_id, room_id, name, phone, rent_price, maintenance_fee,
                        deposit_amount, payment_day, billing_timing, start_date, notify_enabled,
                        created_at, updated_at
                    ) values (
                        1, 1, 3, '후불 임차인', '010-3333-3333', 700000, 0,
                        10000000, 10, 'POSTPAID', date '2031-01-01', true, now(), now()
                    )
                    returning tenant_id
                    """).query(Long.class).single();
        String policyTiming = jdbcClient
                .sql("""
                    insert into tenant_billing_policies (
                        tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day,
                        billing_timing, created_at, updated_at
                    ) values (:tenantId, date '2031-01-01', 700000, 0, 10, 'POSTPAID', now(), now())
                    returning billing_timing
                    """)
                .param("tenantId", explicitPostpaidTenantId)
                .query(String.class)
                .single();
        String memoTiming = jdbcClient
                .sql("""
                    insert into room_memos (
                        user_id, room_id, content, tenant_id, tenant_name, payment_day,
                        billing_timing, created_at, updated_at
                    ) values (
                        1, 3, '후불 첨부 메모', :tenantId, '후불 임차인', 10,
                        'POSTPAID', now(), now()
                    )
                    returning billing_timing
                    """)
                .param("tenantId", explicitPostpaidTenantId)
                .query(String.class)
                .single();
        Boolean explicitEmptyMemoTimingIsNull =
                jdbcClient.sql("""
                    insert into room_memos (
                        user_id, room_id, content, billing_timing, created_at, updated_at
                    ) values (1, 3, '신버전 공실 메모', null, now(), now())
                    returning billing_timing is null
                    """).query(Boolean.class).single();
        Integer compatibilityObjectCount =
                jdbcClient.sql("""
                    select
                        (select count(*) from pg_trigger
                         where tgname in (
                             'trg_tenant_billing_policies_derive_billing_timing',
                             'trg_room_memos_derive_billing_timing'
                         ) and not tgisinternal)
                      + (select count(*) from pg_proc
                         where proname in (
                             'derive_tenant_billing_policy_timing',
                             'derive_room_memo_billing_timing'
                         ))
                    """).query(Integer.class).single();

        assertThat(findTiming("tenants", "tenant_id", explicitPostpaidTenantId)).isEqualTo("POSTPAID");
        assertThat(policyTiming).isEqualTo("POSTPAID");
        assertThat(memoTiming).isEqualTo("POSTPAID");
        assertThat(explicitEmptyMemoTimingIsNull).isTrue();
        assertThat(compatibilityObjectCount).isZero();
    }

    @Test
    @DisplayName("V38은 알 수 없는 billing_timing 저장을 거부한다")
    void rejectsUnknownBillingTiming() {
        assertThatThrownBy(() -> jdbcClient
                        .sql("update tenants set billing_timing = 'UNKNOWN' where tenant_id = :tenantId")
                        .param("tenantId", tenantId)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static long insertMemo(Long targetTenantId, String content) {
        if (targetTenantId == null) {
            return jdbcClient
                    .sql("""
                        insert into room_memos (user_id, room_id, content, created_at, updated_at)
                        values (1, 1, :content, now(), now())
                        returning room_memo_id
                        """)
                    .param("content", content)
                    .query(Long.class)
                    .single();
        }
        return jdbcClient
                .sql("""
                    insert into room_memos (
                        user_id, room_id, content, tenant_id, tenant_name, payment_day, created_at, updated_at
                    ) values (1, 1, :content, :tenantId, '기존 임차인', 31, now(), now())
                    returning room_memo_id
                    """)
                .param("content", content)
                .param("tenantId", targetTenantId)
                .query(Long.class)
                .single();
    }

    private String findTiming(String tableName, String idColumn, long id) {
        return jdbcClient
                .sql("select billing_timing from " + tableName + " where " + idColumn + " = :id")
                .param("id", id)
                .query(String.class)
                .single();
    }
}
