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
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;

/** 부모 잠금 아래 실제 전달·회신 사실을 기록하고 필요한 마감을 반영한다. 반려된 요청의 추가 기록은 차단한다. */
@Component
@RequiredArgsConstructor
@Transactional
public class AdminMaintenanceQuoteRecorder {

    private final AdminMaintenanceOperationTargetLoader adminMaintenanceOperationTargetLoader;
    private final AdminMaintenanceQuoteOperationRepository adminMaintenanceQuoteOperationRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 첫 실제 전달부터 48시간의 모집 기한을 시작하며, 운영자가 더 늦게 정한 기한은 유지한다. */
    public Long recordDelivery(
            Long actorUserId, Long quoteId, LocalDateTime sentAt, MaintenanceDeliveryChannel deliveryChannel) {
        AdminMaintenanceOperationTargetLoader.LockedQuote lockedQuote =
                adminMaintenanceOperationTargetLoader.lockQuote(quoteId);
        AdminMaintenanceRequestOperation request = lockedQuote.request();
        AdminMaintenanceQuoteOperation quote = lockedQuote.quote();
        assertNotRejected(request);
        LocalDateTime now = LocalDateTime.now(clock);
        expire(request, now);
        if (quote.getSentAt() == null) {
            request.startCollection(sentAt, now);
        }
        quote.recordDelivery(sentAt, deliveryChannel, actorUserId, request.getSubmittedAt(), now);
        return request.getRequestId();
    }

    /** 기한 안에 받은 실제 회신은 요청을 재개하지 않고 종료 후에도 기록할 수 있다. */
    public Long recordResponse(Long actorUserId, Long quoteId, MaintenanceQuoteResponse response) {
        AdminMaintenanceOperationTargetLoader.LockedQuote lockedQuote =
                adminMaintenanceOperationTargetLoader.lockQuote(quoteId);
        AdminMaintenanceRequestOperation request = lockedQuote.request();
        AdminMaintenanceQuoteOperation quote = lockedQuote.quote();
        assertNotRejected(request);
        LocalDateTime now = LocalDateTime.now(clock);
        expire(request, now);
        LocalDateTime responseDeadline = request.effectiveDeadline();
        quote.recordResponse(response, actorUserId, responseDeadline, now);
        return request.getRequestId();
    }

    /**
     * 반려된 요청에는 추가 전달·회신 기록을 허용하지 않아 운영 결정이 뒤집히지 않게 한다.
     */
    private void assertNotRejected(AdminMaintenanceRequestOperation request) {
        if (request.isRejected()) {
            throw AdminException.of(AdminErrorCode.MAINTENANCE_STATE_CONFLICT);
        }
    }

    /**
     * 기한이 지난 요청을 마감하고 닫힌 요청의 미응답 견적도 종료해 전달·회신 기록 전 상태를 맞춘다. 같은 요청의 견적은 이미
     * 적재한 대상과 같은 관리자 매핑 인스턴스로 읽힌다.
     */
    private void expire(AdminMaintenanceRequestOperation request, LocalDateTime now) {
        if (request.getStatus() != AdminMaintenanceRequestStatus.CLOSED && request.isDeadlineReached(now)) {
            request.closeAtDeadline(now);
        }
        if (request.getStatus() == AdminMaintenanceRequestStatus.CLOSED) {
            List<AdminMaintenanceQuoteOperation> quotes =
                    adminMaintenanceQuoteOperationRepository.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(
                            request.getRequestId());
            quotes.forEach(quote -> quote.closeUnanswered(request.getCloseReason()));
        }
    }
}
