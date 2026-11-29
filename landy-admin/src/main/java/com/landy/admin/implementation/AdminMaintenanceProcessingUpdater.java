package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;

/** 부모 잠금 아래 운영 상태와 공통 기한을 변경한다. 동일 처리 입력의 재시도는 감사 정보를 보존한다. */
@Component
@RequiredArgsConstructor
@Transactional
public class AdminMaintenanceProcessingUpdater {

    private final AdminMaintenanceOperationTargetLoader adminMaintenanceOperationTargetLoader;
    private final AdminMaintenanceQuoteOperationRepository adminMaintenanceQuoteOperationRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 요청 반려 시 미회신 업체만 종료하며 기존 회신과 업체별 반려 사유는 보존한다. */
    public void changeRequest(Long actorUserId, Long requestId, MaintenanceProcessingUpdate processingUpdate) {
        AdminMaintenanceRequestOperation request =
                adminMaintenanceOperationTargetLoader.lockSubmittedRequest(requestId);
        LocalDateTime now = LocalDateTime.now(clock);
        request.changeProcessing(processingUpdate, actorUserId, now);
        if (request.isRejected()) {
            List<AdminMaintenanceQuoteOperation> quotes =
                    adminMaintenanceQuoteOperationRepository.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(
                            requestId);
            quotes.stream()
                    .filter(quote -> quote.getStatus() == AdminMaintenanceQuoteStatus.PENDING_DISPATCH
                            || quote.getStatus() == AdminMaintenanceQuoteStatus.WAITING)
                    .forEach(quote -> quote.changeProcessing(processingUpdate, actorUserId, now));
        }
    }

    /** 업체 한 곳의 지연 처리로 공통 요청 기한을 늘리되 다른 처리 상태는 변경하지 않는다. */
    public Long changeQuote(Long actorUserId, Long quoteId, MaintenanceProcessingUpdate processingUpdate) {
        AdminMaintenanceOperationTargetLoader.LockedQuote lockedQuote =
                adminMaintenanceOperationTargetLoader.lockQuote(quoteId);
        AdminMaintenanceRequestOperation request = lockedQuote.request();
        AdminMaintenanceQuoteOperation quote = lockedQuote.quote();
        LocalDateTime now = LocalDateTime.now(clock);
        boolean rejectionRetry =
                quote.isRejected() && processingUpdate.status() == AdminMaintenanceProcessingStatus.REJECTED;
        if (!rejectionRetry
                && (request.getStatus() == AdminMaintenanceRequestStatus.CLOSED || request.isDeadlineReached(now)))
            throw AdminException.of(AdminErrorCode.MAINTENANCE_STATE_CONFLICT);
        if (processingUpdate.status() == AdminMaintenanceProcessingStatus.DELAYED
                && !quote.hasSameProcessingUpdate(processingUpdate)) {
            request.extendDeadline(processingUpdate.closesAt(), now);
        }
        quote.changeProcessing(processingUpdate, actorUserId, now);
        return request.getRequestId();
    }
}
