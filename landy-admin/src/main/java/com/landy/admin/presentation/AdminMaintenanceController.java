package com.landy.admin.presentation;

import java.time.LocalDateTime;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminMaintenanceQueryService;
import com.landy.admin.application.dto.AdminMaintenanceDetail;
import com.landy.admin.application.dto.AdminMaintenanceListResponse;
import com.landy.admin.application.dto.AdminMaintenanceQuoteCorrectionListResponse;
import com.landy.admin.domain.type.AdminMaintenanceCategory;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.global.auth.AdminUserId;
import com.landy.admin.implementation.AdminMaintenanceProcessingUpdater;
import com.landy.admin.implementation.AdminMaintenanceQuoteCorrectionRecorder;
import com.landy.admin.implementation.AdminMaintenanceQuoteRecorder;
import com.landy.admin.presentation.dto.AdminMaintenanceCorrectionRequest;
import com.landy.admin.presentation.dto.AdminMaintenanceDeliveryRequest;
import com.landy.admin.presentation.dto.AdminMaintenanceProcessingRequest;
import com.landy.admin.presentation.dto.AdminMaintenanceResponseRequest;

/** 운영 쓰기는 별도 Service 없이 관리자 잠금·검증 작업을 직접 호출하고, 반영 후 상세는 별도 조회 트랜잭션으로 다시 읽는다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin")
public class AdminMaintenanceController {

    private final AdminMaintenanceQueryService adminMaintenanceQueryService;
    private final AdminMaintenanceQuoteRecorder adminMaintenanceQuoteRecorder;
    private final AdminMaintenanceQuoteCorrectionRecorder adminMaintenanceQuoteCorrectionRecorder;
    private final AdminMaintenanceProcessingUpdater adminMaintenanceProcessingUpdater;

    @GetMapping("/maintenance-requests")
    public AdminMaintenanceListResponse list(
            @RequestParam(required = false) AdminMaintenanceRequestStatus status,
            @RequestParam(required = false) AdminMaintenanceQuoteStatus quoteStatus,
            @RequestParam(required = false) AdminMaintenanceProcessingStatus processingStatus,
            @RequestParam(required = false) AdminMaintenanceProcessingStatus vendorProcessingStatus,
            @RequestParam(required = false) AdminMaintenanceCategory category,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                    LocalDateTime submittedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                    LocalDateTime submittedTo,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return adminMaintenanceQueryService.list(
                status,
                quoteStatus,
                processingStatus,
                vendorProcessingStatus,
                category,
                submittedFrom,
                submittedTo,
                page,
                size);
    }

    @GetMapping("/maintenance-requests/{requestId}")
    public AdminMaintenanceDetail detail(@PathVariable @Positive Long requestId) {
        return adminMaintenanceQueryService.detail(requestId);
    }

    @PutMapping("/maintenance-quotes/{quoteId}/delivery")
    public AdminMaintenanceDetail delivery(
            @AdminUserId Long actor,
            @PathVariable @Positive Long quoteId,
            @Valid @RequestBody AdminMaintenanceDeliveryRequest input) {
        Long updatedRequestId =
                adminMaintenanceQuoteRecorder.recordDelivery(actor, quoteId, input.sentAt(), input.deliveryChannel());
        return adminMaintenanceQueryService.detail(updatedRequestId);
    }

    @PutMapping("/maintenance-quotes/{quoteId}/response")
    public AdminMaintenanceDetail response(
            @AdminUserId Long actor,
            @PathVariable @Positive Long quoteId,
            @Valid @RequestBody AdminMaintenanceResponseRequest input) {
        Long updatedRequestId = adminMaintenanceQuoteRecorder.recordResponse(actor, quoteId, input.toData());
        return adminMaintenanceQueryService.detail(updatedRequestId);
    }

    @PatchMapping("/maintenance-requests/{requestId}/processing")
    public AdminMaintenanceDetail requestProcessing(
            @AdminUserId Long actor,
            @PathVariable @Positive Long requestId,
            @Valid @RequestBody AdminMaintenanceProcessingRequest input) {
        adminMaintenanceProcessingUpdater.changeRequest(actor, requestId, input.toData());
        return adminMaintenanceQueryService.detail(requestId);
    }

    @PatchMapping("/maintenance-quotes/{quoteId}/processing")
    public AdminMaintenanceDetail quoteProcessing(
            @AdminUserId Long actor,
            @PathVariable @Positive Long quoteId,
            @Valid @RequestBody AdminMaintenanceProcessingRequest input) {
        Long updatedRequestId = adminMaintenanceProcessingUpdater.changeQuote(actor, quoteId, input.toData());
        return adminMaintenanceQueryService.detail(updatedRequestId);
    }

    @PostMapping("/maintenance-quotes/{quoteId}/corrections")
    public AdminMaintenanceDetail correct(
            @AdminUserId Long actor,
            @PathVariable @Positive Long quoteId,
            @Valid @RequestBody AdminMaintenanceCorrectionRequest input) {
        Long updatedRequestId = adminMaintenanceQuoteCorrectionRecorder.correct(actor, quoteId, input.toData());
        return adminMaintenanceQueryService.detail(updatedRequestId);
    }

    @GetMapping("/maintenance-quotes/{quoteId}/corrections")
    public AdminMaintenanceQuoteCorrectionListResponse corrections(
            @PathVariable @Positive Long quoteId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return adminMaintenanceQueryService.listCorrections(quoteId, page, size);
    }
}
