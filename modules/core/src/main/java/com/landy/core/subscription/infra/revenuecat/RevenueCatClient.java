package com.landy.core.subscription.infra.revenuecat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.implementation.sync.SubscriptionSnapshot;
import com.landy.core.subscription.implementation.sync.SubscriptionVerificationException;

/** 현재 상태의 완전한 목록만 반환한다. 중간 오류를 빈 목록으로 바꾸지 않는다. */
@Slf4j
public class RevenueCatClient {

    static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private static final Set<String> REAL_STORES = Set.of("APP_STORE", "PLAY_STORE");
    private final RevenueCatProperties revenueCatProperties;
    private final RestClient restClient;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    /** HTTP 단위 테스트에서만 쓰는 생성자. 운영 빈은 Boot의 ObjectMapper를 명시적으로 주입한다. */
    public RevenueCatClient(RevenueCatProperties revenueCatProperties, RestClient restClient, Clock clock) {
        this(revenueCatProperties, restClient, clock, JsonMapper.builder().build());
    }

    public RevenueCatClient(
            RevenueCatProperties revenueCatProperties, RestClient restClient, Clock clock, ObjectMapper objectMapper) {
        this.revenueCatProperties = revenueCatProperties;
        this.restClient = restClient;
        this.clock = clock;
        this.objectMapper = objectMapper;
    }

    public List<SubscriptionSnapshot> fetch(UUID customerId, SubscriptionEnvironment environment, Instant deadline) {
        if (!revenueCatProperties.enabled()) throw new SubscriptionVerificationException("PROVIDER_DISABLED");
        String customerPath =
                "/v2/projects/" + revenueCatProperties.projectId() + "/customers/" + customerId + "/subscriptions";
        String page = customerPath + "?environment=" + environment.apiValue() + "&limit=100";
        List<SubscriptionSnapshot> result = new ArrayList<>();
        Set<String> seenPages = new HashSet<>();
        Set<String> seenIds = new HashSet<>();
        for (int count = 0; count < revenueCatProperties.maxPages(); count++) {
            if (!seenPages.add(page)) throw failed("PAGE_CYCLE");
            JsonNode response = fetchPage(page, customerPath, deadline);
            for (JsonNode subscription : items(response)) {
                checkDeadline(deadline);
                SubscriptionSnapshot snapshot = candidate(subscription, environment, deadline);
                if (snapshot != null) {
                    if (!seenIds.add(snapshot.subscriptionId())) throw failed("DUPLICATE_SUBSCRIPTION");
                    result.add(snapshot);
                }
            }
            page = optionalText(response, "next_page");
            if (page == null) return List.copyOf(result);
        }
        throw failed("PAGE_LIMIT");
    }

