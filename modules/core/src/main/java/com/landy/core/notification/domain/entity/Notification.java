package com.landy.core.notification.domain.entity;

import java.time.LocalDate;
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
import com.landy.core.notification.domain.type.NotificationType;

@Entity
@Table(name = "notifications")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification extends BaseEntity {

    /**
     * 계약 만료 알림은 종료일 이만큼 전에 만들고 그날에만 유효하다. 생성 판단(일일 Job)과 outbox 발송 유효일 판정이
     * 같은 값을 써야 "3개월 남았어요" 알림이 생성일 당일에 버려지지 않는다.
     */
    public static final int CONTRACT_EXPIRY_REMINDER_MONTHS = 3;

    /** targetDate에는 계약 시작일을 저장하고, 그 3일 전을 유효 발송일로 사용한다. */
    public static final int CONTRACT_START_REMINDER_DAYS = 3;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "notification_id")
    private Long notificationId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "content", nullable = false)
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false)
    private NotificationType type;

    @Column(name = "target_date", nullable = false)
    private LocalDate targetDate;

    @Column(name = "days_after_due_date")
    private Integer daysAfterDueDate;

    @Column(name = "sent_at", nullable = false)
    private LocalDateTime sentAt;

    @Column(name = "is_read", nullable = false)
    private Boolean isRead;

    @Builder
    private Notification(
            final Long userId,
            final Long tenantId,
            final String title,
            final String content,
            final NotificationType type,
            final LocalDate targetDate,
            final Integer daysAfterDueDate,
            final LocalDateTime sentAt) {
        this.userId = userId;
        this.tenantId = tenantId;
        this.title = title;
        this.content = content;
        this.type = type;
        this.targetDate = targetDate;
        this.daysAfterDueDate = daysAfterDueDate;
        this.sentAt = sentAt;
        this.isRead = false; // 항상 false로 생성
    }

    public void markRead() {
        this.isRead = true;
    }

    /** 롤링 배포 중 구버전이 저장한 NULL 예약 알림은 기존 DUE/OVERDUE 주기로 해석한다. */
    public Integer getEffectiveDaysAfterDueDate() {
        if (daysAfterDueDate != null) {
            return daysAfterDueDate;
        }
        return switch (type) {
            case DUE -> 0;
            case OVERDUE -> 1;
            case CONTRACT_EXPIRING, CONTRACT_STARTING, CUSTOM, PAYMENT_RECORDED, CONTRACT_REGISTERED, CONTRACT_FAILED ->
                null;
        };
    }
}
