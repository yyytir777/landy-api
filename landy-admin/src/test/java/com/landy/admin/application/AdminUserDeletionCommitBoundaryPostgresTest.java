package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminApplication;
import com.landy.admin.domain.event.AdminFcmTokenDeactivatedEvent;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.implementation.AdminSilentWakeupSubscriptions;
import com.landy.admin.implementation.AdminSmsUserDataEraser;

/**
 * 관리자 대행 탈퇴가 발행한 silent wakeup 구독 해제 이벤트가 탈퇴가 커밋된 뒤에만 커밋 후 리스너에 닿는지 실제 트랜잭션으로 확인한다.
 *
 * <p>구독 해제 리스너는 커밋 후에만 실행되고 트랜잭션 밖에서 발행한 이벤트는 버린다. 테스트 트랜잭션으로 감싸면 커밋이 일어나지 않아
 * 전달 여부를 판별할 수 없으므로, 이 테스트만 트랜잭션 없이 실행하고 커밋된 행을 직접 지운다. 리스너는 같은 값의 활성 토큰이 남아
 * 있으면 해제를 건너뛰므로, 전달 시점에 토큰 행이 이미 지워졌는지도 함께 본다.
 *
 * <p>탈퇴는 관리자가 매핑하지 않은 사용자 소유 테이블·컬럼까지 정리하므로 운영과 같은 Flyway 스키마에서 실행한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = AdminApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import({AdminFirebaseTestConfiguration.class, AdminUserDeletionCommitBoundaryPostgresTest.DeactivationRecorder.class})
class AdminUserDeletionCommitBoundaryPostgresTest {

    static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    private static final LocalDateTime SEEDED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

    @Autowired
    private AdminUserService adminUserService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DeactivationRecorder recorder;

    @MockitoSpyBean
    private AdminSmsUserDataEraser smsUserDataEraser;

    @MockitoBean
    private AdminSilentWakeupSubscriptions silentWakeupSubscriptions;

    private Long adminId;
    private Long userId;
    private String androidToken;
    private String deletedAndroidToken;
    private String iosToken;

    @BeforeEach
    void seedUserWithDeviceTokens() {
        adminId = insertUser();
        userId = insertUser();
        androidToken = UUID.randomUUID().toString();
        deletedAndroidToken = UUID.randomUUID().toString();
        iosToken = UUID.randomUUID().toString();
        insertFcmToken(userId, androidToken, "ANDROID", null);
        // 사용자 탈퇴는 이미 삭제 표시된 토큰 행도 구독 해제 대상으로 읽는다.
        insertFcmToken(userId, deletedAndroidToken, "ANDROID", SEEDED_AT);
        insertFcmToken(userId, iosToken, "IOS", null);
        recorder.clear();
    }

    @AfterEach
    void deleteCommittedRows() {
        jdbcTemplate.update("DELETE FROM fcm_tokens WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM users WHERE user_id IN (?, ?)", adminId, userId);
    }

    @Test
    void 탈퇴가_커밋되면_토큰마다_구독_해제_이벤트가_토큰_행이_지워진_뒤_전달된다() {
        adminUserService.deleteUser(adminId, userId);

        // 플랫폼 판정은 받는 쪽이 하므로 iOS 토큰도 그대로 전달한다.
        assertThat(recorder.deliveries())
                .containsExactlyInAnyOrder(
                        new Delivery(new AdminFcmTokenDeactivatedEvent(androidToken, AdminPlatform.ANDROID), 0),
                        new Delivery(new AdminFcmTokenDeactivatedEvent(deletedAndroidToken, AdminPlatform.ANDROID), 0),
                        new Delivery(new AdminFcmTokenDeactivatedEvent(iosToken, AdminPlatform.IOS), 0));
        assertThat(tokenRows()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at FROM users WHERE user_id = ?", LocalDateTime.class, userId))
                .isNotNull();
    }

    @Test
    void 탈퇴가_커밋되면_Android_토큰의_silent_wakeup_구독을_해제한다() {
        adminUserService.deleteUser(adminId, userId);

        // 구독 해제 리스너는 커밋 후 비동기로 실행된다.
        verify(silentWakeupSubscriptions, timeout(5_000)).unsubscribe(androidToken);
        verify(silentWakeupSubscriptions, timeout(5_000)).unsubscribe(deletedAndroidToken);
        verify(silentWakeupSubscriptions, never()).unsubscribe(iosToken);
    }

    @Test
    void 탈퇴가_롤백되면_구독_해제_이벤트를_전달하지_않고_토큰을_남긴다() {
        // 알림 정리가 이벤트를 발행한 뒤의 단계가 실패하게 한다.
        doThrow(new IllegalStateException("문자 정리 실패")).when(smsUserDataEraser).eraseForUser(userId);

        assertThatThrownBy(() -> adminUserService.deleteUser(adminId, userId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("문자 정리 실패");

        assertThat(recorder.deliveries()).isEmpty();
        verifyNoInteractions(silentWakeupSubscriptions);
        assertThat(tokenRows()).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at FROM users WHERE user_id = ?", LocalDateTime.class, userId))
                .isNull();
    }

    private Long insertUser() {
        String email = UUID.randomUUID() + "@example.com";
        jdbcTemplate.update("""
                INSERT INTO users (provider, email, user_status, notify_due, alimtalk_enabled, notify_overdue,
                                   notify_contract_expiry, created_at, updated_at)
                VALUES ('KAKAO', ?, 'VERIFIED', TRUE, TRUE, TRUE, TRUE, ?, ?)
                """, email, SEEDED_AT, SEEDED_AT);
        return jdbcTemplate.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, email);
    }

    private void insertFcmToken(Long userId, String value, String platform, LocalDateTime deletedAt) {
        jdbcTemplate.update("""
                INSERT INTO fcm_tokens (user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at,
                                        deleted_at)
                VALUES (?, ?, ?, TRUE, ?, ?, ?)
                """, userId, value, platform, SEEDED_AT, SEEDED_AT, deletedAt);
    }

    private Integer tokenRows() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM fcm_tokens WHERE user_id = ?", Integer.class, userId);
    }

    /** 커밋 후 리스너가 받은 이벤트와, 받은 시점에 같은 값의 활성 토큰 행 수다. */
    record Delivery(AdminFcmTokenDeactivatedEvent event, int activeTokenRows) {}

    /**
     * 구독 해제 리스너와 같은 단계(커밋 후, 트랜잭션 밖 발행은 버림)로 이벤트를 받는다. 받은 시점의 활성 토큰 행 수를 함께 남겨
     * 리스너가 재등록으로 오인해 해제를 건너뛰지 않는지 확인한다.
     */
    static class DeactivationRecorder {

        private final JdbcTemplate jdbcTemplate;
        private final List<Delivery> deliveries = new CopyOnWriteArrayList<>();

        DeactivationRecorder(JdbcTemplate jdbcTemplate) {
            this.jdbcTemplate = jdbcTemplate;
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void record(AdminFcmTokenDeactivatedEvent event) {
            Integer activeTokenRows = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM fcm_tokens WHERE value = ? AND deleted_at IS NULL",
                    Integer.class,
                    event.token());
            deliveries.add(new Delivery(event, activeTokenRows));
        }

        List<Delivery> deliveries() {
            return List.copyOf(deliveries);
        }

        void clear() {
            deliveries.clear();
        }
    }
}
