package com.landy.batch.notification.implementation;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.batch.notification.implementation.policy.BillingNotificationContext;
import com.landy.batch.notification.implementation.policy.BillingNotificationDecision;
import com.landy.batch.notification.implementation.policy.BillingNotificationPolicy;
import com.landy.batch.notification.infra.batch.persistence.DailyNotificationHistoryRepository;
import com.landy.batch.rental.room.implementation.ActiveRoomNameReader;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.implementation.TenantDisplayLabel;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.infra.persistence.UserRepository;

/** 예약 알림의 사용자 설정·청구 입력·중복 이력을 읽어 저장할 후보를 결정한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyNotificationReader {

    private final TenantRepository tenantRepository;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final BillingNotificationPolicy billingNotificationPolicy;
    private final UserRepository userRepository;
    private final DailyNotificationHistoryRepository dailyNotificationHistoryRepository;
    private final ActiveRoomNameReader activeRoomNameReader;
    /**
     * 현재 설정·청구·납부·중복 이력을 읽어 신규 알림만 결정한다. 호실이 누락된 임차인은 제외하고
     * 예상하지 못한 계산 오류는 Batch에 전파한다. 준비 후 변경과의 엄격한 순서 보장은 하지 않는다.
     */
    public PreparedDailyNotificationUser prepareForUser(Long userId, LocalDate today) {
        User user = userRepository.findByUserIdAndDeletedAtIsNull(userId).orElse(null);
        if (user == null || !hasAnyDailyNotificationEnabled(user)) {
            return new PreparedDailyNotificationUser(userId, today, Map.of(), false);
        }
        List<Tenant> tenants = tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId).stream()
                .filter(Tenant::isNotifyEnabled)
                .toList();
        if (tenants.isEmpty()) {
            return new PreparedDailyNotificationUser(userId, today, Map.of(), false);
        }
        List<Long> roomIds = tenants.stream().map(Tenant::getRoomId).toList();
        Map<Long, String> roomNames = activeRoomNameReader.readExisting(roomIds);
        // 두 토글이 모두 꺼져 있으면 청구 계산 자체가 필요 없으므로 정책·납부 조회를 건너뛴다.
        Map<Long, BillingData> billingDataByTenant = enabled(user.getNotifyDue()) || enabled(user.getNotifyOverdue())
                ? tenantBillingDataLoader.loadAll(userId, tenants)
                : Map.of();
        DailyNotificationHistory history = loadHistory(tenants, today);
        Map<Long, List<BillingNotificationDecision>> decisionsByTenant = new LinkedHashMap<>();
        Set<Long> failedTenantIds = new HashSet<>();
        int eligibleOverdue = 0;
        int preparedOverdue = 0;
        for (Tenant tenant : tenants) {
            String roomName = roomNames.get(tenant.getRoomId());
            if (roomName == null) {
                failedTenantIds.add(tenant.getTenantId());
                log.error(
                        "예약 알림 준비 실패: date={}, userId={}, tenantId={}, roomId={}, reason=활성 호실 없음",
                        today,
                        userId,
                        tenant.getTenantId(),
                        tenant.getRoomId());
                continue;
            }
            List<BillingNotificationDecision> decisions = decideTenantNotifications(
                    tenant,
                    roomName,
                    user,
                    today,
                    billingDataByTenant.getOrDefault(tenant.getTenantId(), BillingData.empty()));
            eligibleOverdue += (int) decisions.stream()
                    .filter(decision -> decision.type() == NotificationType.OVERDUE)
                    .count();
            List<BillingNotificationDecision> newDecisions = decisions.stream()
                    .filter(decision -> !history.alreadyGenerated(tenant.getTenantId(), decision))
                    .toList();
            preparedOverdue += (int) newDecisions.stream()
                    .filter(decision -> decision.type() == NotificationType.OVERDUE)
                    .count();
            if (!newDecisions.isEmpty()) {
                decisionsByTenant.put(tenant.getTenantId(), newDecisions);
            }
        }
        log.info(
                "[DailyOverdueNotificationPreparation] date={}, userId={}, tenantCount={}, eligible={}, prepared={}, alreadyGenerated={}",
                today,
                userId,
                tenants.size(),
                eligibleOverdue,
                preparedOverdue,
                eligibleOverdue - preparedOverdue);
        return new PreparedDailyNotificationUser(
                userId, today, decisionsByTenant, !failedTenantIds.isEmpty(), failedTenantIds);
    }

    /** 일일 알림 설정이 모두 꺼진 사용자의 임차인·청구 조회를 생략할 수 있는지 판정한다. */
    private boolean hasAnyDailyNotificationEnabled(User user) {
        return enabled(user.getNotifyDue())
                || enabled(user.getNotifyOverdue())
                || enabled(user.getNotifyContractExpiry())
                || enabled(user.getNotifyContractStart());
    }

    /** 사용자 설정 API와 같은 알림 토글 값을 읽고, 값이 없으면 꺼진 것으로 본다. */
    private static boolean enabled(Boolean notificationToggle) {
        return Boolean.TRUE.equals(notificationToggle);
    }

    /** 납부일·계약 만료·계약 시작은 대상일 키로, 미납은 기준일에 생성된 임차인 이력으로 중복 방지 자료를 모은다. */
    private DailyNotificationHistory loadHistory(List<Tenant> tenants, LocalDate today) {
        List<Long> tenantIds = tenants.stream().map(Tenant::getTenantId).toList();
        Set<LocalDate> duplicateTargetDates = new HashSet<>();
        duplicateTargetDates.add(today);
        tenants.stream().map(Tenant::getStartDate).forEach(duplicateTargetDates::add);
        tenants.stream().map(Tenant::getEndDate).filter(Objects::nonNull).forEach(duplicateTargetDates::add);
        Set<DailyNotificationKey> generatedDuplicateKeys = dailyNotificationHistoryRepository
                .findAllByTenantIdInAndTypeInAndTargetDateIn(
                        tenantIds,
                        List.of(
                                NotificationType.DUE,
                                NotificationType.CONTRACT_EXPIRING,
                                NotificationType.CONTRACT_STARTING),
                        duplicateTargetDates)
                .stream()
                .map(DailyNotificationKey::from)
                .collect(Collectors.toSet());
        List<Long> overdueTenantIds =
                dailyNotificationHistoryRepository.findOverdueTenantIdsGeneratedOn(tenantIds, today);
        Set<Long> overdueGeneratedTenantIds = new HashSet<>(overdueTenantIds);
        return new DailyNotificationHistory(generatedDuplicateKeys, overdueGeneratedTenantIds);
    }

    /** 청구·납부 스냅샷과 사용자·임차인 수신 설정을 공용 정책에 전달해 기준일에 필요한 알림 내용을 결정한다. */
    private List<BillingNotificationDecision> decideTenantNotifications(
            Tenant tenant, String roomName, User user, LocalDate today, BillingData billingData) {
        PaymentAccountSnapshot paymentAccount = tenantBillingDataLoader.toPaymentAccount(tenant, billingData);
        String displayLabel = TenantDisplayLabel.subject(tenant, roomName);
        String chargeLabel = TenantDisplayLabel.charge(tenant);
        BillingNotificationContext notificationContext = new BillingNotificationContext(
                paymentAccount,
                displayLabel,
                chargeLabel,
                tenant.isNotifyEnabled(),
                enabled(user.getNotifyDue()),
                enabled(user.getNotifyOverdue()),
                enabled(user.getNotifyContractExpiry()),
                enabled(user.getNotifyContractStart()),
                tenant.getContractType());
        return billingNotificationPolicy.decide(notificationContext, today);
    }

    private record DailyNotificationKey(Long tenantId, NotificationType type, LocalDate targetDate) {

        /** 기존 알림에서 임차인·유형·대상일을 추출해 납부일과 계약 만료 알림의 중복 비교 키로 사용한다. */
        private static DailyNotificationKey from(Notification notification) {
            return new DailyNotificationKey(
                    notification.getTenantId(), notification.getType(), notification.getTargetDate());
        }
    }

    private record DailyNotificationHistory(
            Set<DailyNotificationKey> generatedDuplicateKeys, Set<Long> overdueGeneratedTenantIds) {

        /** 미납은 같은 날 임차인당 한 번으로 제한하고 다른 일일 알림은 임차인·유형·대상일 키가 이미 기록되었는지 확인한다. */
        private boolean alreadyGenerated(Long tenantId, BillingNotificationDecision decision) {
            return decision.type() == NotificationType.OVERDUE
                    ? overdueGeneratedTenantIds.contains(tenantId)
                    : generatedDuplicateKeys.contains(
                            new DailyNotificationKey(tenantId, decision.type(), decision.targetDate()));
        }
    }
}
