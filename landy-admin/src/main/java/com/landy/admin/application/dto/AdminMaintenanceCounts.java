package com.landy.admin.application.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 표시 상태 기준의 업체 견적 집계다. 관리자 목록·상세 JSON의 {@code counts} 계약이며 구성 요소 순서가 키 순서다.
 *
 * <p>OpenAPI schema 이름은 관리자가 공개 응답 타입을 함께 쓰던 때의 이름을 유지한다.
 */
@Schema(name = "MaintenanceCounts")
public record AdminMaintenanceCounts(
        int targetCount,
        int receivedCount,
        int pricedQuoteCount,
        int declinedCount,
        int pendingCount,
        int pendingDispatchCount,
        int waitingCount,
        int delayedCount,
        int rejectedCount) {}