    private SubscriptionSnapshot candidate(JsonNode node, SubscriptionEnvironment environment, Instant deadline) {
        String productId = optionalText(node, "product_id");
        String store = normalized(requiredText(node, "store", 32));
        RevenueCatProperties.Product product = revenueCatProperties.products().stream()
                .filter(p -> p.environment() == environment
                        && p.revenuecatProductId().equals(productId)
                        && p.store().equals(store))
                .findFirst()
                .orElse(null);
        // 실제 스토어 구독은 Pro entitlement가 혜택 근거다. 판매 목록(catalog)에서 빠진 상품도 기존 구매자의 혜택을 유지하고,
        // 카탈로그는 SKU·요금제 확인에만 쓴다. promotional·Test Store 등 카탈로그 밖의 다른 원천은 근거로 쓰지 않는다.
        boolean uncataloged = product == null;
        if (uncataloged && !REAL_STORES.contains(store)) return null;
        SubscriptionEnvironment actual;
        try {
            actual = SubscriptionEnvironment.parse(requiredText(node, "environment", 16));
        } catch (IllegalArgumentException exception) {
            if (uncataloged) return null;
            throw failed("INVALID_ENVIRONMENT");
        }
        // 카탈로그 상품의 환경 불일치는 치환 의심이라 실패시킨다. 미등록 상품은 다른 환경의 구매일 뿐 이 환경의 근거가 아니다.
        if (actual != environment) {
            if (uncataloged) return null;
            throw failed("ENVIRONMENT_MISMATCH");
        }
        String subscriptionId = requiredText(node, "id", 255);
        if (!subscriptionId.matches("[A-Za-z0-9_-]{1,255}")) throw failed("INVALID_SUBSCRIPTION_ID");
        UUID customerId = uuid(requiredText(node, "customer_id", 1500));
        if (!hasPro(node.path("entitlements"), subscriptionId, deadline)) return null;
        if (uncataloged) {
            // 상품 ID가 없으면 같은 구독을 다시 식별할 수 없으므로 무료로 확정하지 않고 확인 실패로 남긴다.
            requiredText(node, "product_id", 255);
            log.warn(
                    "구독 카탈로그에 없는 Pro 상품을 구매 당시 정보로 유지합니다: environment={}, store={}, productId={}",
                    environment,
                    store,
                    productId);
        }
        JsonNode embedded = node.get("product");
        if (!uncataloged && embedded != null && embedded.isObject()) {
            if (!product.revenuecatProductId().equals(requiredText(embedded, "id", 255))
                    || !product.storeIdentifier().equals(requiredText(embedded, "store_identifier", 255))
                    || !product.appId().equals(requiredText(embedded, "app_id", 255))) throw failed("PRODUCT_MISMATCH");
        }
        String status = normalized(requiredText(node, "status", 48));
        String renewal = normalized(requiredText(node, "auto_renewal_status", 48));
        JsonNode access = node.get("gives_access");
        if (access == null || !access.isBoolean()) throw failed("INVALID_ACCESS_FLAG");
        boolean givesAccess = access.booleanValue();
        Instant currentPeriodEnd = optionalInstant(node, "current_period_ends_at");
        Instant accessEnd = optionalInstant(node, "ends_at");
        Instant fetchedAt = clock.instant();
        Instant verifiedUntil = null;
        if (givesAccess) {
            if ("IN_GRACE_PERIOD".equals(status)) {
                // v2에는 확정 grace 종료 필드가 없다. 청구 만료를 늘리지 않고 제한된 확인 lease만 기록한다.
                verifiedUntil = fetchedAt.plus(Duration.ofMinutes(15));
            } else if (accessEnd == null
                    || !fetchedAt.isBefore(accessEnd)
                    || currentPeriodEnd != null && accessEnd.isBefore(currentPeriodEnd)) {
                throw failed("ACCESS_BOUND_UNVERIFIED");
            }
        }
        return new SubscriptionSnapshot(
                subscriptionId,
                customerId,
                productId,
                uncataloged ? null : product.storeIdentifier(),
                uncataloged ? null : product.plan().name(),
                store,
                status,
                givesAccess,
                renewal,
                currentPeriodEnd,
                accessEnd,
                verifiedUntil,
                managementUrl(optionalText(node, "management_url"), store),
                fetchedAt);
    }

    private boolean hasPro(JsonNode entitlements, String subscriptionId, Instant deadline) {
        String expectedPath = "/v2/projects/" + revenueCatProperties.projectId() + "/subscriptions/" + subscriptionId
                + "/entitlements";
        JsonNode response = entitlements;
        boolean found = false;
        Set<String> seen = new HashSet<>();
        for (int count = 0; count < revenueCatProperties.maxPages(); count++) {
            for (JsonNode entitlement : items(response)) {
                if (revenueCatProperties.proEntitlementId().equals(optionalText(entitlement, "id"))
                        && "pro".equals(optionalText(entitlement, "lookup_key"))) found = true;
            }
            String page = optionalText(response, "next_page");
            if (page == null) return found;
            if (!seen.add(page)) throw failed("PAGE_CYCLE");
            response = fetchPage(page, expectedPath, deadline);
        }
        throw failed("ENTITLEMENT_PAGE_LIMIT");
    }

