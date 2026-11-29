package com.landy.admin.implementation;

import java.time.Clock;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminSubscriptionDetail;
import com.landy.admin.domain.entity.AdminSubscriptionSyncRequest;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminSubscriptionEnvironment;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminSubscriptionSyncRequestRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.subscription.AdminSubscriptionAccessProperties;

/** 사용자 → coordinator 잠금 순서로 재확인 요청만 적재한다. core·batch 실행 빈과 외부 HTTP를 호출하지 않는다. */
@Component
@RequiredArgsConstructor
public class AdminSubscriptionReconcileRecorder {

    private final AdminUserAccountRepository adminUserAccountRepository;
    private final AdminSubscriptionSyncRequestRepository adminSubscriptionSyncRequestRepository;
    private final AdminSubscriptionAccessProperties adminSubscriptionAccessProperties;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    @Transactional
    public AdminSubscriptionDetail.SyncStatus request(Long userId, AdminSubscriptionEnvironment environment) {
        AdminUserAccount user = adminUserAccountRepository
                .lockActive(userId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.USER_NOT_FOUND));
        if (environment == null
                || !adminSubscriptionAccessProperties.allows(user.getUserUuid(), user.getPhone(), environment)) {
            throw AdminException.of(AdminErrorCode.SUBSCRIPTION_ENVIRONMENT_NOT_ALLOWED);
        }
        Instant now = clock.instant();
        AdminSubscriptionSyncRequest request = adminSubscriptionSyncRequestRepository
                .lockByUserAndEnvironment(userId, environment)
                .orElse(null);
        if (request == null) {
            request = adminSubscriptionSyncRequestRepository.save(
                    AdminSubscriptionSyncRequest.pending(userId, environment, now));
        } else {
            request.reopenAllowed(now);
            request.request(now);
        }
        return AdminSubscriptionDetail.SyncStatus.of(
                environment,
                request.getState(),
                request.getRequestedGeneration(),
                request.getAppliedGeneration(),
                request.getNextAttemptAt(),
                request.getAttempts(),
                request.getLastErrorCode(),
                request.getLastSuccessAt());
    }
}
