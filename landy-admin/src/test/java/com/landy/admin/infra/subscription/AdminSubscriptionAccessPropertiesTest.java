package com.landy.admin.infra.subscription;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.landy.admin.domain.type.AdminSubscriptionEnvironment;

/** core의 환경 허용 규칙과 같은 결과를 내야 한다. 데이터 대조는 coreContractTest가 맡는다. */
class AdminSubscriptionAccessPropertiesTest {

    private static final UUID LISTED = UUID.randomUUID();

    @Test
    void productionHonoursSandboxOnlyForListedUuidsAndReviewPhoneAccounts() {
        AdminSubscriptionAccessProperties properties = new AdminSubscriptionAccessProperties();
        properties.setSandboxReviewUserUuids(Set.of(LISTED));

        assertThat(properties.allows(LISTED, "010-1234-5678", AdminSubscriptionEnvironment.SANDBOX))
                .isTrue();
        // 심사자가 예약 번호로 새로 만든 계정은 UUID를 미리 등록할 수 없다.
        assertThat(properties.allows(UUID.randomUUID(), "010-0000-0000", AdminSubscriptionEnvironment.SANDBOX))
                .isTrue();
        assertThat(properties.allows(UUID.randomUUID(), "010-0000-9999", AdminSubscriptionEnvironment.SANDBOX))
                .isTrue();
        assertThat(properties.allows(UUID.randomUUID(), "010-1234-5678", AdminSubscriptionEnvironment.SANDBOX))
                .isFalse();
        assertThat(properties.allows(UUID.randomUUID(), null, AdminSubscriptionEnvironment.SANDBOX))
                .isFalse();
        assertThat(properties.allows(UUID.randomUUID(), null, AdminSubscriptionEnvironment.PRODUCTION))
                .isTrue();
    }

    @Test
    void sandboxAccessEnvironmentAllowsEveryAccount() {
        AdminSubscriptionAccessProperties properties = new AdminSubscriptionAccessProperties();
        properties.setAccessEnvironment(AdminSubscriptionEnvironment.SANDBOX);

        assertThat(properties.allows(UUID.randomUUID(), "010-1234-5678", AdminSubscriptionEnvironment.SANDBOX))
                .isTrue();
        assertThat(properties.allows(UUID.randomUUID(), "010-1234-5678", AdminSubscriptionEnvironment.PRODUCTION))
                .isFalse();
    }
}
