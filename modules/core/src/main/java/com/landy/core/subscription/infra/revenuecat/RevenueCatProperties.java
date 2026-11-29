package com.landy.core.subscription.infra.revenuecat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.domain.type.SubscriptionPlan;

/** 비밀값은 toString으로 출력하지 않는다. enabled=false에서도 서버 grant는 계속 유효하다. */
@ConfigurationProperties("revenuecat")
public record RevenueCatProperties(
        boolean enabled,
        String projectId,
        String apiKey,
        String proEntitlementId,
        SubscriptionEnvironment accessEnvironment,
        List<UUID> sandboxReviewUserUuids,
        List<Product> products,
        Webhook webhook,
        Duration connectTimeout,
        Duration readTimeout,
        Duration operationDeadline,
        Duration claimLease,
        int maxPages,
        int maxAttempts) {

    public RevenueCatProperties {

        accessEnvironment = accessEnvironment == null ? SubscriptionEnvironment.PRODUCTION : accessEnvironment;
        sandboxReviewUserUuids = sandboxReviewUserUuids == null ? List.of() : List.copyOf(sandboxReviewUserUuids);
        products = products == null ? List.of() : List.copyOf(products);
        java.util.Set<String> catalogKeys = new java.util.HashSet<>();
        for (Product product : products) {
            if (!catalogKeys.add(product.environment() + ":" + product.revenuecatProductId() + ":" + product.store()))
                throw new IllegalArgumentException("Ambiguous RevenueCat catalog mapping");
            if (accessEnvironment == SubscriptionEnvironment.PRODUCTION && "TEST_STORE".equals(product.store()))
                throw new IllegalArgumentException("Production review accounts require a real store sandbox");
        }
        webhook = webhook == null ? new Webhook(null, null, 300, 1048576) : webhook;
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(3) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(5) : readTimeout;
        operationDeadline = operationDeadline == null ? Duration.ofSeconds(60) : operationDeadline;
        claimLease = claimLease == null ? Duration.ofSeconds(120) : claimLease;
        maxPages = maxPages == 0 ? 20 : maxPages;
        maxAttempts = maxAttempts == 0 ? 8 : maxAttempts;
        if (maxPages < 1
                || maxPages > 100
                || maxAttempts < 1
                || maxAttempts > 32
                || connectTimeout.isNegative()
                || connectTimeout.isZero()
                || readTimeout.isNegative()
                || readTimeout.isZero()
                || operationDeadline.isNegative()
                || operationDeadline.isZero()
                || operationDeadline
                                .plus(connectTimeout)
                                .plus(readTimeout)
                                .plusSeconds(5)
                                .compareTo(claimLease)
                        >= 0) {
            throw new IllegalArgumentException("Invalid RevenueCat timeout/claim configuration");
        }
        if (enabled) {
            requireText(projectId);
            requireText(apiKey);
            requireText(proEntitlementId);
            if (!projectId.matches("[A-Za-z0-9_-]{1,255}") || products.isEmpty())
                throw new IllegalArgumentException("RevenueCat catalog is required");
            requireText(webhook.authorization());
            requireText(webhook.signingSecret());
        }
    }

    /**
     * 운영에서 실제 스토어 Sandbox 거래를 혜택 근거로 쓰는 계정은 고정 UUID 목록과 심사용 예약 번호 계정이다. 심사자는
     * 제출마다 새 계정을 만들므로 UUID만으로는 심사 구매가 Pro로 이어지지 않는다. 관리자 판정도 같은 규칙을 복제한다.
     */
    public List<SubscriptionEnvironment> environmentsFor(UUID userUuid, boolean reviewAccount) {
        if (accessEnvironment == SubscriptionEnvironment.SANDBOX) return List.of(SubscriptionEnvironment.SANDBOX);
        return reviewAccount || sandboxReviewUserUuids.contains(userUuid)
                ? List.of(SubscriptionEnvironment.PRODUCTION, SubscriptionEnvironment.SANDBOX)
                : List.of(SubscriptionEnvironment.PRODUCTION);
    }

    public boolean allows(UUID userUuid, boolean reviewAccount, SubscriptionEnvironment environment) {
        return environmentsFor(userUuid, reviewAccount).contains(environment);
    }

    public boolean allowsApp(SubscriptionEnvironment environment, String appId) {
        return products.stream()
                .anyMatch(p -> p.environment() == environment && p.appId().equals(appId));
    }

    public record Product(
            SubscriptionEnvironment environment,
            String revenuecatProductId,
            String store,
            String storeIdentifier,
            String appId,
            SubscriptionPlan plan) {

        public Product {
            if (environment == null || plan == null)
                throw new IllegalArgumentException("RevenueCat product environment/plan required");
            requireText(revenuecatProductId);
            requireText(store);
            requireText(storeIdentifier);
            requireText(appId);
            if (!List.of("PLAY_STORE", "APP_STORE", "TEST_STORE").contains(store))
                throw new IllegalArgumentException("Unsupported subscription store");
            if (environment == SubscriptionEnvironment.PRODUCTION && "TEST_STORE".equals(store))
                throw new IllegalArgumentException("Test Store cannot grant production access");
        }
    }

    public record Webhook(
            String authorization, String signingSecret, long replayToleranceSeconds, int maxPayloadBytes) {

        public Webhook {
            replayToleranceSeconds = replayToleranceSeconds == 0 ? 300 : replayToleranceSeconds;
            maxPayloadBytes = maxPayloadBytes == 0 ? 1048576 : maxPayloadBytes;
            if (replayToleranceSeconds < 1
                    || replayToleranceSeconds > 600
                    || maxPayloadBytes < 1
                    || maxPayloadBytes > 1048576)
                throw new IllegalArgumentException("Invalid RevenueCat webhook bounds");
        }

        @Override
        public String toString() {
            return "RevenueCatWebhook[redacted]";
        }
    }

    private static void requireText(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing RevenueCat setting");
    }

    @Override
    public String toString() {
        return "RevenueCatProperties[enabled=" + enabled + "]";
    }
}
