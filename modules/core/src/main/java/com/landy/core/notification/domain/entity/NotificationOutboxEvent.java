package com.landy.core.notification.domain.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.notification.domain.type.NotificationDeliveryStatus;

@Entity
@Table(name = "notification_outbox")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationOutboxEvent extends BaseEntity {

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
    private NotificationDeliveryStatus status;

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

    @Builder
    private NotificationOutboxEvent(
            final Long notificationId,
            final Long userId,
            final Long fcmTokenId,
            final String tokenValue,
            final String payloadJson) {
        this.notificationId = notificationId;
        this.userId = userId;
        this.fcmTokenId = fcmTokenId;
        this.tokenValue = tokenValue;
        this.payloadJson = payloadJson;
        this.status = NotificationDeliveryStatus.PENDING;
        this.attempts = 0;
        this.lastAttemptedAt = null;
        this.sentAt = null;
        this.lastErrorCode = null;
        this.lastErrorMessage = null;
    }

    /**
     * 발송 트랜잭션(claim)에서 선점 표시. 발송 완료 전 크래시로 방치되면
     * lastAttemptedAt 기준 재시도 조회에 다시 잡혀 회수된다.
     */
    public void markSending(LocalDateTime now) {
        this.status = NotificationDeliveryStatus.SENDING;
        this.lastAttemptedAt = now;
    }

    public void markSent(LocalDateTime now) {
        this.status = NotificationDeliveryStatus.SENT;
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
        this.status = NotificationDeliveryStatus.FAILED;
        this.attempts++;
        this.lastAttemptedAt = now;
        this.lastErrorCode = errorCode;
        this.lastErrorMessage = errorMessage;
    }

    public void markSkipped(LocalDateTime now, String reason) {
        this.status = NotificationDeliveryStatus.SKIPPED;
        this.lastAttemptedAt = now;
        this.lastErrorCode = null;
        this.lastErrorMessage = reason;
    }

    public void markSkippedAfterAttempt(LocalDateTime now, String errorCode, String errorMessage) {
        this.status = NotificationDeliveryStatus.SKIPPED;
        this.attempts++;
        this.lastAttemptedAt = now;
        this.lastErrorCode = errorCode;
        this.lastErrorMessage = errorMessage;
    }
}
