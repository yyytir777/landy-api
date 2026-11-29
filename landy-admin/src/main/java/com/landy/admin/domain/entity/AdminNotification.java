package com.landy.admin.domain.entity;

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
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 관리자가 적재하고 발송하는 notifications 행이다. 사용자 앱의 수신함이 같은 행을 core 매핑으로 읽는다.
 *
 * <p>관리자는 운영자 CUSTOM 알림과 계약서 결과 알림을 만들고, 발송할 때 유효 발송일을 판정하려고 다시 읽기만 한다. 읽음 표시와
 * 삭제는 사용자 경로가 소유하므로 변경 메서드를 두지 않는다. 사용자 앱이 같은 값으로 읽어야 하므로 행을 만드는 규칙(읽지 않음,
 * DUE·OVERDUE가 아닌 유형의 {@code days_after_due_date}는 비움)은 사용자 경로와 같게 둔다.
 *
 * <p>같은 테이블을 매핑하는 두 엔티티가 테스트 H2 스키마(create-drop)를 함께 만들므로 공통 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminNotification")
@Table(name = "notifications")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminNotification extends AdminBaseEntity {

    /**
     * 계약 만료 알림은 종료일 이만큼 전에 만들고 그날에만 유효하다. 사용자 경로의 생성 판단과 발송 유효일 판정이 같은 값을
     * 쓰므로 관리자 발송도 같은 값으로 판정해야 "3개월 남았어요" 알림을 생성일 당일에 버리지 않는다.
     */
    public static final int CONTRACT_EXPIRY_REMINDER_MONTHS = 3;

    /** 사용자 경로와 같이 targetDate에는 계약 시작일을 저장하고, 그 3일 전을 유효 발송일로 사용한다. */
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
    private AdminNotificationType type;

    @Column(name = "target_date", nullable = false)
    private LocalDate targetDate;

    @Column(name = "days_after_due_date")
    private Integer daysAfterDueDate;

    @Column(name = "sent_at", nullable = false)
    private LocalDateTime sentAt;

    @Column(name = "is_read", nullable = false)
    private Boolean isRead;

    private AdminNotification(
            Long userId, Long tenantId, String title, String content, AdminNotificationType type, LocalDateTime now) {
        this.userId = userId;
        this.tenantId = tenantId;
        this.title = title;
        this.content = content;
        this.type = type;
        this.targetDate = now.toLocalDate();
        this.daysAfterDueDate = null;
        this.sentAt = now;
        this.isRead = false;
    }

    /** 운영자가 보내는 CUSTOM 알림이다. 임차인과 무관하며 기록 시각의 날짜를 대상일로 둔다. */
    public static AdminNotification custom(Long userId, String title, String content, LocalDateTime now) {
        return new AdminNotification(userId, null, title, content, AdminNotificationType.CUSTOM, now);
    }

    /** 계약서 처리 결과 알림이다. 등록된 임차인이 한 명일 때만 그 임차인을 가리키며 결과 확정 시각의 날짜를 대상일로 둔다. */
    public static AdminNotification contractResult(
            Long userId, Long tenantId, AdminNotificationType type, String title, String content, LocalDateTime now) {
        return new AdminNotification(userId, tenantId, title, content, type, now);
    }

    /** 롤링 배포 중 구버전이 저장한 NULL 예약 알림은 기존 DUE/OVERDUE 주기로 해석한다. 사용자 경로와 같은 해석이다. */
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
