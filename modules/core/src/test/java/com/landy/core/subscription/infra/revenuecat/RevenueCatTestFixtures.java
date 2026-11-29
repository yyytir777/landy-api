package com.landy.core.subscription.infra.revenuecat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.domain.type.SubscriptionPlan;

public final class RevenueCatTestFixtures {
    public static final Instant NOW = Instant.parse("2026-10-06T00:00:00Z");
    public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    public static final UUID CUSTOMER = UUID.fromString("9b80dc11-7a71-441b-b106-3c263c948473");

    private RevenueCatTestFixtures() {}

    public static RevenueCatProperties properties() {
        return properties(true);
    }

    /** 운영 중 원천 연동을 끈 상태를 같은 카탈로그로 만든다. */
    public static RevenueCatProperties disabledProperties() {
        return properties(false);
    }

    private static RevenueCatProperties properties(boolean enabled) {
        return new RevenueCatProperties(
                enabled,
                "proj_test",
                "test-api-key",
                "entl_pro",
                SubscriptionEnvironment.PRODUCTION,
                List.of(CUSTOMER),
                List.of(
                        new RevenueCatProperties.Product(
                                SubscriptionEnvironment.PRODUCTION,
                                "prod_monthly",
                                "PLAY_STORE",
                                "landy_pro:monthly",
                                "app_play",
                                SubscriptionPlan.MONTHLY),
                        new RevenueCatProperties.Product(
                                SubscriptionEnvironment.PRODUCTION,
                                "prod_annual",
                                "PLAY_STORE",
                                "landy_pro:annual",
                                "app_play",
                                SubscriptionPlan.ANNUAL),
                        new RevenueCatProperties.Product(
                                SubscriptionEnvironment.SANDBOX,
                                "prod_monthly",
                                "PLAY_STORE",
                                "landy_pro:monthly",
                                "app_play",
                                SubscriptionPlan.MONTHLY)),
                new RevenueCatProperties.Webhook("Bearer test-hook", "test-signing-secret", 300, 1048576),
                null,
                null,
                null,
                null,
                20,
                8);
    }

    public static String subscription(String id, String productId, UUID owner) {
        return """
            {"id":"%s","customer_id":"%s","product_id":"%s","store":"play_store",
             "environment":"production","status":"active","gives_access":true,
             "auto_renewal_status":"will_not_renew","current_period_ends_at":%d,"ends_at":%d,
             "management_url":"https://play.google.com/store/account/subscriptions",
             "entitlements":{"items":[{"id":"entl_pro","lookup_key":"pro"}],"next_page":null}}
            """.formatted(
                        id,
                        owner,
                        productId,
                        NOW.plusSeconds(3600).toEpochMilli(),
                        NOW.plusSeconds(3600).toEpochMilli());
    }
}
