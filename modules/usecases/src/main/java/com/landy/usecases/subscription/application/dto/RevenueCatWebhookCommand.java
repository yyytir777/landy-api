package com.landy.usecases.subscription.application.dto;

/** 서명 검증에 필요한 파싱 전 바이트와 외부 인증 값이다. */
public record RevenueCatWebhookCommand(byte[] rawBody, String authorization, String signature) {
    public RevenueCatWebhookCommand {
        rawBody = rawBody.clone();
    }

    @Override
    public byte[] rawBody() {
        return rawBody.clone();
    }
}
