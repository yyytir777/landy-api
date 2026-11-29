package com.landy.admin.implementation;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

import com.landy.admin.application.dto.AdminMaintenanceCounts;
import com.landy.admin.application.dto.AdminMaintenancePhotoResponse;
import com.landy.admin.application.dto.AdminMaintenanceQuoteDetail;
import com.landy.admin.application.dto.AdminMaintenanceRequestInfo;
import com.landy.admin.domain.entity.AdminMaintenancePhoto;
import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;

/**
 * 관리자 목록·상세 응답을 조립하며 조회 시각의 표시 상태를 계산한다. 저장 상태는 바꾸지 않는다.
 *
 * <p>만료 배치가 아직 저장하지 않았어도 기한이 지난 요청은 마감으로 보이고, 마감된 요청의 처리 정보와 미회신 견적의 대기 상태는
 * 숨긴다. 목록 필터({@link AdminMaintenanceListReader})도 같은 판정(기한 도달 = 마감)을 쓰므로 한쪽만 바꾸면 필터와 표시가 어긋난다.
 */
public final class AdminMaintenanceResponseAssembler {

    private AdminMaintenanceResponseAssembler() {}

    /** 첨부 목록에 필요한 메타데이터만 조립하고 저장소 키나 접근 URL은 노출하지 않는다. */
    public static AdminMaintenancePhotoResponse photo(AdminMaintenancePhoto photo) {
        return new AdminMaintenancePhotoResponse(
                photo.getPhotoId(), photo.getContentType(), photo.getSizeBytes(), photo.getCreatedAt());
    }

    /** 만료 저장이 아직 실행되지 않았어도 기한이 지났으면 화면에는 마감 상태를 반환한다. */
    public static AdminMaintenanceRequestStatus status(AdminMaintenanceRequestOperation request, LocalDateTime now) {
        return request.getStatus() == AdminMaintenanceRequestStatus.CLOSED || request.isDeadlineReached(now)
                ? AdminMaintenanceRequestStatus.CLOSED
                : request.getStatus();
    }

    /** 이미 저장된 마감 사유를 우선하고 미반영 만료는 기한 종료로 표시한다. 진행 중 요청은 사유가 없다. */
    public static AdminMaintenanceCloseReason reason(AdminMaintenanceRequestOperation request, LocalDateTime now) {
        return request.getStatus() == AdminMaintenanceRequestStatus.CLOSED
                ? request.getCloseReason()
                : request.isDeadlineReached(now) ? AdminMaintenanceCloseReason.DEADLINE : null;
    }

    /** 만료 작업이 종료 상태를 저장하기 전에도 기한이 지났으면 이전 처리 정보를 노출하지 않는다. 반려는 계속 보인다. */
    public static AdminMaintenanceProcessingStatus processingStatus(
            AdminMaintenanceRequestOperation request, LocalDateTime now) {
        if (request.isRejected()) return AdminMaintenanceProcessingStatus.REJECTED;
        if (status(request, now) == AdminMaintenanceRequestStatus.CLOSED
                || request.getStatus() == AdminMaintenanceRequestStatus.DRAFT) return null;
        return request.getProcessingStatus() == null
                ? AdminMaintenanceProcessingStatus.WAITING
                : request.getProcessingStatus();
    }

    /** 반려 여부를 우선 반영하고 처리 중인 견적에만 운영 처리 상태를 노출한다. 저장값이 없으면 대기로 표시한다. */
    public static AdminMaintenanceProcessingStatus processingStatus(
            AdminMaintenanceRequestOperation request, AdminMaintenanceQuoteOperation quote, LocalDateTime now) {
        if (quote.isRejected()) return AdminMaintenanceProcessingStatus.REJECTED;
        AdminMaintenanceQuoteStatus displayedStatus = quoteStatus(request, quote, now);
        if (displayedStatus != AdminMaintenanceQuoteStatus.PENDING_DISPATCH
                && displayedStatus != AdminMaintenanceQuoteStatus.WAITING) return null;
        return quote.getProcessingStatus() == null
                ? AdminMaintenanceProcessingStatus.WAITING
                : quote.getProcessingStatus();
    }

    /** 현재 시각의 마감 상태·사유와 노출 가능한 처리 정보를 계산해 요청 상세를 조립한다. */
    public static AdminMaintenanceRequestInfo request(AdminMaintenanceRequestOperation request, LocalDateTime now) {
        LocalDateTime closedAt = request.getClosedAt() != null
                ? request.getClosedAt()
                : request.isDeadlineReached(now) ? request.getClosesAt() : null;
        AdminMaintenanceProcessingStatus processingStatus = processingStatus(request, now);
        return new AdminMaintenanceRequestInfo(
                request.getRequestId(),
                request.getPropertyId(),
                request.getCategory(),
                request.getDescription(),
                request.getAddressSnapshot(),
                request.getLatitude(),
                request.getLongitude(),
                request.getLocationDetail(),
                request.getPreferredTiming(),
                request.getDraftVendorIds(),
                status(request, now),
                request.getSubmittedAt(),
                request.getCollectionStartedAt(),
                request.getClosesAt(),
                closedAt,
                reason(request, now),
                request.getCreatedAt(),
                processingStatus,
                processingStatus == null ? null : request.getProcessingReason(),
                processingStatus == null ? null : request.getProcessingUpdatedAt());
    }

