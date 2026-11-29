package com.landy.core.rental.tenant.infra.analytics;

import java.util.Locale;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.rental.tenant.domain.event.ContractAddedEvent;

/** DB에 확정된 세입자 계약 등록만 수집한다. 분석 전송 실패는 등록 결과에 영향을 주지 않는다. */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "posthog.enabled", havingValue = "true")
public class ContractAddedPostHogListener {

    private final PostHogInterface postHog;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handle(ContractAddedEvent event) {
        try {
            // 앱의 identify(String(userId))와 같은 임대인 ID를 사용한다.
            // 이름·연락처·호실명·정확한 금액은 수집하지 않는다.
            postHog.capture(
                    event.userId().toString(),
                    "contract_added",
                    PostHogCaptureOptions.builder()
                            .property("tenant_id", event.tenantId())
                            .property("property_id", event.propertyId())
                            .property("room_id", event.roomId())
                            .property("has_tenant", true)
                            .property(
                                    "payment_cycle",
                                    event.rentBillingCycle().name().toLowerCase(Locale.ROOT))
                            .property("rent_amount_bucket", rentAmountBucket(event.rentPrice()))
                            .property("source", "server")
                            .property("$geoip_disable", true)
                            .build());
        } catch (RuntimeException exception) {
            log.warn(
                    "PostHog contract_added 수집 실패: tenantId={}, errorType={}",
                    event.tenantId(),
                    exception.getClass().getSimpleName());
        }
    }

    /** 기존 앱 room_created의 금액 구간과 경계를 유지한다(단위: 원). */
    private String rentAmountBucket(long rentPrice) {
        if (rentPrice < 300_000) {
            return "0_30";
        }
        if (rentPrice < 500_000) {
            return "30_50";
        }
        if (rentPrice < 700_000) {
            return "50_70";
        }
        if (rentPrice < 1_000_000) {
            return "70_100";
        }
        if (rentPrice < 1_500_000) {
            return "100_150";
        }
        if (rentPrice < 2_000_000) {
            return "150_200";
        }
        return "200_plus";
    }
}
