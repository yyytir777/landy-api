package com.landy.batch.subscription.infra.batch.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

import com.landy.batch.subscription.implementation.SubscriptionReconciliationTargetReader;
import com.landy.core.user.domain.entity.User;

/** 네 우선순위의 실제 JPQL을 같은 작은 H2 준비에서 검증한다. 별도 Boot 실행·외부 HTTP·컨테이너를 만들지 않는다. */
@DataJpaTest(
        properties = {
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.flyway.enabled=false",
            "spring.datasource.generate-unique-name=true",
            "spring.datasource.hikari.data-source-properties.MODE=PostgreSQL"
        })
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = SubscriptionReconciliationTargetRepositoryTest.PersistenceConfiguration.class)
class SubscriptionReconciliationTargetRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-10-06T00:00:00Z");
    private static final List<Long> NO_EXCLUSIONS = List.of(-1L);

    @Autowired
    SubscriptionReconciliationTargetRepository targets;

    @Autowired
    DataSource dataSource;

    JdbcClient jdbc;

    @BeforeEach
    void setUp() {
        jdbc = JdbcClient.create(dataSource);
    }

    @Test
    void recentlyExpiredSubscriptionIsStillCheckedForMissingRenewalAndNoneRemainsInDailySweep() {
        accountAndSync(1, "SUCCEEDED", NOW.minusSeconds(20 * 60), NOW, null, false);
        store(1, false, NOW.minusSeconds(60), null);
        accountAndSync(2, "SUCCEEDED", NOW.minusSeconds(25 * 3600), NOW, null, false);
        accountAndSync(3, "STOPPED", NOW.minusSeconds(25 * 3600), NOW, null, false);
        accountAndSync(4, "SUCCEEDED", NOW.minusSeconds(25 * 3600), NOW, null, true);

        assertThat(targets.findRecent(
                        NOW, NOW.minusSeconds(15 * 60), NOW.minusSeconds(86400), NO_EXCLUSIONS, PageRequest.of(0, 10)))
                .containsExactly(1L);
        assertThat(targets.findSweep(NOW, NOW.minusSeconds(86400), NO_EXCLUSIONS, PageRequest.of(0, 10)))
                .containsExactly(2L);
    }

    @Test
    void dueDeadAndExpiredLeaseAreRecoveredWithoutBypassingFutureBackoffOrLiveClaim() {
        accountAndSync(1, "DEAD", null, NOW, null, false);
        accountAndSync(2, "PROCESSING", null, NOW, NOW, false);
        accountAndSync(3, "RETRY", null, NOW.plusSeconds(60), null, false);
        accountAndSync(4, "PROCESSING", null, NOW, NOW.plusSeconds(60), false);

        assertThat(targets.findReady(NOW, NO_EXCLUSIONS, PageRequest.of(0, 10))).containsExactly(1L, 2L);
    }

    @Test
    void graceRunsFirstAndSeparateLaneReservationsKeepNoneAccountsMovingDuringReadyBacklog() {
        accountAndSync(1, "SUCCEEDED", NOW.minusSeconds(30 * 60), NOW, null, false);
        store(1, true, null, NOW.plusSeconds(7 * 60));
        accountAndSync(2, "PENDING", null, NOW, null, false);
        accountAndSync(3, "SUCCEEDED", NOW.minusSeconds(30 * 60), NOW, null, false);
        store(3, true, NOW.plusSeconds(3600), null);
        accountAndSync(4, "SUCCEEDED", NOW.minusSeconds(25 * 3600), NOW, null, false);
        accountAndSync(5, "PENDING", null, NOW, null, false);

        assertThat(new SubscriptionReconciliationTargetReader(targets).readCandidates(NOW, 4))
                .containsExactly(1L, 2L, 3L, 4L);
    }

    @Test
    void unusedLaneBudgetIsReassignedAndSuccessAdvancesTheOldestFirstCursor() {
        for (long id = 1; id <= 6; id++) {
            accountAndSync(id, "SUCCEEDED", NOW.minusSeconds(30 * 60), NOW, null, false);
            store(id, true, NOW.plusSeconds(3600), null);
        }
        SubscriptionReconciliationTargetReader reader = new SubscriptionReconciliationTargetReader(targets);
        assertThat(reader.readCandidates(NOW, 4)).containsExactly(1L, 2L, 3L, 4L);
        jdbc.sql("update subscription_sync_requests set last_success_at=:now where user_id in (1, 2, 3, 4)")
                .param("now", Timestamp.from(NOW))
                .update();
        assertThat(reader.readCandidates(NOW, 4)).containsExactly(5L, 6L);
    }

    private void accountAndSync(
            long id, String state, Instant lastSuccess, Instant retryAt, Instant lease, boolean deleted) {
        jdbc.sql("""
                        insert into users(user_id,user_uuid,provider,email,user_status,notify_due,alimtalk_enabled,
                          notify_overdue,notify_contract_expiry,created_at,updated_at,deleted_at)
                        values (:id,:uuid,'GOOGLE',:email,'ONBOARDED',true,true,true,true,current_timestamp,current_timestamp,:deleted)
                        """)
                .param("id", id)
                .param("uuid", UUID.randomUUID())
                .param("email", "test" + id + "@example.test")
                .param("deleted", deleted ? Timestamp.from(NOW) : null)
                .update();
        jdbc.sql("""
                        insert into subscription_sync_requests(subscription_sync_request_id,user_id,environment,state,
                          next_attempt_at,last_success_at,lease_until,created_at,updated_at)
                        values (:id,:id,'PRODUCTION',:state,:retryAt,:lastSuccess,:lease,current_timestamp,current_timestamp)
                        """)
                .param("id", id)
                .param("state", state)
                .param("retryAt", Timestamp.from(retryAt))
                .param("lastSuccess", lastSuccess == null ? null : Timestamp.from(lastSuccess))
                .param("lease", lease == null ? null : Timestamp.from(lease))
                .update();
    }

    private void store(long id, boolean access, Instant end, Instant verified) {
        jdbc.sql("""
                        insert into store_subscriptions(store_subscription_id,user_id,environment,gives_access,
                          access_end,verified_access_until,created_at,updated_at)
                        values (:id,:id,'PRODUCTION',:access,:end,:verified,current_timestamp,current_timestamp)
                        """)
                .param("id", id)
                .param("access", access)
                .param("end", end == null ? null : Timestamp.from(end))
                .param("verified", verified == null ? null : Timestamp.from(verified))
                .update();
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan(basePackageClasses = {User.class, SubscriptionSyncTarget.class})
    @EnableJpaRepositories(basePackageClasses = SubscriptionReconciliationTargetRepository.class)
    static class PersistenceConfiguration {}
}
