package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteCorrectionHistory;
import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.vo.AdminMaintenanceValidation;
import com.landy.admin.domain.vo.MaintenanceQuoteCorrectionData;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteCorrectionRepository;

/** 기존 회신의 정정과 변경 전후 이력을 같은 트랜잭션에 저장한다. */
@Component
@RequiredArgsConstructor
@Transactional
public class AdminMaintenanceQuoteCorrectionRecorder {

    private final AdminMaintenanceOperationTargetLoader adminMaintenanceOperationTargetLoader;
    private final AdminMaintenanceQuoteCorrectionRepository adminMaintenanceQuoteCorrectionRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 부모 잠금으로 반려·회신·탈퇴와 직렬화하고, 버전 검사로 다른 관리자의 변경을 보호한다.
     * 일반 마감은 기존 사실의 정정을 막지 않으며 반려는 종료 정책을 유지한다.
     */
    public Long correct(Long actorUserId, Long quoteId, MaintenanceQuoteCorrectionData correctionData) {
        AdminMaintenanceValidation.require(actorUserId != null && actorUserId > 0 && correctionData != null);
        AdminMaintenanceOperationTargetLoader.LockedQuote lockedQuote =
                adminMaintenanceOperationTargetLoader.lockQuote(quoteId);
        AdminMaintenanceRequestOperation request = lockedQuote.request();
        Long requestId = request.getRequestId();
        if (request.isRejected()) throw AdminException.of(AdminErrorCode.MAINTENANCE_STATE_CONFLICT);
        AdminMaintenanceQuoteOperation quote = lockedQuote.quote();

        if (quote.getRevision() != correctionData.expectedRevision()) {
            // 최신 정정의 같은 입력만 재시도로 인정한다. 이전 버전의 재전송은 현재 내용을 되돌리지 않는다.
            boolean sameRetry = (long) correctionData.expectedRevision() + 1 == quote.getRevision()
                    && correctionData.response().equals(quote.responseData());
            if (sameRetry) {
                Optional<AdminMaintenanceQuoteCorrectionHistory> recordedCorrection =
                        adminMaintenanceQuoteCorrectionRepository.findByQuoteIdAndRevisionAndDeletedAtIsNull(
                                quoteId, quote.getRevision());
                sameRetry = recordedCorrection
                        .filter(correction -> correction.getReason().equals(correctionData.reason())
                                && correction.getAfterResponse().equals(correctionData.response()))
                        .isPresent();
            }
            if (!sameRetry) throw AdminException.of(AdminErrorCode.MAINTENANCE_STATE_CONFLICT);
            return requestId;
        }

        MaintenanceQuoteResponse previousResponse = quote.responseData();
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime responseDeadline = request.effectiveDeadline();
        quote.correctResponse(correctionData.response(), correctionData.expectedRevision(), responseDeadline, now);
        MaintenanceQuoteResponse correctedResponse = quote.responseData();
        AdminMaintenanceQuoteCorrectionHistory correction = AdminMaintenanceQuoteCorrectionHistory.record(
                requestId,
                quoteId,
                quote.getRevision(),
                correctionData.reason(),
                previousResponse,
                correctedResponse,
                actorUserId,
                quote.getCorrectedAt());
        adminMaintenanceQuoteCorrectionRepository.save(correction);
        return requestId;
    }
}
