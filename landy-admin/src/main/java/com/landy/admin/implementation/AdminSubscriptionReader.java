package com.landy.admin.implementation;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminSubscriptionDetail;
import com.landy.admin.application.dto.AdminSubscriptionGrantSummary;
import com.landy.admin.domain.entity.AdminStoreSubscription;
import com.landy.admin.domain.entity.AdminSubscriptionGrant;
import com.landy.admin.domain.entity.AdminSubscriptionSyncRequest;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminStoreSubscriptionRepository;
import com.landy.admin.infra.persistence.AdminSubscriptionGrantRepository;
import com.landy.admin.infra.persistence.AdminSubscriptionSyncRequestRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.subscription.AdminSubscriptionAccessProperties;

/** 관리자 계정 상세의 혜택·구독·부여·동기화 이력을 자기 매핑으로 조회한다. DB 직접 부여도 요청마다 반영한다. */
@Component
@RequiredArgsConstructor
public class AdminSubscriptionReader {

    private final AdminUserAccountRepository adminUserAccountRepository;
    private final AdminSubscriptionGrantRepository adminSubscriptionGrantRepository;
    private final AdminStoreSubscriptionRepository adminStoreSubscriptionRepository;
    private final AdminSubscriptionSyncRequestRepository adminSubscriptionSyncRequestRepository;
    private final AdminSubscriptionAccessProperties adminSubscriptionAccessProperties;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 탈퇴 계정의 감사 이력은 읽되 실효 접근은 부여하지 않는다. */
    @Transactional(readOnly = true)
    public AdminSubscriptionDetail read(Long userId) {
        AdminUserAccount user = adminUserAccountRepository
                .findByUserId(userId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.USER_NOT_FOUND));
        Instant now = clock.instant();
        List<AdminSubscriptionGrant> grantRows =
                adminSubscriptionGrantRepository.findAllByUserIdOrderBySubscriptionGrantIdDesc(userId);
        List<AdminStoreSubscription> storeRows =
                adminStoreSubscriptionRepository.findAllByUserIdOrderByStoreSubscriptionIdDesc(userId);
        List<AdminSubscriptionSyncRequest> syncRows =
                adminSubscriptionSyncRequestRepository.findAllByUserIdOrderByEnvironmentAsc(userId);
        List<AdminSubscriptionGrant> activeGrants = user.isDeleted()
                ? List.of()
                : grantRows.stream().filter(grant -> grant.isActiveAt(now)).toList();
        List<AdminStoreSubscription> activeStores = user.isDeleted()
                ? List.of()
                : storeRows.stream()
                        .filter(store -> store.hasAccess(now)
                                && adminSubscriptionAccessProperties.allows(
                                        user.getUserUuid(), user.getPhone(), store.getEnvironment()))
                        .toList();
        boolean permanent = activeGrants.stream().anyMatch(AdminSubscriptionGrant::isPermanent);
        List<Instant> bounds = new ArrayList<>();
        activeGrants.stream()
                .filter(grant -> !grant.isPermanent())
                .map(AdminSubscriptionGrant::getExpiresAt)
                .forEach(bounds::add);
        activeStores.stream().map(AdminStoreSubscription::accessBound).forEach(bounds::add);
        List<String> sources = new ArrayList<>();
        if (!activeStores.isEmpty()) sources.add("REVENUECAT");
        if (!activeGrants.isEmpty()) sources.add("SERVER_GRANT");
        Instant validUntil =
                permanent ? null : bounds.stream().max(Instant::compareTo).orElse(null);
        boolean active = !sources.isEmpty();
        boolean staleAccess = storeRows.stream()
                .anyMatch(store -> !store.isDeleted()
                        && store.isGivesAccess()
                        && adminSubscriptionAccessProperties.allows(
                                user.getUserUuid(), user.getPhone(), store.getEnvironment())
                        && !store.hasAccess(now));
        boolean syncPending = syncRows.stream()
                .anyMatch(request -> !request.isDeleted()
                        && adminSubscriptionAccessProperties.allows(
                                user.getUserUuid(), user.getPhone(), request.getEnvironment())
                        && switch (request.getState()) {
                            case PENDING, PROCESSING, RETRY, DEAD -> true;
                            case SUCCEEDED, STOPPED -> false;
                        });
        boolean hasAllowedSync = syncRows.stream()
                .anyMatch(request -> !request.isDeleted()
                        && adminSubscriptionAccessProperties.allows(
                                user.getUserUuid(), user.getPhone(), request.getEnvironment()));
        // core와 같이 원천 연동을 끈 동안에는 재확인 대기를 만들지 않는다.
        boolean verificationRequired = !user.isDeleted()
                && !active
                && adminSubscriptionAccessProperties.isEnabled()
                && (staleAccess || !hasAllowedSync || syncPending);
        Instant verificationRequiredAt = !activeGrants.isEmpty()
                ? null
                : activeStores.stream()
                        .map(AdminStoreSubscription::getVerifiedAccessUntil)
                        .filter(java.util.Objects::nonNull)
                        .min(Instant::compareTo)
                        .orElse(null);
        return AdminSubscriptionDetail.of(
                userId,
                user.getUserUuid(),
                user.getDeletedAt(),
                AdminSubscriptionDetail.EffectiveAccess.of(
                        active ? "PRO" : verificationRequired ? "UNKNOWN" : "FREE",
                        active,
                        permanent,
                        validUntil,
                        verificationRequiredAt,
                        verificationRequired ? "VERIFICATION_REQUIRED" : "VERIFIED",
                        List.copyOf(sources)),
                storeRows.stream().map(store -> storeSummary(store, user, now)).toList(),
                grantRows.stream()
                        .map(grant -> AdminSubscriptionGrantSummary.from(grant, now))
                        .toList(),
                syncRows.stream().map(AdminSubscriptionReader::syncSummary).toList());
    }

    private AdminSubscriptionDetail.StoreSubscription storeSummary(
            AdminStoreSubscription store, AdminUserAccount user, Instant now) {
        return AdminSubscriptionDetail.StoreSubscription.of(
                store.getStoreSubscriptionId(),
                store.getEnvironment(),
                store.getRevenuecatSubscriptionId(),
                store.getProductId(),
                store.getProductIdentifier(),
                store.getPlan(),
                store.getStore(),
                store.getStatus(),
                store.isGivesAccess(),
                !user.isDeleted()
                        && store.hasAccess(now)
                        && adminSubscriptionAccessProperties.allows(
                                user.getUserUuid(), user.getPhone(), store.getEnvironment()),
                store.getAutoRenewalStatus(),
                store.getCurrentPeriodEnd(),
                store.getAccessEnd(),
                store.getVerifiedAccessUntil(),
                store.getManagementUrl(),
                store.getFetchedAt(),
                store.getDeletedAt());
    }

    private static AdminSubscriptionDetail.SyncStatus syncSummary(AdminSubscriptionSyncRequest request) {
        return AdminSubscriptionDetail.SyncStatus.of(
                request.getEnvironment(),
                request.getState(),
                request.getRequestedGeneration(),
                request.getAppliedGeneration(),
                request.getNextAttemptAt(),
                request.getAttempts(),
                request.getLastErrorCode(),
                request.getLastSuccessAt());
    }
}
