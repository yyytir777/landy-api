package com.landy.core.subscription.infra.revenuecat;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Component
public class RevenueCatWebhookAuthenticator {

    private final RevenueCatProperties revenueCatProperties;
    private final Clock clock;

    public RevenueCatWebhookAuthenticator(RevenueCatProperties revenueCatProperties, Clock clock) {
        this.revenueCatProperties = revenueCatProperties;
        this.clock = clock;
    }

    public void verify(String authorization, String signature, byte[] rawBody) {
        if (!revenueCatProperties.enabled()) throw BusinessException.of(ErrorCode.SUBSCRIPTION_PROVIDER_DISABLED);
        if (rawBody == null
                || rawBody.length == 0
                || rawBody.length > revenueCatProperties.webhook().maxPayloadBytes())
            throw BusinessException.of(ErrorCode.REVENUECAT_WEBHOOK_INVALID);
        if (authorization == null
                || authorization.length() > 4096
                || !MessageDigest.isEqual(
                        authorization.getBytes(StandardCharsets.UTF_8),
                        revenueCatProperties.webhook().authorization().getBytes(StandardCharsets.UTF_8)))
            throw unauthorized();
        if (signature == null || signature.length() > 512) throw unauthorized();
        Map<String, String> parts = new HashMap<>();
        for (String piece : signature.split(",")) {
            String[] pair = piece.trim().split("=", 2);
            if (pair.length != 2 || parts.putIfAbsent(pair[0], pair[1]) != null) throw unauthorized();
        }
        String timestamp = parts.get("t");
        String expected = parts.get("v1");
        if (timestamp == null || expected == null || !expected.matches("[a-fA-F0-9]{64}")) throw unauthorized();
        try {
            Instant signedAt = Instant.ofEpochSecond(Long.parseLong(timestamp));
            if (Duration.between(signedAt, clock.instant())
                            .abs()
                            .compareTo(Duration.ofSeconds(
                                    revenueCatProperties.webhook().replayToleranceSeconds()))
                    > 0) throw unauthorized();
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    revenueCatProperties.webhook().signingSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            if (!MessageDigest.isEqual(mac.doFinal(rawBody), HexFormat.of().parseHex(expected))) throw unauthorized();
        } catch (RuntimeException | GeneralSecurityException exception) {
            throw unauthorized();
        }
    }

    private BusinessException unauthorized() {
        return BusinessException.of(ErrorCode.REVENUECAT_WEBHOOK_UNAUTHORIZED);
    }
}
