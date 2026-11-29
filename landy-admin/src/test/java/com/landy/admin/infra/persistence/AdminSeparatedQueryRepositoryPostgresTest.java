package com.landy.admin.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.entity.AdminAppReleasePolicy;
import com.landy.admin.domain.entity.AdminMaintenanceQuoteCorrectionHistory;
import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.entity.AdminMaintenanceVendorContact;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminAppChannel;
import com.landy.admin.domain.type.AdminAppPlatform;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.fixture.AdminPostgresFlywayTestFixture;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.fixture.AdminUserRows;
import com.landy.admin.implementation.AdminReleasePolicyReader;

/**
 * 관리자 전용 projection 조회의 실제 PostgreSQL SQL과 관리자 조회 대상 엔티티 매핑의 Flyway 스키마 일치를 검증한다. 사용자 행은 사용자
 * 경로 가입이 남기는 모양으로 SQL 적재한다. 사용자 경로 매핑으로 저장한 행을 관리자가 같게 읽는지는 core 데이터 계약 검증이 맡는다.
 */
@Testcontainers(disabledWithoutDocker = true)
class AdminSeparatedQueryRepositoryPostgresTest {

    private static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 30, 9, 0);

    private static JdbcTemplate jdbc;
    private static SessionFactory factory;

    @BeforeAll
    static void migrate() {
        AdminPostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        factory = createSessionFactory();
    }

    @AfterAll
    static void closeFactory() {
        if (factory != null) factory.close();
    }

    @Test
    void ownerEmailProjectionExcludesDeletedAndUnrequestedUsersWithoutDuplicatingIds() {
        long owner = user("owner@example.com");
        long removed = user("removed@example.com");
        user("unrequested@example.com");
        markDeleted(removed);

        factory.inTransaction(session -> {
            AdminUserAccountRepository repository =
                    new JpaRepositoryFactory(session).getRepository(AdminUserAccountRepository.class);
            List<AdminUserAccountRepository.UserEmail> owners =
                    repository.findEmailsByUserIdIn(List.of(owner, removed, owner, Long.MAX_VALUE));

            assertThat(owners).hasSize(1);
            assertThat(owners.getFirst().getUserId()).isEqualTo(owner);
            assertThat(owners.getFirst().getEmail()).isEqualTo("owner@example.com");
        });
    }

    @Test
    void signupDefaultRoleIsUserAndAdminRoleChangeTouchesOnlyActiveRows() {
        long member = user("member@example.com");
        long removed = user("removed-member@example.com");
        markDeleted(removed);

        factory.inTransaction(session -> {
            AdminUserAccountRepository repository =
                    new JpaRepositoryFactory(session).getRepository(AdminUserAccountRepository.class);
            // 가입은 role을 넣지 않으므로 V3 기본값 USER가 적용된다.
            assertThat(repository.findActiveAccess(member).map(AdminUserAccountRepository.ActiveAccess::getRole))
                    .contains(UserRole.USER);
            assertThat(repository.updateRole(member, UserRole.ADMIN, NOW.plusHours(1)))
                    .isEqualTo(1);
            // 같은 역할 요청과 삭제된 사용자는 행을 바꾸지 않는다.
            assertThat(repository.updateRole(member, UserRole.ADMIN, NOW.plusHours(2)))
                    .isZero();
            assertThat(repository.updateRole(removed, UserRole.ADMIN, NOW.plusHours(1)))
                    .isZero();
        });

        factory.inTransaction(session -> {
            AdminUserAccount account = session.find(AdminUserAccount.class, member);
            assertThat(account.getRole()).isEqualTo(UserRole.ADMIN);
            assertThat(account.getUpdatedAt()).isEqualTo(NOW.plusHours(1));
            // role 변경이 사용자 경로의 알림 설정을 덮어쓰지 않는다.
            assertThat(account.getNotifyDue()).isTrue();
        });
        assertThat(jdbc.queryForObject("SELECT email FROM users WHERE user_id = ?", String.class, member))
                .isEqualTo("member@example.com");
    }

    @Test
    void releasePlatformAndChannelFiltersPrecedeDateSortAndCount() {
        jdbc.update("DELETE FROM app_release_policies");
        try {
            long late = policy("ANDROID", "DEVELOPMENT", NOW.plusHours(2));
            long early = policy("ANDROID", "PRODUCTION", NOW);
            policy("IOS", "PRODUCTION", NOW.minusHours(2));
            factory.inTransaction(session -> {
                var reader = new AdminReleasePolicyReader(
                        new JpaRepositoryFactory(session).getRepository(AdminAppReleasePolicyRepository.class));
                var page =
                        reader.findActive(AdminAppPlatform.ANDROID, null, PageRequest.of(1, 1, Sort.by("updatedAt")));
                assertThat(page.getTotalElements()).isEqualTo(2);
                assertThat(page.getContent())
                        .extracting(AdminAppReleasePolicy::getAppReleasePolicyId)
                        .containsExactly(late);
                var channel =
                        reader.findActive(null, AdminAppChannel.PRODUCTION, PageRequest.of(1, 1, Sort.by("createdAt")));
                assertThat(channel.getTotalElements()).isEqualTo(2);
                assertThat(channel.getContent())
                        .extracting(AdminAppReleasePolicy::getAppReleasePolicyId)
                        .containsExactly(early);
            });
        } finally {
            jdbc.update("DELETE FROM app_release_policies");
        }
    }

    private long policy(String platform, String channel, LocalDateTime date) {
        return jdbc.queryForObject(
                """
                INSERT INTO app_release_policies(platform, channel, latest_build_number, latest_version,
                    min_supported_build_number, store_url, force_update_title, force_update_message,
                    soft_update_title, soft_update_message, created_at, updated_at)
                VALUES (?, ?, 1, '1.0.0', 1, 'https://example.test/store', 'force', 'force body', 'soft', 'soft body', ?, ?)
                RETURNING app_release_policy_id
                """, Long.class, platform, channel, Timestamp.valueOf(date), Timestamp.valueOf(date));
    }

    /** 사용자 경로의 기본 fixture처럼 카카오로 가입하고 전화 인증 전인 사용자다. */
    private long user(String email) {
        return AdminUserRows.insertUser(jdbc, email, "KAKAO", "DRAFT", NOW);
    }

    private void markDeleted(long userId) {
        jdbc.update("UPDATE users SET deleted_at = ? WHERE user_id = ?", Timestamp.valueOf(NOW), userId);
    }

    private static SessionFactory createSessionFactory() {
        return new Configuration()
                // 같은 users·app_release_policies 테이블의 관리자 전용 매핑을 Flyway 스키마와 대조한다.
                .addAnnotatedClass(AdminUserAccount.class)
                .addAnnotatedClass(AdminAppReleasePolicy.class)
                // 같은 alimtalk_templates 테이블을 수정하는 관리자 매핑도 함께 대조한다.
                .addAnnotatedClass(AdminAlimtalkTemplate.class)
                // 같은 집수리 테이블의 관리자 운영 기록·연락처 매핑과 관리자 소유 정정 이력도 대조한다.
                .addAnnotatedClass(AdminMaintenanceQuoteCorrectionHistory.class)
                .addAnnotatedClass(AdminMaintenanceRequestOperation.class)
                .addAnnotatedClass(AdminMaintenanceQuoteOperation.class)
                .addAnnotatedClass(AdminMaintenanceVendorContact.class)
                .setProperty("hibernate.connection.url", POSTGRES.getJdbcUrl())
                .setProperty("hibernate.connection.username", POSTGRES.getUsername())
                .setProperty("hibernate.connection.password", POSTGRES.getPassword())
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .setProperty("hibernate.jpa_callbacks.enabled", "false")
                .buildSessionFactory();
    }
}
