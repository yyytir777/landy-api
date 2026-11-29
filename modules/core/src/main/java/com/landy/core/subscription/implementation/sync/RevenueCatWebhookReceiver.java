package com.landy.core.subscription.implementation.sync;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.subscription.infra.revenuecat.RevenueCatWebhookAuthenticator;
import com.landy.core.subscription.infra.revenuecat.RevenueCatWebhookParser;

@Component
@RequiredArgsConstructor
public class RevenueCatWebhookReceiver {

    private final RevenueCatWebhookAuthenticator revenueCatWebhookAuthenticator;
    private final RevenueCatWebhookParser revenueCatWebhookParser;
    private final RevenueCatWebhookRecorder revenueCatWebhookRecorder;

    public void accept(byte[] rawBody, String authorization, String signature) {
        revenueCatWebhookAuthenticator.verify(authorization, signature, rawBody);
        revenueCatWebhookRecorder.record(revenueCatWebhookParser.parse(rawBody));
    }
}
