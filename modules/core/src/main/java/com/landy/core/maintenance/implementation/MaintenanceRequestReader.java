package com.landy.core.maintenance.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.implementation.assembler.MaintenanceResponseAssembler;
import com.landy.core.maintenance.infra.persistence.MaintenanceQuoteRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceRequestRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.dto.MaintenanceComparisonResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceCounts;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestInfo;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestSummary;

/**
 * 임대인의 조회 권한을 확인하고 저장 상태를 변경하지 않은 채 현재 시점의 상태를 계산한다.
 * 동시에 쓰기 작업이 커밋되어도 요청·견적·사진 조회는 같은 DB 스냅샷을 사용한다.
 */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class MaintenanceRequestReader {

    private final MaintenanceRequestRepository maintenanceRequestRepository;
    private final MaintenanceQuoteRepository maintenanceQuoteRepository;
    private final MaintenancePhotoManager maintenancePhotoManager;
    private final Clock clock;

    /**
     * 본인 요청의 견적·사진을 함께 읽고 현재 시각의 상태와 집계를 조립한다.
     */
    public MaintenanceRequestDetail detail(Long userId, Long requestId) {
        MaintenanceRequest request = owned(userId, requestId);
        LocalDateTime now = LocalDateTime.now(clock);
        List<MaintenanceQuote> quotes =
                maintenanceQuoteRepository.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(requestId);
        List<MaintenanceQuoteDetail> quoteDetails = MaintenanceResponseAssembler.quotes(request, quotes, now);
        MaintenanceRequestInfo requestInfo = MaintenanceResponseAssembler.request(request, now);
        MaintenanceCounts quoteCounts = MaintenanceResponseAssembler.counts(quoteDetails);
        List<MaintenancePhotoResponse> photos = maintenancePhotoManager.listReady(requestId);
        return new MaintenanceRequestDetail(requestInfo, quoteCounts, photos, quoteDetails);
    }

    /**
     * 소유권 확인을 포함한 상세 조회 결과에서 견적 비교 화면에 필요한 정보만 구성한다.
     */
    public MaintenanceComparisonResponse comparison(Long userId, Long requestId) {
        MaintenanceRequestDetail detail = detail(userId, requestId);
        return new MaintenanceComparisonResponse(
                requestId,
                detail.request().status(),
                detail.request().closesAt(),
                detail.counts(),
                detail.quotes(),
                detail.request().processingStatus(),
                detail.request().processingReason(),
                detail.request().processingUpdatedAt());
    }

    /**
     * 견적의 부모 요청 소유권을 확인한 뒤 현재 시각을 반영한 단일 견적 상세를 반환한다.
     */
    public MaintenanceQuoteDetail quote(Long userId, Long quoteId) {
        MaintenanceQuote quote = maintenanceQuoteRepository
                .findByQuoteIdAndDeletedAtIsNull(quoteId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.MAINTENANCE_QUOTE_NOT_FOUND));
        MaintenanceRequest request = owned(userId, quote.getRequestId());
        return MaintenanceResponseAssembler.quote(request, quote, LocalDateTime.now(clock));
    }
    /** 생성 시각의 역순으로 일관되게 정렬하고 현재 페이지의 견적을 한 번에 조회한다. */
    public MaintenanceRequestListResponse list(Long userId, int page, int size) {
        validatePage(page, size);
        LocalDateTime now = LocalDateTime.now(clock);
        if (((long) page - 1) * size > Integer.MAX_VALUE)
            return new MaintenanceRequestListResponse(List.of(), page, size, false);
        Slice<MaintenanceRequest> requestPage =
                maintenanceRequestRepository.findByUserIdAndDeletedAtIsNullOrderByCreatedAtDescRequestIdDesc(
                        userId, PageRequest.of(page - 1, size));
        List<Long> requestIds = requestPage.getContent().stream()
                .map(MaintenanceRequest::getRequestId)
                .toList();
        Map<Long, List<MaintenanceQuote>> quotesByRequestId;
        if (requestIds.isEmpty()) {
            quotesByRequestId = Map.of();
        } else {
            List<MaintenanceQuote> quotes =
                    maintenanceQuoteRepository.findByRequestIdInAndDeletedAtIsNullOrderByQuoteIdAsc(requestIds);
            quotesByRequestId = quotes.stream().collect(Collectors.groupingBy(MaintenanceQuote::getRequestId));
        }
        List<MaintenanceRequestSummary> requestSummaries = requestPage.getContent().stream()
                .map(request -> {
                    List<MaintenanceQuoteDetail> quoteDetails = MaintenanceResponseAssembler.quotes(
                            request, quotesByRequestId.getOrDefault(request.getRequestId(), List.of()), now);
                    return MaintenanceResponseAssembler.summary(request, quoteDetails, now);
                })
                .toList();
        return new MaintenanceRequestListResponse(requestSummaries, page, size, requestPage.hasNext());
    }

    /**
     * 공개 페이지 번호는 1 이상, 페이지 크기는 1~100만 허용해 조회 범위를 제한한다.
     */
    private static void validatePage(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
    }

    /**
     * 활성 요청을 조회하고 소유권을 확인해 다른 임대인의 상세·견적 정보 노출을 막는다.
     */
    private MaintenanceRequest owned(Long userId, Long requestId) {
        MaintenanceRequest request = maintenanceRequestRepository
                .findByRequestIdAndDeletedAtIsNull(requestId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
        if (!request.getUserId().equals(userId)) throw BusinessException.of(ErrorCode.MAINTENANCE_FORBIDDEN);
        return request;
    }
}
