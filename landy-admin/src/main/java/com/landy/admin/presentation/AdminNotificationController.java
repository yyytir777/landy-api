package com.landy.admin.presentation;

import java.time.LocalDate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminNotificationService;
import com.landy.admin.application.dto.AdminDispatchNotificationsResponse;
import com.landy.admin.application.dto.AdminNotificationListResponse;
import com.landy.admin.application.dto.AdminNotificationSearchCriteria;
import com.landy.admin.application.dto.AdminOutboxListResponse;
import com.landy.admin.application.dto.AdminOutboxSearchCriteria;
import com.landy.admin.application.dto.AdminSendNotificationResponse;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.implementation.AdminOperationalDisplayReader;
import com.landy.admin.presentation.dto.AdminSendNotificationRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/notifications")
public class AdminNotificationController {

    private final AdminNotificationService adminNotificationService;
    private final AdminOperationalDisplayReader displayReader;

    @GetMapping("/outbox")
    public ResponseEntity<AdminOutboxListResponse> getOutboxes(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) AdminNotificationDeliveryStatus status,
            @RequestParam(required = false) String errorCode,
            @RequestParam(required = false) Long notificationId,
            @RequestParam(required = false) Long fcmTokenId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate lastAttemptedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate lastAttemptedTo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate sentFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate sentTo,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminOutboxListResponse outboxListResponse = adminNotificationService.getOutboxes(
                userId,
                status,
                errorCode,
                new AdminOutboxSearchCriteria(
                        notificationId, fcmTokenId, lastAttemptedFrom, lastAttemptedTo, sentFrom, sentTo),
                pageable);
        return ResponseEntity.ok(displayReader.outboxes(outboxListResponse));
    }

    @GetMapping
    public ResponseEntity<AdminNotificationListResponse> getNotifications(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) AdminNotificationType type,
            @RequestParam(required = false) Boolean isRead,
            @RequestParam(required = false) Long notificationId,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetTo,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminNotificationListResponse notificationListResponse = adminNotificationService.getNotifications(
                userId,
                type,
                isRead,
                new AdminNotificationSearchCriteria(
                        notificationId, tenantId, keyword, createdFrom, createdTo, targetFrom, targetTo),
                pageable);
        return ResponseEntity.ok(displayReader.notifications(notificationListResponse));
    }

    @PostMapping("/outbox/{id}/requeue")
    public ResponseEntity<Void> requeueOutbox(@PathVariable Long id) {
        adminNotificationService.requeueOutbox(id);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/dispatch")
    public ResponseEntity<AdminDispatchNotificationsResponse> dispatch(
            @RequestParam(defaultValue = "10") @Positive int size) {
        return ResponseEntity.ok(adminNotificationService.dispatchNotifications(size));
    }

    @PostMapping("/send")
    public ResponseEntity<AdminSendNotificationResponse> sendCustom(
            @RequestBody @Valid AdminSendNotificationRequest request) {
        AdminSendNotificationResponse sendNotificationResponse =
                adminNotificationService.sendCustom(request.toCommand());
        return ResponseEntity.ok(sendNotificationResponse);
    }
}
