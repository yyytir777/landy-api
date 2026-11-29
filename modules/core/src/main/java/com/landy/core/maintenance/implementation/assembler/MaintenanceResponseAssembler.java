package com.landy.core.maintenance.implementation.assembler;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceProcessingStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteType;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.implementation.MaintenanceContractMapper;
import com.landy.usecases.maintenance.application.dto.MaintenanceCounts;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestInfo;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestSummary;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceProcessingStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteType;

/** 사용자 경로 응답을 조립하며 현재 시점의 상태를 계산한다. 저장 상태는 변경하지 않는다. */
public final class MaintenanceResponseAssembler {

    private MaintenanceResponseAssembler() {}

    /**
     * 첨부 목록에 필요한 메타데이터만 조립하고 저장소 키나 접근 URL은 노출하지 않는다.
     */
    public static MaintenancePhotoResponse photo(MaintenanceRequestPhoto photo) {
        return MaintenancePhotoResponse.of(
                photo.getPhotoId(), photo.getContentType(), photo.getSizeBytes(), photo.getCreatedAt());
    }

    /**
     * 만료 저장이 아직 실행되지 않았어도 기한이 지났으면 화면에는 마감 상태를 반환한다.
     */
    private static MaintenanceRequestStatus status(MaintenanceRequest request, LocalDateTime now) {
        return request.getStatus() == MaintenanceRequestStatus.CLOSED || request.isDeadlineReached(now)
                ? MaintenanceRequestStatus.CLOSED
                : request.getStatus();
    }

    /**
     * 이미 저장된 마감 사유를 우선하고 미반영 만료는 기한 종료로 표시한다. 진행 중 요청은 사유가 없다.
     */
    private static MaintenanceCloseReason reason(MaintenanceRequest request, LocalDateTime now) {
        return request.getStatus() == MaintenanceRequestStatus.CLOSED
                ? request.getCloseReason()
                : request.isDeadlineReached(now) ? MaintenanceCloseReason.DEADLINE : null;
    }

    /** 만료 작업이 종료 상태를 저장하기 전에도 기한이 지났으면 이전 처리 정보를 노출하지 않는다. */
    private static MaintenanceProcessingStatus processingStatus(MaintenanceRequest request, LocalDateTime now) {
        if (request.isRejected()) return MaintenanceProcessingStatus.REJECTED;
        if (status(request, now) == MaintenanceRequestStatus.CLOSED
                || request.getStatus() == MaintenanceRequestStatus.DRAFT) return null;
        return request.getProcessingStatus() == null
                ? MaintenanceProcessingStatus.WAITING
                : request.getProcessingStatus();
    }

    /**
     * 반려 여부를 우선 반영하고 처리 중인 견적에만 운영 처리 상태를 노출한다. 저장값이 없으면 대기로 표시한다.
     */
    private static MaintenanceProcessingStatus processingStatus(
            MaintenanceRequest request, MaintenanceQuote quote, LocalDateTime now) {
        if (quote.isRejected()) return MaintenanceProcessingStatus.REJECTED;
        MaintenanceQuoteStatus displayedStatus = quoteStatus(request, quote, now);
        if (displayedStatus != MaintenanceQuoteStatus.PENDING_DISPATCH
                && displayedStatus != MaintenanceQuoteStatus.WAITING) return null;
        return quote.getProcessingStatus() == null ? MaintenanceProcessingStatus.WAITING : quote.getProcessingStatus();
    }

    /**
     * 현재 시각의 마감 상태·사유와 노출 가능한 처리 정보를 계산해 요청 상세를 조립한다.
     */
    public static MaintenanceRequestInfo request(MaintenanceRequest request, LocalDateTime now) {
        MaintenanceRequestStatus requestStatus = status(request, now);
        LocalDateTime closedAt = request.getClosedAt() != null
                ? request.getClosedAt()
                : request.isDeadlineReached(now) ? request.getClosesAt() : null;
        MaintenanceCloseReason closeReason = reason(request, now);
        MaintenanceProcessingStatus requestProcessingStatus = processingStatus(request, now);
        String processingReason = processingStatus(request, now) == null ? null : request.getProcessingReason();
        LocalDateTime processingUpdatedAt =
                processingStatus(request, now) == null ? null : request.getProcessingUpdatedAt();
        return MaintenanceRequestInfo.of(
                request.getRequestId(),
                request.getPropertyId(),
                MaintenanceContractMapper.toContract(request.getCategory()),
                request.getDescription(),
                request.getAddressSnapshot(),
                request.getLatitude(),
                request.getLongitude(),
                request.getLocationDetail(),
                MaintenanceContractMapper.toContract(request.getPreferredTiming()),
                request.getDraftVendorIds(),
                MaintenanceContractMapper.toContract(requestStatus),
                request.getSubmittedAt(),
                request.getCollectionStartedAt(),
                request.getClosesAt(),
                closedAt,
                MaintenanceContractMapper.toContract(closeReason),
                request.getCreatedAt(),
                MaintenanceContractMapper.toContract(requestProcessingStatus),
                processingReason,
                processingUpdatedAt);
    }

