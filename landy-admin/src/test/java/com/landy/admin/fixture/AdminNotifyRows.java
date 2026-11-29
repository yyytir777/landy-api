package com.landy.admin.fixture;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.domain.type.AdminPlatform;

/**
 * 관리자 알림·알림톡 테스트가 쓰는 행을 SQL로 직접 만든다.
 *
 * <p>FCM 토큰·알림톡 이력·발송 시도처럼 사용자 경로나 배치가 만드는 행은 관리자 매핑으로 만들 수 없다. 사용자 경로 매핑에 기대지
 * 않도록 저장 컬럼 그대로 넣는다. 테스트 H2 스키마는 엔티티로 만들므로 마이그레이션이 넣는 초기 행도 여기서 재현한다.
 */
public final class AdminNotifyRows {

    /** 마이그레이션이 넣는 납부일 알림톡 본문이다. */
    public static final String DUE_BODY = "#{세대정보}, 오늘은 #{청구항목} 납부일입니다. 납부하실 금액은 #{납부액}원입니다.";

    /** 마이그레이션이 넣는 미납 알림톡 본문이다. */
    public static final String OVERDUE_BODY = "#{세대정보}, #{청구항목} #{납부액}원이 미납 상태입니다. (#{경과일}일 경과)";

    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 9, 1, 9, 0);

    private AdminNotifyRows() {}

    /** 두 종류의 알림톡 템플릿을 모두 발송 가능한 상태로 다시 만든다. */
    public static void seedSendableTemplates(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM alimtalk_templates");
        insertTemplate(jdbc, AdminAlimtalkType.DUE, "due-template", DUE_BODY);
        insertTemplate(jdbc, AdminAlimtalkType.OVERDUE, "overdue-template", OVERDUE_BODY);
    }

    public static long insertFcmToken(JdbcTemplate jdbc, Long userId, String value, AdminPlatform platform) {
        return insert(
                jdbc,
                "fcm_token_id",
                """
                INSERT INTO fcm_tokens (user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at)
                VALUES (?, ?, ?, FALSE, ?, ?)
                """,
                userId,
                value,
                platform.name(),
                timestamp(CREATED_AT),
                timestamp(CREATED_AT));
    }

    public static long insertNotification(
            JdbcTemplate jdbc,
            Long userId,
            Long tenantId,
            AdminNotificationType type,
            String title,
            String content,
            LocalDate targetDate) {
        return insert(
                jdbc,
                "notification_id",
                """
                INSERT INTO notifications (user_id, tenant_id, title, content, type, target_date, sent_at, is_read,
                    created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, FALSE, ?, ?)
                """,
                userId,
                tenantId,
                title,
                content,
                type.name(),
                targetDate,
                timestamp(CREATED_AT),
                timestamp(CREATED_AT),
                timestamp(CREATED_AT));
    }

    /** 시도 기록이 없는 대기 상태의 발송 예약이다. */
    public static long insertPendingOutbox(
            JdbcTemplate jdbc, Long notificationId, Long userId, Long fcmTokenId, String tokenValue) {
        return insert(
                jdbc,
                "notification_outbox_event_id",
                """
                INSERT INTO notification_outbox (notification_id, user_id, fcm_token_id, token_value, status, attempts,
                    created_at, updated_at)
                VALUES (?, ?, ?, ?, 'PENDING', 0, ?, ?)
                """,
                notificationId,
                userId,
                fcmTokenId,
                tokenValue,
                timestamp(CREATED_AT),
                timestamp(CREATED_AT));
    }

    public static long insertAlimtalk(
            JdbcTemplate jdbc,
            Long userId,
            Long tenantId,
            AdminAlimtalkType type,
            AdminAlimtalkTrigger triggerSource,
            LocalDate billingMonth,
            LocalDate targetDate,
            long amount) {
        return insert(
                jdbc,
                "alimtalk_id",
                """
                INSERT INTO alimtalks (user_id, recipient_type, recipient_id, type, trigger_source, billing_month,
                    target_date, amount, created_at, updated_at)
                VALUES (?, 'TENANT', ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                userId,
                tenantId,
                type.name(),
                triggerSource.name(),
                billingMonth,
                targetDate,
                amount,
                timestamp(CREATED_AT),
                timestamp(CREATED_AT));
    }

    /** 발송 시도 한 건이다. PENDING은 제출했지만 결과를 받지 못한 상태라 제출 시각을 남긴다. */
    public static long insertAlimtalkAttempt(JdbcTemplate jdbc, Long alimtalkId, AdminAlimtalkStatus status) {
        LocalDateTime submittedAt = status == AdminAlimtalkStatus.READY ? null : CREATED_AT.plusMinutes(20);
        return insert(
                jdbc,
                "alimtalk_outbox_event_id",
                """
                INSERT INTO alimtalk_outbox (alimtalk_id, status, submitted_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?)
                """,
                alimtalkId,
                status.name(),
                submittedAt == null ? null : timestamp(submittedAt),
                timestamp(CREATED_AT),
                timestamp(CREATED_AT));
    }

    private static void insertTemplate(JdbcTemplate jdbc, AdminAlimtalkType type, String templateId, String body) {
        jdbc.update(
                """
                INSERT INTO alimtalk_templates (type, pf_id, template_id, body, enabled, created_at, updated_at, provider_snapshot, synced_at)
                VALUES (?, 'pf-test', ?, ?, TRUE, ?, ?, ?, ?)
                """,
                type.name(),
                templateId,
                body,
                timestamp(CREATED_AT),
                timestamp(CREATED_AT),
                AdminAlimtalkTemplateFixture.snapshotJson("pf-test", templateId, body),
                timestamp(CREATED_AT));
    }

    private static long insert(JdbcTemplate jdbc, String idColumn, String sql, Object... values) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    PreparedStatement statement = connection.prepareStatement(sql, new String[] {idColumn});
                    for (int index = 0; index < values.length; index++) {
                        statement.setObject(index + 1, values[index]);
                    }
                    return statement;
                },
                keyHolder);
        return Objects.requireNonNull(keyHolder.getKey()).longValue();
    }

    private static Timestamp timestamp(LocalDateTime value) {
        return Timestamp.valueOf(value);
    }
}
