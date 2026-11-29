package com.landy.admin.application.dto;

import java.time.LocalDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.admin.domain.type.AdminMaintenanceCategory;
import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.type.AdminMaintenanceTiming;

/**
 * 관리자 상세의 요청 정보다. 상태·종료 사유·처리 정보는 조회 시각의 표시 값이며 나머지는 저장 값이다. 구성 요소 순서가 JSON 키
 * 순서이고 null 값은 응답에서 빠진다.
 *
 * <p>OpenAPI schema 이름은 관리자가 공개 응답 타입을 함께 쓰던 때의 이름을 유지한다.
 */
@Schema(name = "MaintenanceRequestInfo")
public record AdminMaintenanceRequestInfo(
        Long requestId,
        Long propertyId,
        AdminMaintenanceCategory category,
        String description,
        String addressSnapshot,
        Double latitude,
        Double longitude,
        String locationDetail,
        AdminMaintenanceTiming preferredTiming,
        List<Long> vendorIds,
        AdminMaintenanceRequestStatus status,
        LocalDateTime submittedAt,
        LocalDateTime collectionStartedAt,
        LocalDateTime closesAt,
        LocalDateTime closedAt,
        AdminMaintenanceCloseReason closeReason,
        LocalDateTime createdAt,
        AdminMaintenanceProcessingStatus processingStatus,
        String processingReason,
        LocalDateTime processingUpdatedAt) {}
