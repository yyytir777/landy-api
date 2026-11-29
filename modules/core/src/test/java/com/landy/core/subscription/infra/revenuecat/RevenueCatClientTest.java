package com.landy.core.subscription.infra.revenuecat;

import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.CLOCK;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.CUSTOMER;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.NOW;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.properties;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.subscription;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpServer;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.implementation.sync.SubscriptionSnapshot;
import com.landy.core.subscription.implementation.sync.SubscriptionVerificationException;

class RevenueCatClientTest {
    private static final String PATH = "/v2/projects/proj_test/customers/" + CUSTOMER + "/subscriptions";
    private static final String URL = "https://api.revenuecat.com" + PATH + "?environment=production&limit=100";

    @Test
    void monthlyAndAnnualBothProvideSameVerifiedEntitlementWithoutComputingDuration() {
        Context test = context();
        String annual = subscription("sub_annual", "prod_annual", CUSTOMER)
                .replace("\"will_not_renew\"", "\"has_already_renewed\"")
                .replace(
                        "\"ends_at\":" + NOW.plusSeconds(3600).toEpochMilli(),
                        "\"ends_at\":" + NOW.plusSeconds(7200).toEpochMilli());
        expect(test, URL, "{\"items\":[" + subscription("sub_monthly", "prod_monthly", CUSTOMER) + "," + annual + "]}");
        List<SubscriptionSnapshot> result = fetch(test);
        assertThat(result).extracting(SubscriptionSnapshot::plan).containsExactly("MONTHLY", "ANNUAL");
        assertThat(result).allMatch(SubscriptionSnapshot::givesAccess);
        assertThat(result.getLast().currentPeriodEnd()).isEqualTo(NOW.plusSeconds(3600));
        assertThat(result.getLast().accessEnd()).isEqualTo(NOW.plusSeconds(7200));
        assertThat(result.getLast().autoRenewalStatus()).isEqualTo("HAS_ALREADY_RENEWED");
        test.server.verify();
    }

    @Test
    void readsSubscriptionAndNestedEntitlementPagesCompletely() {
        Context test = context();
        String next = PATH + "?environment=production&starting_after=sub_monthly";
        String nested = "/v2/projects/proj_test/subscriptions/sub_annual/entitlements?starting_after=entl_other";
        expect(
                test,
                URL,
                "{\"items\":[" + subscription("sub_monthly", "prod_monthly", CUSTOMER) + "],\"next_page\":\"" + next
                        + "\"}");
        String annual = subscription("sub_annual", "prod_annual", CUSTOMER)
                .replace(
                        "[{\"id\":\"entl_pro\",\"lookup_key\":\"pro\"}],\"next_page\":null",
                        "[],\"next_page\":\"" + nested + "\"");
        expect(test, "https://api.revenuecat.com" + next, "{\"items\":[" + annual + "]}");
        expect(
                test,
                "https://api.revenuecat.com" + nested,
                "{\"items\":[{\"id\":\"entl_pro\",\"lookup_key\":\"pro\"}]}");
        assertThat(fetch(test)).hasSize(2);
        test.server.verify();
    }

    @Test
    void neverSendsSecretToForeignHostOrDifferentCustomerPage() {
        for (String next : List.of(
                "https://evil.example/v2/projects/proj_test/customers/x/subscriptions",
                "/v2/projects/proj_test/customers/another/subscriptions?starting_after=x")) {
            Context test = context();
            expect(test, URL, "{\"items\":[],\"next_page\":\"" + next + "\"}");
            assertThatThrownBy(() -> fetch(test))
                    .isInstanceOf(SubscriptionVerificationException.class)
                    .hasMessage("UNTRUSTED_PAGE");
            test.server.verify();
        }
    }

    @Test
    void failedLaterPageNeverBecomesPartialSuccessOrEmptySnapshot() {
        Context test = context();
        String next = PATH + "?starting_after=sub_monthly";
        expect(
                test,
                URL,
                "{\"items\":[" + subscription("sub_monthly", "prod_monthly", CUSTOMER) + "],\"next_page\":\"" + next
                        + "\"}");
        test.server.expect(requestTo("https://api.revenuecat.com" + next)).andRespond(withServerError());
        assertThatThrownBy(() -> fetch(test)).hasMessage("PROVIDER_HTTP_500");
        test.server.verify();
    }