    /** 요청이 닫혔으면 아직 미응답인 견적을 마감 사유에 맞게 종료 상태로 표시한다. */
    public static AdminMaintenanceQuoteStatus quoteStatus(
            AdminMaintenanceRequestOperation request, AdminMaintenanceQuoteOperation quote, LocalDateTime now) {
        if ((quote.getStatus() == AdminMaintenanceQuoteStatus.PENDING_DISPATCH
                        || quote.getStatus() == AdminMaintenanceQuoteStatus.WAITING)
                && status(request, now) == AdminMaintenanceRequestStatus.CLOSED)
            return reason(request, now) == AdminMaintenanceCloseReason.DEADLINE
                    ? AdminMaintenanceQuoteStatus.EXPIRED
                    : AdminMaintenanceQuoteStatus.CLOSED;
        return quote.getStatus();
    }

    /** 포함 여부가 확인된 범위 견적만 출장비·재료비를 합산하고, 현재 상태와 처리 정보를 견적 공개 값에 담는다. */
    public static AdminMaintenanceQuoteDetail quote(
            AdminMaintenanceRequestOperation request, AdminMaintenanceQuoteOperation quote, LocalDateTime now) {
        boolean hasTotalAmount = quote.getQuoteType() == AdminMaintenanceQuoteType.RANGE
                && quote.getTravelFeeIncluded() != null
                && quote.getMaterialsFeeIncluded() != null;
        Long minimumTotalAmount = hasTotalAmount
                ? quote.getMinAmount()
                        + (quote.getTravelFeeIncluded() ? 0 : quote.getTravelFeeMin())
                        + (quote.getMaterialsFeeIncluded() ? 0 : quote.getMaterialsFeeMin())
                : null;
        Long maximumTotalAmount = hasTotalAmount
                ? quote.getMaxAmount()
                        + (quote.getTravelFeeIncluded() ? 0 : quote.getTravelFeeMax())
                        + (quote.getMaterialsFeeIncluded() ? 0 : quote.getMaterialsFeeMax())
                : null;
        AdminMaintenanceProcessingStatus processingStatus = processingStatus(request, quote, now);
        return new AdminMaintenanceQuoteDetail(
                quote.getQuoteId(),
                quote.getRequestId(),
                quote.getVendorId(),
                quote.getVendorNameSnapshot(),
                quoteStatus(request, quote, now),
                quote.getQuoteType(),
                quote.getMinAmount(),
                quote.getMaxAmount(),
                quote.getTravelFeeIncluded(),
                quote.getTravelFeeMin(),
                quote.getTravelFeeMax(),
                quote.getMaterialsFeeIncluded(),
                quote.getMaterialsFeeMin(),
                quote.getMaterialsFeeMax(),
                minimumTotalAmount,
                maximumTotalAmount,
                quote.getAvailableDates(),
                quote.getConditions(),
                quote.getDeclineReason(),
                quote.getSentAt(),
                quote.getRespondedAt(),
                quote.getRecordedAt(),
                processingStatus,
                processingStatus == null ? null : quote.getProcessingReason(),
                processingStatus == null ? null : quote.getProcessingUpdatedAt(),
                quote.getRevision(),
                quote.getCorrectedAt());
    }

    /** 회신 시각과 견적 ID 순으로 견적 행을 정렬한다. 회신하지 않은 견적은 뒤에 둔다. */
    public static List<AdminMaintenanceQuoteOperation> sortedQuotes(List<AdminMaintenanceQuoteOperation> quotes) {
        return quotes.stream()
                .sorted(Comparator.comparing(
                                AdminMaintenanceQuoteOperation::getRespondedAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(
                                AdminMaintenanceQuoteOperation::getQuoteId,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    /** {@link #sortedQuotes} 순서로 견적 공개 값을 만든다. */
    public static List<AdminMaintenanceQuoteDetail> quotes(
            AdminMaintenanceRequestOperation request, List<AdminMaintenanceQuoteOperation> quotes, LocalDateTime now) {
        return sortedQuotes(quotes).stream()
                .map(quote -> quote(request, quote, now))
                .toList();
    }

    /**
     * 화면에 표시할 견적 상태를 기준으로 회신·금액 제시·대기·지연·반려 수를 집계한다. 만료·종료 견적은 대상 수에만 포함한다.
     */
    public static AdminMaintenanceCounts counts(List<AdminMaintenanceQuoteDetail> quoteDetails) {
        int received = 0, priced = 0, declined = 0, dispatch = 0, waiting = 0, delayed = 0, rejected = 0;
        for (AdminMaintenanceQuoteDetail quote : quoteDetails) {
            if (quote.processingStatus() == AdminMaintenanceProcessingStatus.DELAYED) delayed++;
            if (quote.processingStatus() == AdminMaintenanceProcessingStatus.REJECTED) rejected++;
            switch (quote.status()) {
                case RECEIVED -> {
                    received++;
                    if (quote.quoteType() == AdminMaintenanceQuoteType.RANGE) priced++;
                }
                case DECLINED -> declined++;
                case PENDING_DISPATCH -> dispatch++;
                case WAITING -> waiting++;
                default -> {}
            }
        }
        return new AdminMaintenanceCounts(
                quoteDetails.size(),
                received,
                priced,
                declined,
                dispatch + waiting,
                dispatch,
                waiting,
                delayed,
                rejected);
    }
}
