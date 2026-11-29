package com.landy.admin.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceOwnerQueryRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestOperationRepository;

/**
 * 운영 쓰기의 부모 잠금·제출 여부·소유자 활성 검증을 공유한다. 반려 허용 정책은 각 작업에서 결정한다.
 *
 * <p>사용자 제출·마감·탈퇴 정리도 같은 요청 행을 먼저 잠그므로 운영 기록은 이들과 직렬화된다. 이 트랜잭션은 관리자 매핑만
 * 적재해 같은 행을 다른 매핑으로 함께 고치지 않는다.
 */
@Component
@RequiredArgsConstructor
@Transactional
public class AdminMaintenanceOperationTargetLoader {

    private final AdminMaintenanceRequestOperationRepository adminMaintenanceRequestOperationRepository;
    private final AdminMaintenanceQuoteOperationRepository adminMaintenanceQuoteOperationRepository;
    private final AdminMaintenanceOwnerQueryRepository adminMaintenanceOwnerQueryRepository;

    /**
     * 제출된 요청을 잠그고 소유자가 아직 활성 상태인지 확인한다. 초안이나 탈퇴한 사용자의 요청은 운영 변경 대상에서 제외한다.
     */
    public AdminMaintenanceRequestOperation lockSubmittedRequest(Long requestId) {
        AdminMaintenanceRequestOperation request = adminMaintenanceRequestOperationRepository
                .lockActiveRequest(requestId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
        if (request.getStatus() == AdminMaintenanceRequestStatus.DRAFT
                || !adminMaintenanceOwnerQueryRepository.existsByUserIdAndDeletedAtIsNull(request.getUserId())) {
            throw AdminException.of(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND);
        }
        return request;
    }

    /** 견적 엔티티는 부모 잠금을 얻은 뒤 읽어 잠금 대기 전의 오래된 상태가 영속성 컨텍스트에 남지 않게 한다. */
    public LockedQuote lockQuote(Long quoteId) {
        Long requestId = adminMaintenanceQuoteOperationRepository
                .findRequestIdForQuoteId(quoteId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.MAINTENANCE_QUOTE_NOT_FOUND));
        AdminMaintenanceRequestOperation request = lockSubmittedRequest(requestId);
        AdminMaintenanceQuoteOperation quote = adminMaintenanceQuoteOperationRepository
                .findByQuoteIdAndDeletedAtIsNull(quoteId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.MAINTENANCE_QUOTE_NOT_FOUND));
        return new LockedQuote(request, quote);
    }

    public record LockedQuote(AdminMaintenanceRequestOperation request, AdminMaintenanceQuoteOperation quote) {}
}
