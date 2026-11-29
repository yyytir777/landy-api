package com.landy.apis.subscription.presentation;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.subscription.application.SubscriptionUseCase;
import com.landy.usecases.subscription.application.dto.SubscriptionIdentityResponse;
import com.landy.usecases.subscription.application.dto.SubscriptionResponse;
import com.landy.usecases.subscription.application.dto.SubscriptionSyncResult;
import com.landy.web.auth.presentation.Auth;

/** 요청 본문으로 혜택이나 타인 UUID를 받지 않고 인증된 계정만 조회·동기화한다. */
@RestController
@RequestMapping("/v1/me/subscription")
@RequiredArgsConstructor
public class SubscriptionController {

    private final SubscriptionUseCase subscriptionUseCase;

    @GetMapping("/identity")
    public SubscriptionIdentityResponse getIdentity(@Auth Long userId) {
        return subscriptionUseCase.getIdentity(userId);
    }

    @GetMapping
    public SubscriptionResponse getSubscription(@Auth Long userId) {
        return subscriptionUseCase.getSubscription(userId);
    }

    @PostMapping("/sync")
    public ResponseEntity<SubscriptionResponse> synchronize(
            @Auth Long userId, @RequestHeader(value = "Idempotency-Key", required = false) String requestKey) {
        SubscriptionSyncResult result = subscriptionUseCase.synchronize(userId, requestKey);
        if (result.pending()) {
            return ResponseEntity.accepted().header("Retry-After", "3").body(result.subscription());
        }
        return ResponseEntity.ok(result.subscription());
    }
}