    private JsonNode fetchPage(String page, String expectedPath, Instant deadline) {
        checkDeadline(deadline);
        URI uri = trustedPage(page, expectedPath);
        try {
            return restClient
                    .get()
                    .uri(uri)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + revenueCatProperties.apiKey())
                    .exchange((request, response) -> {
                        checkDeadline(deadline);
                        int status = response.getStatusCode().value();
                        if (status != 200) {
                            // redirect·잘못된 project/key·customer 누락 모두 정상 empty로 적용하지 않는다.
                            throw new SubscriptionVerificationException(
                                    status == 404 ? "RESOURCE_MISSING_UNVERIFIED" : "PROVIDER_HTTP_" + status,
                                    status == 429 ? retryAfter(response.getHeaders()) : null);
                        }
                        if (response.getHeaders().getContentLength() > MAX_RESPONSE_BYTES)
                            throw failed("RESPONSE_SIZE_LIMIT");
                        byte[] bytes = readResponse(response.getBody(), deadline);
                        JsonNode parsed = objectMapper.readTree(bytes);
                        checkDeadline(deadline);
                        return parsed;
                    });
        } catch (JacksonException exception) {
            throw failed("INVALID_PROVIDER_JSON");
        } catch (RestClientException exception) {
            throw failed("PROVIDER_TRANSPORT");
        }
    }

    /** readNBytes는 내부 루프 사이에 시한을 검사할 수 없어 쓰지 않는다. 매 socket read 전후에 확인한다. */
    private byte[] readResponse(InputStream input, Instant deadline) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[8192];
        int total = 0;
        while (true) {
            checkDeadline(deadline);
            int read = input.read(buffer);
            checkDeadline(deadline);
            if (read == -1) return bytes.toByteArray();
            if (read == 0) continue;
            total += read;
            if (total > MAX_RESPONSE_BYTES) throw failed("RESPONSE_SIZE_LIMIT");
            bytes.write(buffer, 0, read);
        }
    }

    private void checkDeadline(Instant deadline) {
        if (!clock.instant().isBefore(deadline)) throw failed("OPERATION_DEADLINE");
    }

    private Duration retryAfter(HttpHeaders headers) {
        try {
            return Duration.ofSeconds(
                    Math.min(21600, Math.max(1, Long.parseLong(headers.getFirst(HttpHeaders.RETRY_AFTER)))));
        } catch (RuntimeException ignored) {
            return null; /* malformed provider header uses bounded default backoff */
        }
    }

    private URI trustedPage(String value, String expectedPath) {
        try {
            if (value.length() > 5000 || value.indexOf('\\') >= 0) throw failed("UNTRUSTED_PAGE");
            URI supplied = URI.create(value);
            URI uri = URI.create("https://api.revenuecat.com").resolve(supplied);
            if (!"https".equals(uri.getScheme())
                    || !"api.revenuecat.com".equals(uri.getHost())
                    || uri.getUserInfo() != null
                    || uri.getPort() != -1
                    || uri.getFragment() != null
                    || !expectedPath.equals(uri.getRawPath())
                    || !expectedPath.equals(uri.normalize().getRawPath())) throw failed("UNTRUSTED_PAGE");
            return uri;
        } catch (IllegalArgumentException exception) {
            throw failed("UNTRUSTED_PAGE");
        }
    }

    private Iterable<JsonNode> items(JsonNode response) {
        if (response == null || !response.isObject() || !response.path("items").isArray())
            throw failed("INCOMPLETE_LIST");
        JsonNode next = response.get("next_page");
        if (next != null && !next.isNull() && !next.isString()) throw failed("INVALID_PAGE");
        return response.path("items");
    }

    private static String requiredText(JsonNode node, String field, int maxLength) {
        String value = optionalText(node, field);
        if (value == null || value.length() > maxLength) throw failed("INVALID_" + field.toUpperCase(Locale.ROOT));
        return value;
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isString() || value.stringValue().isBlank())
            throw failed("INVALID_" + field.toUpperCase(Locale.ROOT));
        return value.stringValue();
    }

    private static Instant optionalInstant(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToLong())
            throw failed("INVALID_" + field.toUpperCase(Locale.ROOT));
        try {
            return Instant.ofEpochMilli(value.longValue());
        } catch (RuntimeException exception) {
            throw failed("INVALID_TIMESTAMP");
        }
    }

    private static UUID uuid(String text) {
        try {
            UUID uuid = UUID.fromString(text);
            if (!uuid.toString().equalsIgnoreCase(text)) throw failed("INVALID_CUSTOMER_ID");
            return uuid;
        } catch (IllegalArgumentException exception) {
            throw failed("INVALID_CUSTOMER_ID");
        }
    }

    private static String normalized(String value) {
        return value.toUpperCase(Locale.ROOT);
    }

    private static String managementUrl(String value, String store) {
        if (value == null) return null;
        try {
            URI uri = URI.create(value);
            boolean knownHost = "PLAY_STORE".equals(store)
                    ? "play.google.com".equals(uri.getHost())
                    : "APP_STORE".equals(store)
                            && List.of("apps.apple.com", "itunes.apple.com").contains(uri.getHost());
            return value.length() <= 2048 && "https".equals(uri.getScheme()) && uri.getUserInfo() == null && knownHost
                    ? value
                    : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static SubscriptionVerificationException failed(String code) {
        return new SubscriptionVerificationException(code);
    }
}
