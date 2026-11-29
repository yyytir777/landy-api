package com.landy.admin.presentation;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminSubscriptionDetail;
import com.landy.admin.application.dto.AdminSubscriptionGrantSummary;
import com.landy.admin.global.auth.AdminUserId;
import com.landy.admin.implementation.AdminSubscriptionGrantWriter;
import com.landy.admin.implementation.AdminSubscriptionReader;
import com.landy.admin.implementation.AdminSubscriptionReconcileRecorder;
import com.landy.admin.presentation.dto.AdminSubscriptionGrantRequest;
import com.landy.admin.presentation.dto.AdminSubscriptionReconcileRequest;
import com.landy.admin.presentation.dto.AdminSubscriptionRevokeRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/users/{userId}/subscription")
public class AdminSubscriptionController {

    private final AdminSubscriptionReader adminSubscriptionReader;
    private final AdminSubscriptionGrantWriter adminSubscriptionGrantWriter;
    private final AdminSubscriptionReconcileRecorder adminSubscriptionReconcileRecorder;

    @GetMapping
    public ResponseEntity<AdminSubscriptionDetail> get(@PathVariable Long userId) {
        return ResponseEntity.ok(adminSubscriptionReader.read(userId));
    }

    @PostMapping("/grants")
    public ResponseEntity<AdminSubscriptionGrantSummary> grant(
            @PathVariable Long userId,
            @AdminUserId Long adminId,
            @RequestHeader(name = "Idempotency-Key", required = false) String requestKey,
            @Valid @RequestBody AdminSubscriptionGrantRequest request) {
        return ResponseEntity.ok(adminSubscriptionGrantWriter.grant(
                userId, adminId, request.permanent(), request.expiresAt(), request.reason(), requestKey));
    }

    @PostMapping("/grants/{grantId}/revoke")
    public ResponseEntity<AdminSubscriptionGrantSummary> revoke(
            @PathVariable Long userId,
            @PathVariable Long grantId,
            @AdminUserId Long adminId,
            @Valid @RequestBody AdminSubscriptionRevokeRequest request) {
        return ResponseEntity.ok(adminSubscriptionGrantWriter.revoke(userId, grantId, adminId, request.reason()));
    }

    @PostMapping("/reconcile")
    public ResponseEntity<AdminSubscriptionDetail.SyncStatus> reconcile(
            @PathVariable Long userId, @Valid @RequestBody AdminSubscriptionReconcileRequest request) {
        return ResponseEntity.accepted()
                .body(adminSubscriptionReconcileRecorder.request(userId, request.environment()));
    }
}
