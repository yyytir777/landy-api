package com.landy.admin.global.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.landy.admin.domain.entity.AdminAppReleasePolicy;
import com.landy.admin.global.config.AdminClockConfig;

/**
 * Hibernate가 Spring 빈 컨테이너로 만든 감사 리스너가 기본 후보가 아닌 관리자 Clock을 주입받아, 저장과 {@code @DynamicUpdate}
 * 변경 SQL에 그 시각을 넣는지 실제 JPA로 확인한다. 기반 엔티티 상속과 일부 컬럼 매핑(직접 구현) 두 경로를 모두 본다.
 *
 * <p>일부 컬럼 매핑은 이 테스트에서만 XML로 등록하는 {@link AdminPartialAuditProbe}로 재현한다. 애너테이션 엔티티로 두면 같은
 * 테스트 classpath를 스캔하는 다른 관리자 컨텍스트의 스키마 검증에 끼어든다.
 */
@SpringBootTest(
        classes = AdminAuditingEntityListenerJpaTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            // 같은 JVM의 다른 컨텍스트가 쓰는 H2 DB와 create-drop 스키마를 공유하지 않는다.
            "spring.datasource.url=jdbc:h2:mem:admin-auditing-listener;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                    + "DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE",
            "spring.jpa.mapping-resources=admin-partial-audit-probe-orm.xml"
        })
class AdminAuditingEntityListenerJpaTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 10, 1, 9, 0);
    private static final LocalDateTime UPDATED = CREATED.plusHours(2);

    @Autowired
    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private SettableClock clock;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void dynamicUpdateOfBaseEntityWritesAdminClockTimeAndKeepsCreatedAt() {
        jdbc.update("""
                insert into app_release_policies
                    (platform, channel, latest_build_number, latest_version, min_supported_build_number, store_url,
                     force_update_title, force_update_message, soft_update_title, soft_update_message,
                     created_at, updated_at)
                values ('ANDROID', 'PRODUCTION', 1, '1.0.0', 1, 'https://store', 'f', 'f', 's', 's', ?, ?)
                """, CREATED, CREATED);
        Long policyId = jdbc.queryForObject("select max(app_release_policy_id) from app_release_policies", Long.class);
        clock.set(UPDATED);

        transaction.executeWithoutResult(status -> entityManager
                .find(AdminAppReleasePolicy.class, policyId)
                .changeReleaseInfo(2, "1.1.0", 1, "https://store", "f", "f", "s", "s"));

        assertThat(auditColumns("app_release_policies", "app_release_policy_id", policyId))
                .containsEntry("created_at", Timestamp.valueOf(CREATED))
                .containsEntry("updated_at", Timestamp.valueOf(UPDATED));
    }

    @Test
    void partialMappingReceivesPersistAndUpdateTimesFromAdminClock() {
        clock.set(CREATED);
        Long probeId = transaction.execute(status -> {
            AdminPartialAuditProbe probe = new AdminPartialAuditProbe("저장");
            entityManager.persist(probe);
            return probe.getId();
        });
        assertThat(auditColumns("admin_partial_audit_probe", "probe_id", probeId))
                .containsEntry("created_at", Timestamp.valueOf(CREATED))
                .containsEntry("updated_at", Timestamp.valueOf(CREATED));
        clock.set(UPDATED);

        transaction.executeWithoutResult(status ->
                entityManager.find(AdminPartialAuditProbe.class, probeId).rename("변경"));

        assertThat(auditColumns("admin_partial_audit_probe", "probe_id", probeId))
                .containsEntry("created_at", Timestamp.valueOf(CREATED))
                .containsEntry("updated_at", Timestamp.valueOf(UPDATED));
    }

    private Map<String, Object> auditColumns(String table, String idColumn, Long id) {
        return jdbc.queryForMap("select created_at, updated_at from " + table + " where " + idColumn + " = ?", id);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = AdminAppReleasePolicy.class)
    static class App {

        @Bean(name = AdminClockConfig.ADMIN_CLOCK, defaultCandidate = false)
        SettableClock adminClock() {
            return new SettableClock();
        }
    }

    /** 저장과 변경 사이에 관리자 시각을 바꿔 두 감사 시각을 구분한다. */
    static final class SettableClock extends Clock {

        private volatile Instant instant = CREATED.atZone(SEOUL).toInstant();

        void set(LocalDateTime time) {
            instant = time.atZone(SEOUL).toInstant();
        }

        @Override
        public ZoneId getZone() {
            return SEOUL;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
