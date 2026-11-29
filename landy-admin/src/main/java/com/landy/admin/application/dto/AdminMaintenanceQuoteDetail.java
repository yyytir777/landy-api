package com.landy.admin.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;

/**
 * 관리자 상세의 업체 견적 공개 값이다. 상태·처리 정보·합계는 조회 시각의 표시 값이며 운영자 메모·감사 정보는 감싸는
 * {@link AdminMaintenanceQuote}에만 둔다. 구성 요소 순서가 JSON 키 순서이고 null 값은 응답에서 빠진다.
 *
 * <p>OpenAPI schema 이름은 관리자가 공개 응답 타입을 함께 쓰던 때의 이름을 유지한다.
 */
@Schema(name = "MaintenanceQuoteDetail")
public record AdminMaintenanceQuoteDetail(
        Long quoteId,
        Long requestId,
        Long vendorId,
        String vendorName,
        AdminMaintenanceQuoteStatus status,
        AdminMaintenanceQuoteType quoteType,
        Long minAmount,
        Long maxAmount,
        Boolean travelFeeIncluded,
        Long travelFeeMin,
        Long travelFeeMax,
        Boolean materialsFeeIncluded,
        Long materialsFeeMin,
        Long materialsFeeMax,
        Long totalMinAmount,
        Long totalMaxAmount,
        List<LocalDate> availableDates,
        String conditions,
        String declineReason,
        LocalDateTime sentAt,
        LocalDateTime respondedAt,
        LocalDateTime recordedAt,
        AdminMaintenanceProcessingStatus processingStatus,
        String processingReason,
        LocalDateTime processingUpdatedAt,
        int revision,
        LocalDateTime correctedAt) {}
