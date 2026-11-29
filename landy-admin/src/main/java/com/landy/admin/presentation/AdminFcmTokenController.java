package com.landy.admin.presentation;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminFcmTokenService;
import com.landy.admin.application.dto.AdminFcmSendResponse;
import com.landy.admin.presentation.dto.AdminFcmTokenTestSendRequest;
import com.landy.admin.presentation.dto.AdminUpdateSilentWakeupSubscriptionRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/fcm-tokens")
public class AdminFcmTokenController {

    private final AdminFcmTokenService adminFcmTokenService;

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deactivateFcmToken(@PathVariable Long id) {
        adminFcmTokenService.deactivateFcmToken(id);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/silent-wakeup-subscription")
    public ResponseEntity<Void> updateSilentWakeupSubscription(
            @PathVariable Long id, @Valid @RequestBody AdminUpdateSilentWakeupSubscriptionRequest request) {
        adminFcmTokenService.updateSilentWakeupSubscription(id, request.toCommand());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/test-messages")
    public ResponseEntity<AdminFcmSendResponse> sendTestMessage(
            @PathVariable Long id, @Valid @RequestBody AdminFcmTokenTestSendRequest request) {
        AdminFcmSendResponse fcmSendResponse = adminFcmTokenService.sendTestMessage(id, request.toCommand());
        return ResponseEntity.ok(fcmSendResponse);
    }

    @PostMapping("/{id}/silent-messages")
    public ResponseEntity<AdminFcmSendResponse> sendSilentMessage(@PathVariable Long id) {
        AdminFcmSendResponse fcmSendResponse = adminFcmTokenService.sendSilentMessage(id);
        return ResponseEntity.ok(fcmSendResponse);
    }
}
