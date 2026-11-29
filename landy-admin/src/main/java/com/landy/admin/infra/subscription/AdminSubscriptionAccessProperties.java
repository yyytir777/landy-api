package com.landy.admin.infra.subscription;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Getter;
import lombok.Setter;

import com.landy.admin.domain.type.AdminSubscriptionEnvironment;

/**
 * core와 같은 저장 환경·sandbox 심사 계정 정책만 읽는다. RevenueCat 비밀 키·외부 클라이언트는 소유하지 않는다.
 *
 * <p>운영에서 Sandbox 거래를 인정하는 계정은 고정 UUID 목록과 심사용 예약 대역({@code 010-0000-XXXX}) 번호 계정이다.
 * 심사자는 제출마다 새 계정을 만들므로 번호 판정이 필요하다. core의 {@code ReviewPhonePolicy.isReservedNumber}와 같은
 * 규칙을 복제하며 {@code coreContractTest}가 두 판정의 결과를 대조한다.
 */
@Component
@ConfigurationProperties(prefix = "revenuecat")
@Getter
@Setter
public class AdminSubscriptionAccessProperties {

    private static final Pattern RESERVED_REVIEW_PHONE = Pattern.compile("^010-0000-\\d{4}$");

    private boolean enabled;
    private AdminSubscriptionEnvironment accessEnvironment = AdminSubscriptionEnvironment.PRODUCTION;
    private Set<UUID> sandboxReviewUserUuids = new HashSet<>();

    public boolean allows(UUID userUuid, String phone, AdminSubscriptionEnvironment environment) {
        return environment == accessEnvironment
                || environment == AdminSubscriptionEnvironment.SANDBOX
                        && (sandboxReviewUserUuids.contains(userUuid) || isReviewAccount(phone));
    }

    /** 실제로 발급되지 않아 심사·QA 계정만 쓰는 예약 대역 번호인지 판정한다. */
    public static boolean isReviewAccount(String phone) {
        return phone != null && RESERVED_REVIEW_PHONE.matcher(phone).matches();
    }
}
