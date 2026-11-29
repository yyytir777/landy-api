package com.landy.core.rental.tenant.infra.analytics;

import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.auth.domain.event.UserLoggedInEvent;
import com.landy.core.rental.tenant.domain.event.ContractAddedEvent;
import com.landy.core.rental.tenant.domain.event.ContractDeletedEvent;
import com.landy.core.rental.tenant.implementation.TenantCountReader;
import com.landy.core.user.domain.event.UserProfileLoadedEvent;

/** 커밋 후 DB의 전체 등록 수로 사용자 속성을 덮어쓴다. 등록 이벤트 수집과 독립적으로 실패를 격리한다. */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "posthog.enabled", havingValue = "true")
public class TenantCountPostHogListener {

    private final TenantCountReader tenantCountReader;
    private final PostHogInterface postHog;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUserLoggedIn(UserLoggedInEvent event) {
        synchronize(event.userId());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUserProfileLoaded(UserProfileLoadedEvent event) {
        synchronize(event.userId());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onContractAdded(ContractAddedEvent event) {
        synchronize(event.userId());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onContractDeleted(ContractDeletedEvent event) {
        synchronize(event.userId());
    }

    private void synchronize(Long userId) {
        try {
            // 이벤트 시점의 증감량을 누적하지 않고, 비동기 작업 실행 시 DB의 최신 값을 다시 읽는다.
            Optional<Long> tenantCount = tenantCountReader.findRegisteredTenantCount(userId);
            if (tenantCount.isEmpty()) {
                return;
            }
            postHog.capture(
                    userId.toString(),
                    "$set",
                    PostHogCaptureOptions.builder()
                            .userProperty("user_id", userId.toString())
                            .userProperty("tenant_count", tenantCount.get())
                            .property("source", "server")
                            .property("$geoip_disable", true)
                            .build());
        } catch (RuntimeException exception) {
            log.warn(
                    "PostHog tenant_count 동기화 실패: userId={}, errorType={}",
                    userId,
                    exception.getClass().getSimpleName());
        }
    }
}
