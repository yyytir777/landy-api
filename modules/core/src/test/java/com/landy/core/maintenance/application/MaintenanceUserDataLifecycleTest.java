package com.landy.core.maintenance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.landy.core.fixture.UserFixture;
import com.landy.core.global.account.UserDataLifecycle;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.user.implementation.AccountDeletionCoordinator;
import com.landy.core.user.implementation.UserWriter;

@SpringBootTest(
        classes = MaintenanceUserDataLifecycleTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        // 이 컨텍스트의 create-drop이 다른 테스트에서 재사용하는 테이블을 삭제하지 않게 격리한다.
        properties = {
            "spring.datasource.url=jdbc:h2:mem:maintenance-user-data-lifecycle;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.flyway.enabled=false"
        })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MaintenanceUserDataLifecycleTest {

    static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 15, 0);
    static final LocalDateTime EARLIER = NOW.minusDays(1);

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AccountDeletionCoordinator coordinator;

    @Autowired
    PlatformTransactionManager transactionManager;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM maintenance_quote_corrections");
        jdbc.update("DELETE FROM maintenance_request_photos");
        jdbc.update("DELETE FROM maintenance_quotes");
        jdbc.update("DELETE FROM maintenance_requests");
        jdbc.update("DELETE FROM maintenance_vendors");
        jdbc.update(
                "INSERT INTO maintenance_vendors(vendor_id,name,categories,status,created_at,updated_at) VALUES(1,'공유 업체','[\"CLEANING\"]','ACTIVE',?,?)",
                EARLIER,
                EARLIER);
        for (long id : new long[] {1, 2, 3}) {
            jdbc.update(
                    "INSERT INTO maintenance_requests(request_id,user_id,address_snapshot,draft_vendor_ids,status,created_at,updated_at,deleted_at) VALUES(?,?,'주소 스냅샷','[]','DRAFT',?,?,?)",
                    id,
                    id == 2 ? 20 : 10,
                    EARLIER,
                    EARLIER,
                    id == 3 ? EARLIER : null);
            jdbc.update(
                    "INSERT INTO maintenance_quotes(quote_id,request_id,vendor_id,vendor_name_snapshot,status,available_dates,created_at,updated_at) VALUES(?,?,1,'공유 업체','PENDING_DISPATCH','[]',?,?)",
                    id,
                    id,
                    EARLIER,
                    EARLIER);
        }
        for (long id : new long[] {1, 2}) {
            jdbc.update(
                    "INSERT INTO maintenance_quote_corrections(correction_id,request_id,quote_id,revision,created_at,updated_at) VALUES(?,?,?,1,?,?)",
                    id,
                    id,
                    id,
                    EARLIER,
                    EARLIER);
        }
        photo(1, 1, 10, "READY", null, EARLIER);
        photo(2, 1, 10, "UPLOADING", null, null);
        photo(3, 3, 10, "PURGE_PENDING", EARLIER, null);
        photo(4, 3, 10, "PURGED", EARLIER, EARLIER);
        photo(5, 2, 20, "READY", null, EARLIER);
    }

    @Test
    void deletingOwnerHidesRequestsQuotesAndRetainsSafeRetryablePhotoPurge() {
        var user = UserFixture.builder().userId(10L).build();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> coordinator.delete(user));
        assertThat(user.isDeleted()).isTrue();
        assertThat(activeCount("maintenance_requests", "user_id=10")).isZero();
        assertThat(activeCount("maintenance_quotes", "request_id IN(1,3)")).isZero();
        assertThat(activeCount("maintenance_quote_corrections", "request_id=1")).isZero();
        assertThat(activeCount("maintenance_quote_corrections", "request_id=2")).isEqualTo(1);
        assertThat(activeCount("maintenance_request_photos", "user_id=10")).isZero();
        assertThat(jdbc.queryForList(
                        "SELECT status FROM maintenance_request_photos WHERE user_id=10 ORDER BY photo_id",
                        String.class))
                .containsExactly("PURGE_PENDING", "PURGE_PENDING", "PURGE_PENDING", "PURGED");
        assertThat(jdbc.queryForObject(
                        "SELECT upload_settled_at FROM maintenance_request_photos WHERE photo_id=2",
                        LocalDateTime.class))
                .isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT upload_settled_at FROM maintenance_request_photos WHERE photo_id=1",
                        LocalDateTime.class))
                .isEqualTo(EARLIER);
        assertThat(jdbc.queryForObject(
                        "SELECT deleted_at FROM maintenance_request_photos WHERE photo_id=3", LocalDateTime.class))
                .isEqualTo(EARLIER);
        assertThat(jdbc.queryForObject(
                        "SELECT deleted_at FROM maintenance_requests WHERE request_id=3", LocalDateTime.class))
                .isEqualTo(EARLIER);
        assertThat(jdbc.queryForObject(
                        "SELECT deleted_at FROM maintenance_requests WHERE request_id=1", LocalDateTime.class))
                .isEqualTo(NOW);
        assertThat(jdbc.queryForObject(
                        "SELECT address_snapshot FROM maintenance_requests WHERE request_id=1", String.class))
                .isEqualTo("주소 스냅샷");
        assertThat(activeCount("maintenance_requests", "user_id=20")).isEqualTo(1);
        assertThat(activeCount("maintenance_quotes", "request_id=2")).isEqualTo(1);
        assertThat(activeCount("maintenance_request_photos", "user_id=20")).isEqualTo(1);
        assertThat(activeCount("maintenance_vendors", "vendor_id=1")).isEqualTo(1);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> coordinator.delete(user));
        assertThat(jdbc.queryForObject("SELECT status FROM maintenance_request_photos WHERE photo_id=4", String.class))
                .isEqualTo("PURGED");
    }

    @Test
    void enclosingFailureRollsBackEveryMaintenanceChange() {
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    coordinator.delete(UserFixture.builder().userId(10L).build());
                    assertThat(activeCount("maintenance_requests", "request_id=1"))
                            .isZero();
                    throw new IllegalStateException("abort account transaction");
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(activeCount("maintenance_requests", "request_id=1")).isEqualTo(1);
        assertThat(activeCount("maintenance_quotes", "request_id IN(1,3)")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM maintenance_request_photos WHERE photo_id=1", String.class))
                .isEqualTo("READY");
    }

    @Test
    void coordinatorRequiresCallerTransaction() {
        assertThatThrownBy(() ->
                        coordinator.delete(UserFixture.builder().userId(10L).build()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(activeCount("maintenance_requests", "request_id=1")).isEqualTo(1);
    }

    private long activeCount(String table, String predicate) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE deleted_at IS NULL AND " + predicate, Long.class);
    }

    private void photo(
            long id, long requestId, long userId, String status, LocalDateTime deletedAt, LocalDateTime settledAt) {
        jdbc.update(
                "INSERT INTO maintenance_request_photos(photo_id,request_id,user_id,storage_key,content_type,size_bytes,status,upload_settled_at,created_at,updated_at,deleted_at) VALUES(?,?,?,?,'image/png',8,?,?,?,?,?)",
                id,
                requestId,
                userId,
                "test/" + UUID.randomUUID(),
                status,
                settledAt,
                EARLIER,
                EARLIER,
                deletedAt);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = MaintenanceRequest.class)
    @ComponentScan(
            basePackages = "com.landy.core.maintenance.implementation",
            useDefaultFilters = false,
            includeFilters =
                    @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = UserDataLifecycle.class))
    static class TestApplication {

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-09-17T06:00:00Z"), ZoneId.of("Asia/Seoul"));
        }

        @Bean
        AccountDeletionCoordinator coordinator(ObjectProvider<UserDataLifecycle> lifecycles, Clock clock) {
            return new AccountDeletionCoordinator(lifecycles.orderedStream().toList(), new UserWriter(clock));
        }
    }
}
