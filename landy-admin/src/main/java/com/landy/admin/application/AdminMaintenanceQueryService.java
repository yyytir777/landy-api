package com.landy.admin.application;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminMaintenanceDetail;
import com.landy.admin.application.dto.AdminMaintenanceListResponse;
import com.landy.admin.application.dto.AdminMaintenanceQuoteCorrectionListResponse;
import com.landy.admin.domain.type.AdminMaintenanceCategory;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.implementation.AdminMaintenanceCorrectionReader;
import com.landy.admin.implementation.AdminMaintenanceDetailReader;
import com.landy.admin.implementation.AdminMaintenanceListReader;
import com.landy.admin.implementation.AdminMaintenancePaging;
import com.landy.admin.implementation.AdminMaintenanceQuoteAccessValidator;

/**
 * 관리자 전용 조회 모델을 조립하며 비공개 운영 정보는 임대인 DTO에 포함하지 않는다.
 * 하나의 DB 스냅샷에서 필터링한 목록·전체 개수·요청 상태·하위 견적 정보의 일관성을 유지한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class AdminMaintenanceQueryService {

    private final AdminMaintenanceDetailReader adminMaintenanceDetailReader;
    private final AdminMaintenanceListReader adminMaintenanceListReader;
    private final AdminMaintenanceQuoteAccessValidator adminMaintenanceQuoteAccessValidator;
    private final AdminMaintenanceCorrectionReader adminMaintenanceCorrectionReader;

    /** 반려 후에도 정정 이력은 제공하지만 삭제된 요청과 탈퇴한 소유자의 이력은 숨긴다. */
    public AdminMaintenanceQuoteCorrectionListResponse listCorrections(Long quoteId, int page, int size) {
        AdminMaintenancePaging.validate(page, size);
        adminMaintenanceQuoteAccessValidator.requireVisible(quoteId);
        return adminMaintenanceCorrectionReader.list(quoteId, page, size);
    }

    /** 유지보수 요청의 공개 정보에 관리자용 연락처·운영 이력과 준비된 사진을 더해 검토 화면을 구성한다. */
    public AdminMaintenanceDetail detail(Long requestId) {
        return adminMaintenanceDetailReader.detail(requestId);
    }

    /**
     * 공개 응답과 같은 현재 처리 상태로 필터링하므로 기한이 지난 대기·지연 작업은 제외한다. EXISTS 조건으로 요청 중복을 방지하고
     * 응답과 동일한 실효 기한을 적용한다.
     */
    public AdminMaintenanceListResponse list(
            AdminMaintenanceRequestStatus status,
            AdminMaintenanceQuoteStatus quoteStatus,
            AdminMaintenanceProcessingStatus processingStatus,
            AdminMaintenanceProcessingStatus vendorProcessingStatus,
            AdminMaintenanceCategory category,
            LocalDateTime from,
            LocalDateTime to,
            int page,
            int size) {
        return adminMaintenanceListReader.list(
                status, quoteStatus, processingStatus, vendorProcessingStatus, category, from, to, page, size);
    }
}
