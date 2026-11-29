package com.landy.core.subscription.infra.revenuecat;

import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.CLOCK;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.CUSTOMER;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.NOW;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import com.landy.core.subscription.implementation.sync.IncomingSubscriptionWebhook;
import com.landy.usecases.global.exception.BusinessException;

class RevenueCatWebhookSecurityTest {
    private final RevenueCatWebhookAuthenticator authenticator =
            new RevenueCatWebhookAuthenticator(properties(), CLOCK);

    @Test
    void signatureUsesExactRawBytesIncludingUnicodeAndWhitespace() throws Exception {
        byte[] raw = "{\"설명\": \"구독\"}\n".getBytes(StandardCharsets.UTF_8);
        String signature = signature(raw, NOW.getEpochSecond());
        assertThatCode(() -> authenticator.verify("Bearer test-hook", signature, raw))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> authenticator.verify(
                        "Bearer test-hook", signature, "{\"설명\":\"구독\"}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> authenticator.verify("Bearer wrong", signature, raw))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsReplayFutureAndDuplicateTimestamp() throws Exception {
        byte[] raw = "{}".getBytes(StandardCharsets.UTF_8);
        for (long delta : new long[] {-301, 301}) {
            String signature = signature(raw, NOW.plusSeconds(delta).getEpochSecond());
            assertThatThrownBy(() -> authenticator.verify("Bearer test-hook", signature, raw))
                    .isInstanceOf(BusinessException.class);
        }
        String duplicated = signature(raw, NOW.getEpochSecond()) + ",t=" + NOW.getEpochSecond();
        assertThatThrownBy(() -> authenticator.verify("Bearer test-hook", duplicated, raw))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void parserStoresOnlyNormalizedMetadataAndSupportsNewEventTypes() {
        byte[] raw = ("{\"event\":{\"id\":\"ev_1\",\"type\":\"NEW_SUBSCRIPTION_EVENT\",\"environment\":\"PRODUCTION\","
                        + "\"app_id\":\"app_play\",\"app_user_id\":\"" + CUSTOMER
                        + "\",\"subscriber_attributes\":{\"email\":\"private@example.com\"}}}")
                .getBytes(StandardCharsets.UTF_8);
        IncomingSubscriptionWebhook event =
                new RevenueCatWebhookParser(JsonMapper.builder().build()).parse(raw);
        assertThat(event.ignored()).isFalse();
        assertThat(event.targetUuids()).containsExactly(CUSTOMER);
        assertThat(event.redactedPayload()).doesNotContain("private", "subscriber_attributes");
        assertThat(event.payloadHash()).hasSize(64);
    }

    @Test
    void transferDoesNotAuthorizeAnonymousIdentity() {
        String raw = "{\"event\":{\"id\":\"ev_transfer\",\"type\":\"TRANSFER\",\"environment\":\"PRODUCTION\","
                + "\"transferred_from\":[\"$RCAnonymousID:123\"],\"transferred_to\":[\"" + CUSTOMER + "\"]}}";
        IncomingSubscriptionWebhook event =
                new RevenueCatWebhookParser(JsonMapper.builder().build()).parse(raw.getBytes(StandardCharsets.UTF_8));
        assertThat(event.transfer()).isTrue();
        assertThat(event.targetUuids()).containsExactly(CUSTOMER);
    }

    private String signature(byte[] body, long timestamp) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-signing-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(mac.doFinal(body));
    }
}