    /**
     * 요청이 닫혔으면 아직 미응답인 견적을 마감 사유에 맞게 종료 상태로 표시한다.
     */
    private static MaintenanceQuoteStatus quoteStatus(
            MaintenanceRequest request, MaintenanceQuote quote, LocalDateTime now) {
        if ((quote.getStatus() == MaintenanceQuoteStatus.PENDING_DISPATCH
                        || quote.getStatus() == MaintenanceQuoteStatus.WAITING)
                && status(request, now) == MaintenanceRequestStatus.CLOSED)
            return reason(request, now) == MaintenanceCloseReason.DEADLINE
                    ? MaintenanceQuoteStatus.EXPIRED
                    : MaintenanceQuoteStatus.CLOSED;
        return quote.getStatus();
    }

    /**
     * 포함 여부가 확인된 범위 견적만 출장비·재료비를 합산하고, 현재 상태와 처리 정보를 상세 응답에 담는다.
     */
    public static MaintenanceQuoteDetail quote(MaintenanceRequest request, MaintenanceQuote quote, LocalDateTime now) {
        boolean hasTotalAmount = quote.getQuoteType() == MaintenanceQuoteType.RANGE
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
        MaintenanceQuoteStatus displayedQuoteStatus = quoteStatus(request, quote, now);
        MaintenanceProcessingStatus quoteProcessingStatus = processingStatus(request, quote, now);
        String processingReason = processingStatus(request, quote, now) == null ? null : quote.getProcessingReason();
        LocalDateTime processingUpdatedAt =
                processingStatus(request, quote, now) == null ? null : quote.getProcessingUpdatedAt();
        return MaintenanceQuoteDetail.of(
                quote.getQuoteId(),
                quote.getRequestId(),
                quote.getVendorId(),
                quote.getVendorNameSnapshot(),
                MaintenanceContractMapper.toContract(displayedQuoteStatus),
                MaintenanceContractMapper.toContract(quote.getQuoteType()),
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
                MaintenanceContractMapper.toContract(quoteProcessingStatus),
                processingReason,
                processingUpdatedAt,
                quote.getRevision(),
                quote.getCorrectedAt());
    }

    /**
     * 회신 시각과 견적 ID 순으로 정렬해 비교 목록을 만든다. 회신하지 않은 항목은 뒤에 둔다.
     */
    public static List<MaintenanceQuoteDetail> quotes(
            MaintenanceRequest request, List<MaintenanceQuote> quotes, LocalDateTime now) {
        return quotes.stream()
                .sorted(Comparator.comparing(
                                MaintenanceQuote::getRespondedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(MaintenanceQuote::getQuoteId, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(quote -> quote(request, quote, now))
                .toList();
    }

    /**
     * 화면에 표시할 견적 상태를 기준으로 회신·금액 제시·대기·지연·반려 수를 집계한다.
     */
    public static MaintenanceCounts counts(List<MaintenanceQuoteDetail> quoteDetails) {
        int received = 0, priced = 0, declined = 0, dispatch = 0, waiting = 0, delayed = 0, rejected = 0;
        for (MaintenanceQuoteDetail quote : quoteDetails) {
            if (quote.processingStatus() == ExternalMaintenanceProcessingStatus.DELAYED) delayed++;
            if (quote.processingStatus() == ExternalMaintenanceProcessingStatus.REJECTED) rejected++;
            switch (quote.status()) {
                case RECEIVED -> {
                    received++;
                    if (quote.quoteType() == ExternalMaintenanceQuoteType.RANGE) priced++;
                }
                case DECLINED -> declined++;
                case PENDING_DISPATCH -> dispatch++;
                case WAITING -> waiting++;
                default -> {}
            }
        }
        return MaintenanceCounts.of(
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

    /**
     * 요청의 현재 표시 상태와 견적 집계·처리 정보를 목록용 응답으로 조립한다.
     */
    public static MaintenanceRequestSummary summary(
            MaintenanceRequest request, List<MaintenanceQuoteDetail> quoteDetails, LocalDateTime now) {
        MaintenanceRequestStatus requestStatus = status(request, now);
        MaintenanceCounts quoteCounts = counts(quoteDetails);
        MaintenanceProcessingStatus requestProcessingStatus = processingStatus(request, now);
        String processingReason = processingStatus(request, now) == null ? null : request.getProcessingReason();
        LocalDateTime processingUpdatedAt =
                processingStatus(request, now) == null ? null : request.getProcessingUpdatedAt();
        return MaintenanceRequestSummary.of(
                request.getRequestId(),
                MaintenanceContractMapper.toContract(request.getCategory()),
                MaintenanceContractMapper.toContract(requestStatus),
                request.getSubmittedAt(),
                request.getClosesAt(),
                request.getCreatedAt(),
                quoteCounts,
                MaintenanceContractMapper.toContract(requestProcessingStatus),
                processingReason,
                processingUpdatedAt);
    }
}
