package com.landy.admin.infra.analytics;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.domain.event.AdminContractAddedEvent;
import com.landy.admin.domain.event.AdminContractDeletedEvent;
import com.landy.admin.implementation.AdminTenantCountReader;

/**
 * 관리자가 임차인을 등록·삭제해 커밋한 뒤 DB의 전체 등록 수로 임대인 사용자 속성을 덮어쓴다. 사용자 경로의 동기화와 같은 속성을 보내며
 * 등록 이벤트 수집과 독립적으로 실패를 격리한다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "posthog.enabled", havingValue = "true")
public class AdminTenantCountPostHogListener {

    private final AdminTenantCountReader adminTenantCountReader;

    @Qualifier(AdminPostHogConfiguration.ADMIN_POST_HOG) private final PostHogInterface postHog;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onContractAdded(AdminContractAddedEvent event) {
        synchronize(event.userId());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onContractDeleted(AdminContractDeletedEvent event) {
        synchronize(event.userId());
    }

    /** 이벤트 시점의 증감량을 누적하지 않고 실행 시 DB의 최신 값을 다시 읽는다. 탈퇴했거나 없는 계정이면 보내지 않는다. */
    private void synchronize(Long userId) {
        try {
            Optional<Long> tenantCount = adminTenantCountReader.findRegisteredTenantCount(userId);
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
