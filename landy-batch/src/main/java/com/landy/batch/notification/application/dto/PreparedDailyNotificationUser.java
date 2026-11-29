package com.landy.batch.notification.application.dto;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.landy.batch.notification.implementation.policy.BillingNotificationDecision;

/**
 * 준비 시점의 신규 알림 판단을 저장 단계에 전달한다. 엔티티와 발송 토큰은 포함하지 않는다.
 * preparationFailed는 일부 임차인 준비 오류도 포함하며, 함께 담긴 정상 판단의 저장을 막지 않는다.
 * failedTenantIds에는 실패 대상으로 명확히 확인된 임차인만 담는다.
 */
public record PreparedDailyNotificationUser(
        Long userId,
        LocalDate targetDate,
        Map<Long, List<BillingNotificationDecision>> decisionsByTenant,
        boolean preparationFailed,
        Set<Long> failedTenantIds) {

    public PreparedDailyNotificationUser {
        Map<Long, List<BillingNotificationDecision>> copied = new LinkedHashMap<>();
        decisionsByTenant.forEach((tenantId, decisions) -> copied.put(tenantId, List.copyOf(decisions)));
        decisionsByTenant = Collections.unmodifiableMap(copied);
        failedTenantIds = Set.copyOf(failedTenantIds);
    }

    public PreparedDailyNotificationUser(
            Long userId,
            LocalDate targetDate,
            Map<Long, List<BillingNotificationDecision>> decisionsByTenant,
            boolean preparationFailed) {
        this(userId, targetDate, decisionsByTenant, preparationFailed, Set.of());
    }

    public static PreparedDailyNotificationUser failed(Long userId, LocalDate targetDate) {
        return new PreparedDailyNotificationUser(userId, targetDate, Map.of(), true);
    }

    /** Batch의 실패 item 로그에 임차인 이름이 포함된 알림 본문을 노출하지 않는다. */
    @Override
    public String toString() {
        return "PreparedDailyNotificationUser[userId=" + userId + ", targetDate=" + targetDate + ", tenantCount="
                + decisionsByTenant.size() + ", preparationFailed=" + preparationFailed + ", failedTenantCount="
                + failedTenantIds.size() + "]";
    }
}
