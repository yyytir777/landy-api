package com.landy.admin.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;

import com.landy.admin.domain.entity.AdminAlimtalk;
import com.landy.admin.domain.entity.AdminAlimtalkOutbox;
import com.landy.admin.domain.type.AdminAlimtalkRecipientType;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;

/**
 * 알림톡 발송 한 건의 이력이다.
 *
 * <p>수신자 이름·전화번호는 이력에 저장하지 않는다. 선택 표시정보는 현재 활성 연결 정보를 별도로 조회한 값이다. 실제 발송 건은 {@code messageId}로 공급자
 * 콘솔에서 찾는다.
 */
public record AdminAlimtalkSummary(
        Long alimtalkId,
        Long userId,
        AdminAlimtalkRecipientType recipientType,
        Long recipientId,
        AdminAlimtalkType type,
        AdminAlimtalkTrigger triggerSource,
        AdminAlimtalkStatus status,
        String billingMonth,
        LocalDate targetDate,
        Long amount,
        String messageId,
        String providerCode,
        LocalDateTime requestedAt,
        LocalDateTime updatedAt,
        String userEmail,
        String userPhone,
        String tenantName,
        String tenantPhone,
        String propertyName,
        String roomNumber,
        String recipientEmail,
        String recipientPhone) {

    public AdminAlimtalkSummary(
            Long alimtalkId,
            Long userId,
            AdminAlimtalkRecipientType recipientType,
            Long recipientId,
            AdminAlimtalkType type,
            AdminAlimtalkTrigger triggerSource,
            AdminAlimtalkStatus status,
            String billingMonth,
            LocalDate targetDate,
            Long amount,
            String messageId,
            String providerCode,
            LocalDateTime requestedAt,
            LocalDateTime updatedAt) {
        this(
                alimtalkId,
                userId,
                recipientType,
                recipientId,
                type,
                triggerSource,
                status,
                billingMonth,
                targetDate,
                amount,
                messageId,
                providerCode,
                requestedAt,
                updatedAt,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    /** 상태·messageId는 가장 최근 시도가 소유한다. 시도가 없으면 아직 제출 전(READY)이다. */
    public static AdminAlimtalkSummary from(AdminAlimtalk alimtalk, AdminAlimtalkOutbox latestAttempt) {
        return new AdminAlimtalkSummary(
                alimtalk.getAlimtalkId(),
                alimtalk.getUserId(),
                alimtalk.getRecipientType(),
                alimtalk.getRecipientId(),
                alimtalk.getType(),
                alimtalk.getTriggerSource(),
                latestAttempt == null ? AdminAlimtalkStatus.READY : latestAttempt.getStatus(),
                YearMonth.from(alimtalk.getBillingMonth()).toString(),
                alimtalk.getTargetDate(),
                alimtalk.getAmount(),
                latestAttempt == null ? null : latestAttempt.getMessageId(),
                latestAttempt == null ? null : latestAttempt.getProviderCode(),
                alimtalk.getCreatedAt(),
                latestAttempt == null ? alimtalk.getUpdatedAt() : latestAttempt.getUpdatedAt());
    }
}
