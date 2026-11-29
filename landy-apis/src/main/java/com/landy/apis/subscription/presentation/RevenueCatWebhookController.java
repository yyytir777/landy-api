package com.landy.apis.subscription.presentation;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.subscription.application.SubscriptionWebhookUseCase;
import com.landy.usecases.subscription.application.dto.RevenueCatWebhookCommand;

/** JSON으로 변환하기 전 바이트를 그대로 전달해 원문 서명을 확인한다. */
@RestController
@RequiredArgsConstructor
public class RevenueCatWebhookController {

    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private final SubscriptionWebhookUseCase subscriptionWebhookUseCase;

    @PostMapping(path = "/webhooks/revenuecat", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> receive(HttpServletRequest request) throws IOException {
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            throw BusinessException.of(ErrorCode.REVENUECAT_WEBHOOK_INVALID);
        }
        subscriptionWebhookUseCase.accept(new RevenueCatWebhookCommand(
                body,
                request.getHeader(HttpHeaders.AUTHORIZATION),
                request.getHeader("X-RevenueCat-Webhook-Signature")));
        return ResponseEntity.ok().build();
    }
}
