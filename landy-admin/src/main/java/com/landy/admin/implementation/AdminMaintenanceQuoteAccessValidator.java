package com.landy.admin.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceOwnerQueryRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestOperationRepository;

/** 관리자가 조회할 견적의 제출 상태와 소유자 활성 여부를 검증한다. 쓰기는 수행하지 않는다. */
@Component
@RequiredArgsConstructor
public class AdminMaintenanceQuoteAccessValidator {

    private final AdminMaintenanceRequestOperationRepository adminMaintenanceRequestOperationRepository;
    private final AdminMaintenanceQuoteOperationRepository adminMaintenanceQuoteOperationRepository;
    private final AdminMaintenanceOwnerQueryRepository adminMaintenanceOwnerQueryRepository;

    /** 정정 이력을 읽기 전에 견적·요청이 삭제되지 않았고 요청이 제출되었으며 소유자가 탈퇴하지 않았는지 확인한다. */
    public void requireVisible(Long quoteId) {
        AdminMaintenanceQuoteOperation quote = adminMaintenanceQuoteOperationRepository
                .findByQuoteIdAndDeletedAtIsNull(quoteId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.MAINTENANCE_QUOTE_NOT_FOUND));
        AdminMaintenanceRequestOperation request = adminMaintenanceRequestOperationRepository
                .findByRequestIdAndDeletedAtIsNull(quote.getRequestId())
                .orElseThrow(() -> AdminException.of(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
        if (request.getStatus() == AdminMaintenanceRequestStatus.DRAFT
                || !adminMaintenanceOwnerQueryRepository.existsByUserIdAndDeletedAtIsNull(request.getUserId()))
            throw AdminException.of(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND);
    }
}
