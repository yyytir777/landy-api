package com.landy.admin.presentation;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminFcmService;
import com.landy.admin.application.dto.AdminFcmSendResponse;
import com.landy.admin.application.dto.AdminFcmTopicManagementResponse;
import com.landy.admin.presentation.dto.AdminFcmSilentPushSendRequest;
import com.landy.admin.presentation.dto.AdminFcmSubscriptionRequest;
import com.landy.admin.presentation.dto.AdminFcmTopicSendRequest;

/**
 * FCM 인프라 테스트 API. 인앱 알림·outbox에 기록되지 않는 직접 발송이다.
 * 제품 알림(기록·재시도)은 /v1/admin/notifications/** 를 사용한다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/fcm")
public class AdminFcmController {

    private final AdminFcmService adminFcmService;

    @PostMapping("/topics/{topic}")
    public ResponseEntity<AdminFcmSendResponse> sendToTopic(
            @PathVariable String topic, @Valid @RequestBody AdminFcmTopicSendRequest request) {
        AdminFcmSendResponse fcmSendResponse = adminFcmService.sendToTopic(topic, request.toCommand());
        return ResponseEntity.ok(fcmSendResponse);
    }

    @PostMapping("/topics/{topic}/silent-push")
    public ResponseEntity<AdminFcmSendResponse> sendSilentPushToTopic(
            @PathVariable String topic, @Valid @RequestBody AdminFcmSilentPushSendRequest request) {
        AdminFcmSendResponse fcmSendResponse = adminFcmService.sendSilentPushToTopic(topic, request.toCommand());
        return ResponseEntity.ok(fcmSendResponse);
    }

    @PostMapping("/silent-wakeup")
    public ResponseEntity<AdminFcmSendResponse> sendSilentWakeup() {
        AdminFcmSendResponse fcmSendResponse = adminFcmService.sendSilentWakeup();
        return ResponseEntity.ok(fcmSendResponse);
    }

    @PostMapping("/topics/{topic}/subscriptions")
    public ResponseEntity<AdminFcmTopicManagementResponse> subscribeTopic(
            @PathVariable String topic, @Valid @RequestBody AdminFcmSubscriptionRequest request) {
        AdminFcmTopicManagementResponse fcmTopicManagementResponse =
                adminFcmService.subscribeTopic(request.toCommand(), topic);
        return ResponseEntity.ok(fcmTopicManagementResponse);
    }

    @DeleteMapping("/topics/{topic}/subscriptions")
    public ResponseEntity<AdminFcmTopicManagementResponse> unsubscribeTopic(
            @PathVariable String topic, @Valid @RequestBody AdminFcmSubscriptionRequest request) {
        AdminFcmTopicManagementResponse fcmTopicManagementResponse =
                adminFcmService.unsubscribeTopic(request.toCommand(), topic);
        return ResponseEntity.ok(fcmTopicManagementResponse);
    }
}
