package com.landy.admin.domain.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.global.entity.AdminBaseEntity;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 관리자가 적재·선점·결과 기록·재처리하는 notification_outbox 행이다.
 *
 * <p>사용자 경로와 배치의 발송기도 같은 행을 같은 상태 기계로 선점한다. 그래서 상태 전이(선점 표시, 성공·실패·건너뜀 기록과
 * 시도 횟수)와 적재 초기값은 사용자 경로와 같아야 한다. 하나라도 다르면 다른 발송기가 관리자 행을 다시 집거나 놓친다.
 *
 * <p>바뀐 컬럼만 쓰도록 {@link DynamicUpdate}로 갱신한다. 발송 단계의 전이는 행을 비관적 잠금으로 잡은 뒤에만 하므로 전체
 * 컬럼을 쓰는 사용자 경로와 결과가 같다. 재처리(requeue)는 잠금 없이 읽으므로 발송 Job이 같은 행을 막 선점한 순간 겹치면 한 번
 * 더 발송될 수 있다. 운영자가 실패 행을 골라 누르는 흐름에서는 재현되지 않고 결과도 중복 푸시 한 건이라 감수한다.
 *
 * <p>같은 테이블을 매핑하는 두 엔티티가 테스트 H2 스키마(create-drop)를 함께 만들므로 공통 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminNotificationOutbox")
@Table(name = "notification_outbox")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminNotificationOutbox extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "notification_outbox_event_id")
    private Long notificationOutboxEventId;

    @Column(name = "notification_id", nullable = false)
    private Long notificationId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "fcm_token_id", nullable = false)
    private Long fcmTokenId;

    @Column(name = "token_value", nullable = false, length = 512)
    private String tokenValue;

    @Column(name = "payload_json", columnDefinition = "TEXT")
    private String payloadJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private AdminNotificationDeliveryStatus status;

    @Column(name = "attempts", nullable = false)
    private Integer attempts;

    @Column(name = "last_attempted_at")
    private LocalDateTime lastAttemptedAt;

    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    @Column(name = "last_error_code", length = 100)
    private String lastErrorCode;

    @Column(name = "last_error_message", length = 500)
    private String lastErrorMessage;

    private AdminNotificationOutbox(
            Long notificationId, Long userId, Long fcmTokenId, String tokenValue, String payloadJson) {
        this.notificationId = notificationId;
        this.userId = userId;
        this.fcmTokenId = fcmTokenId;
        this.tokenValue = tokenValue;
        this.payloadJson = payloadJson;
        this.status = AdminNotificationDeliveryStatus.PENDING;
        this.attempts = 0;
        this.lastAttemptedAt = null;
        this.sentAt = null;
        this.lastErrorCode = null;
        this.lastErrorMessage = null;
    }

    /**
     * 기기 하나로 보낼 발송 예약이다. 시도 기록이 없는 대기 상태라 어느 발송기든 다음 선점에서 집는다. 토큰 값은 적재 시점의
     * 값을 스냅샷해 발송 직전에 같은 사용자·값의 활성 등록인지 다시 확인하는 데 쓴다. {@code payloadJson}이 없으면 알림의
     * 제목·본문으로 보낸다.
     */
    public static AdminNotificationOutbox pending(
            Long notificationId, Long userId, Long fcmTokenId, String tokenValue, String payloadJson) {
        return new AdminNotificationOutbox(notificationId, userId, fcmTokenId, tokenValue, payloadJson);
    }

    /**
     * 선점 트랜잭션에서 발송 중으로 표시한다. 시도 횟수는 올리지 않는다. 발송 완료 전 크래시로 방치되면 lastAttemptedAt 기준
     * 재시도 조회에 다시 잡혀 회수된다.
     */
    public void markSending(LocalDateTime now) {
        this.status = AdminNotificationDeliveryStatus.SENDING;
        this.lastAttemptedAt = now;
    }

    public void markSent(LocalDateTime now) {
        this.status = AdminNotificationDeliveryStatus.SENT;
        this.attempts++;
        this.lastAttemptedAt = now;
        this.sentAt = now;
        this.lastErrorCode = null;
        this.lastErrorMessage = null;
    }

    public void markFailed(LocalDateTime now, String errorMessage) {
        markFailed(now, null, errorMessage);
    }

    public void markFailed(LocalDateTime now, String errorCode, String errorMessage) {
        this.status = AdminNotificationDeliveryStatus.FAILED;
        this.attempts++;
        this.lastAttemptedAt = now;
        this.lastErrorCode = errorCode;
        this.lastErrorMessage = errorMessage;
    }

    /** 보낼 대상이 아니어서 시도 없이 끝낸다. 시도 횟수는 그대로 두고 사유만 남긴다. */
    public void markSkipped(LocalDateTime now, String reason) {
        this.status = AdminNotificationDeliveryStatus.SKIPPED;
        this.lastAttemptedAt = now;
        this.lastErrorCode = null;
        this.lastErrorMessage = reason;
    }

    /** 보냈지만 다시 보내도 성공할 수 없는 실패로 끝낸다. 시도 횟수와 공급자 오류를 남긴다. */
    public void markSkippedAfterAttempt(LocalDateTime now, String errorCode, String errorMessage) {
        this.status = AdminNotificationDeliveryStatus.SKIPPED;
        this.attempts++;
        this.lastAttemptedAt = now;
        this.lastErrorCode = errorCode;
        this.lastErrorMessage = errorMessage;
    }

    /**
     * 실패·건너뜀으로 끝난 발송을 처음 적재된 상태로 되돌린다. attempts=0·lastAttemptedAt=null이어야 발송 대상 조회와
     * 대기 부분 인덱스에 다시 잡힌다. 성공·대기·발송 중인 행은 이중 발송을 막기 위해 거절한다.
     */
    public void requeue() {
        if (this.status != AdminNotificationDeliveryStatus.FAILED
                && this.status != AdminNotificationDeliveryStatus.SKIPPED) {
            throw AdminException.of(AdminErrorCode.OUTBOX_NOT_REQUEUEABLE);
        }
        this.status = AdminNotificationDeliveryStatus.PENDING;
        this.attempts = 0;
        this.lastAttemptedAt = null;
        this.lastErrorCode = null;
        this.lastErrorMessage = null;
    }
}
