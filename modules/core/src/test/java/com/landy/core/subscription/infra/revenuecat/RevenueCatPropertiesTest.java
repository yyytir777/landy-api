package com.landy.core.subscription.infra.revenuecat;

import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.CUSTOMER;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.domain.type.SubscriptionPlan;

class RevenueCatPropertiesTest {
    @Test
    void sandboxReviewAccessRequiresServerUuidAllowlistOrAReviewAccount() {
        assertThat(properties().environmentsFor(CUSTOMER, false))
                .containsExactly(SubscriptionEnvironment.PRODUCTION, SubscriptionEnvironment.SANDBOX);
        assertThat(properties().environmentsFor(UUID.randomUUID(), false))
                .containsExactly(SubscriptionEnvironment.PRODUCTION);
        // 심사자가 예약 번호로 새로 만든 계정은 UUID를 미리 등록할 수 없으므로 번호 판정으로 Sandbox를 허용한다.
        assertThat(properties().environmentsFor(UUID.randomUUID(), true))
                .containsExactly(SubscriptionEnvironment.PRODUCTION, SubscriptionEnvironment.SANDBOX);
        assertThat(properties().allows(UUID.randomUUID(), true, SubscriptionEnvironment.SANDBOX))
                .isTrue();
        assertThat(properties().allows(UUID.randomUUID(), false, SubscriptionEnvironment.SANDBOX))
                .isFalse();
    }

    @Test
    void productionCannotUseTestStoreEvenForSandboxReviewAccount() {
        RevenueCatProperties.Product testProduct = new RevenueCatProperties.Product(
                SubscriptionEnvironment.SANDBOX,
                "prod_test",
                "TEST_STORE",
                "test_pro",
                "app_test",
                SubscriptionPlan.MONTHLY);
        assertThatThrownBy(() -> new RevenueCatProperties(
                        false,
                        null,
                        null,
                        null,
                        SubscriptionEnvironment.PRODUCTION,
                        List.of(CUSTOMER),
                        List.of(testProduct),
                        null,
                        null,
                        null,
                        null,
                        null,
                        0,
                        0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> new RevenueCatProperties(
                        false,
                        null,
                        null,
                        null,
                        SubscriptionEnvironment.SANDBOX,
                        List.of(),
                        List.of(testProduct),
                        null,
                        null,
                        null,
                        null,
                        null,
                        0,
                        0))
                .doesNotThrowAnyException();
    }

    @Test
    void disabledProviderDoesNotRequireSecretsAndNeverPrintsConfiguredSecrets() {
        assertThatCode(() -> new RevenueCatProperties(
                        false, null, null, null, null, null, null, null, null, null, null, null, 0, 0))
                .doesNotThrowAnyException();
        assertThat(properties().toString()).doesNotContain("test-api-key", "test-signing-secret", "test-hook");
        assertThat(properties().webhook().toString()).doesNotContain("test-signing-secret", "test-hook");
    }
}