    @Test
    void graceUsesVerificationLeaseAndPreservesProviderBillingEnd() {
        Context test = context();
        String item = subscription("sub_monthly", "prod_monthly", CUSTOMER)
                .replace("\"active\"", "\"in_grace_period\"")
                .replace(
                        Long.toString(NOW.plusSeconds(3600).toEpochMilli()),
                        Long.toString(NOW.minusSeconds(60).toEpochMilli()));
        expect(test, URL, "{\"items\":[" + item + "]}");
        SubscriptionSnapshot snapshot = fetch(test).getFirst();
        assertThat(snapshot.accessEnd()).isEqualTo(NOW.minusSeconds(60));
        assertThat(snapshot.verifiedAccessUntil()).isEqualTo(NOW.plusSeconds(900));
    }

    @Test
    void missingNormalAccessEndDoesNotBecomePermanentOrInventedPeriod() {
        Context test = context();
        String item = subscription("sub_monthly", "prod_monthly", CUSTOMER)
                .replace("\"ends_at\":" + NOW.plusSeconds(3600).toEpochMilli(), "\"ends_at\":null");
        expect(test, URL, "{\"items\":[" + item + "]}");
        assertThatThrownBy(() -> fetch(test)).hasMessage("ACCESS_BOUND_UNVERIFIED");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    void expiredAccessBoundStaysUnverifiedUntilTheProviderConfirmsExpiry(long secondsPastExpiry) {
        Context test = context();
        Instant expiredAt = NOW.minusSeconds(secondsPastExpiry);
        String inconsistent = subscription("sub_monthly", "prod_monthly", CUSTOMER)
                .replace(Long.toString(NOW.plusSeconds(3600).toEpochMilli()), Long.toString(expiredAt.toEpochMilli()));
        String confirmed = inconsistent
                .replace("\"status\":\"active\"", "\"status\":\"expired\"")
                .replace("\"gives_access\":true", "\"gives_access\":false");
        expect(test, URL, "{\"items\":[" + inconsistent + "]}");
        expect(test, URL, "{\"items\":[" + confirmed + "]}");

        assertThatThrownBy(() -> fetch(test)).hasMessage("ACCESS_BOUND_UNVERIFIED");
        assertThat(fetch(test)).singleElement().satisfies(snapshot -> {
            assertThat(snapshot.givesAccess()).isFalse();
            assertThat(snapshot.status()).isEqualTo("EXPIRED");
            assertThat(snapshot.accessEnd()).isEqualTo(expiredAt);
            assertThat(snapshot.verifiedAccessUntil()).isNull();
        });
        test.server.verify();
    }

    @Test
    void unexpected404RequiresVerificationAndRetainsPreviousProjection() {
        Context test = context();
        test.server.expect(requestTo(URL)).andRespond(withResourceNotFound());
        assertThatThrownBy(() -> fetch(test)).hasMessage("RESOURCE_MISSING_UNVERIFIED");
    }

    @Test
    void keepsRealStoreProSubscriptionWhoseProductLeftTheCatalogWithoutGuessingItsPlan() {
        Context test = context();
        expect(test, URL, "{\"items\":[" + subscription("sub_retired", "prod_retired", CUSTOMER) + "]}");
        List<SubscriptionSnapshot> result = fetch(test);
        assertThat(result).singleElement().satisfies(snapshot -> {
            assertThat(snapshot.productId()).isEqualTo("prod_retired");
            assertThat(snapshot.givesAccess()).isTrue();
            // 요금제·SKU는 카탈로그로만 확인한다. 저장된 구독이면 구매 당시 값을 그대로 둔다.
            assertThat(snapshot.plan()).isNull();
            assertThat(snapshot.productIdentifier()).isNull();
        });
    }

    @Test
    void uncatalogedProductsAreNotProEvidenceWithoutEntitlementOrRealStore() {
        Context test = context();
        String withoutPro = subscription("sub_ad", "prod_ad_free", CUSTOMER)
                .replace(
                        "{\"id\":\"entl_pro\",\"lookup_key\":\"pro\"}",
                        "{\"id\":\"entl_ad\",\"lookup_key\":\"no_ads\"}");
        String promotional = subscription("sub_promo", "prod_promo", CUSTOMER)
                .replace("\"store\":\"play_store\"", "\"store\":\"promotional\"");
        String otherEnvironment = subscription("sub_sandbox", "prod_sandbox_only", CUSTOMER)
                .replace("\"environment\":\"production\"", "\"environment\":\"sandbox\"");
        expect(test, URL, "{\"items\":[" + withoutPro + "," + promotional + "," + otherEnvironment + "]}");
        assertThat(fetch(test)).isEmpty();
    }

    @Test
    void actualGetFactoryDoesNotFollowRedirectToAnotherResponseOrigin() throws Exception {
        AtomicInteger destinationRequests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String origin = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.LOCATION, origin + "/destination");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/destination", exchange -> {
            destinationRequests.incrementAndGet();
            byte[] body = "{\"items\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            RestClient actual = new RevenueCatConfig().revenueCatRestClient(properties());
            Integer status = actual.get()
                    .uri(origin + "/redirect")
                    .exchange((request, response) -> response.getStatusCode().value());
            assertThat(status).isEqualTo(302);
            assertThat(destinationRequests).hasValue(0);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void redirectResponseCannotBecomeSuccessfulEmptyProjection() {
        Context test = context();
        test.server
                .expect(requestTo(URL))
                .andRespond(withStatus(HttpStatus.FOUND)
                        .header(HttpHeaders.LOCATION, "https://evil.example/subscriptions")
                        .body("{\"items\":[]}")
                        .contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> fetch(test)).hasMessage("PROVIDER_HTTP_302");
        test.server.verify();
    }

    @Test
    void oversizedChunkedResponseIsRejectedBeforeJsonParsing() {
        Context test = context();
        byte[] body = new byte[RevenueCatClient.MAX_RESPONSE_BYTES + 1];
        Arrays.fill(body, (byte) ' ');
        test.server
                .expect(requestTo(URL))
                .andRespond(request -> new MockClientHttpResponse(new ByteArrayInputStream(body), HttpStatus.OK));
        assertThatThrownBy(() -> fetch(test)).hasMessage("RESPONSE_SIZE_LIMIT");
        test.server.verify();
    }

    @Test
    void partialSlowResponseChecksSharedDeadlineAfterEveryRead() {
        AtomicReference<Instant> time = new AtomicReference<>(NOW);
        AtomicInteger reads = new AtomicInteger();
        Clock advancing = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return time.get();
            }
        };
        ByteArrayInputStream slow = new ByteArrayInputStream("{\"items\":[]}".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public synchronized int read(byte[] buffer, int offset, int length) {
                int read = super.read(buffer, offset, Math.min(5, length));
                reads.incrementAndGet();
                time.updateAndGet(value -> value.plusSeconds(31));
                return read;
            }
        };
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(URL)).andRespond(request -> new MockClientHttpResponse(slow, HttpStatus.OK));
        RevenueCatClient client = new RevenueCatClient(properties(), builder.build(), advancing);
        assertThatThrownBy(() -> client.fetch(CUSTOMER, SubscriptionEnvironment.PRODUCTION, NOW.plusSeconds(60)))
                .hasMessage("OPERATION_DEADLINE");
        assertThat(reads).hasValue(2);
        server.verify();
    }

    private List<SubscriptionSnapshot> fetch(Context test) {
        return test.client.fetch(CUSTOMER, SubscriptionEnvironment.PRODUCTION, NOW.plusSeconds(60));
    }

    private Context context() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.revenuecat.com");
        return new Context(
                MockRestServiceServer.bindTo(builder).build(),
                new RevenueCatClient(properties(), builder.build(), CLOCK));
    }

    private void expect(Context test, String url, String body) {
        test.server
                .expect(requestTo(url))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-api-key"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    private record Context(MockRestServiceServer server, RevenueCatClient client) {}
}
