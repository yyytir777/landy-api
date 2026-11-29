package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminMaintenanceListResponse;
import com.landy.admin.application.dto.AdminMaintenanceSummary;
import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminMaintenanceCategory;
import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestQueryRepository;

@Component
@RequiredArgsConstructor
public class AdminMaintenanceListReader {

    private final AdminMaintenanceRequestQueryRepository adminMaintenanceRequestQueryRepository;
    private final AdminMaintenanceQuoteOperationRepository adminMaintenanceQuoteOperationRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 동일한 현재 시각으로 요청 필터와 견적 상태를 계산해 관리자 목록을 만든다. 제출 시각·ID 순서를 유지하고 범위를 벗어난 페이지에도 전체 개수는 제공한다. */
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
        AdminMaintenancePaging.validate(page, size);
        if (from != null && to != null && !from.isBefore(to))
            throw AdminException.of(AdminErrorCode.QUERY_PARAM_INVALID);
        LocalDateTime now = LocalDateTime.now(clock);
        Specification<AdminMaintenanceRequestOperation> specification =
                filter(status, quoteStatus, processingStatus, vendorProcessingStatus, category, from, to, now);
        if (((long) page - 1) * size > Integer.MAX_VALUE) {
            long totalRequests = adminMaintenanceRequestQueryRepository.count(specification);
            return new AdminMaintenanceListResponse(List.of(), page, size, totalRequests);
        }
        Page<AdminMaintenanceRequestOperation> requestPage = adminMaintenanceRequestQueryRepository.findAll(
                specification, PageRequest.of(page - 1, size, Sort.by("submittedAt", "requestId")));
        List<Long> requestIds = requestPage.getContent().stream()
                .map(AdminMaintenanceRequestOperation::getRequestId)
                .toList();
        Map<Long, List<AdminMaintenanceQuoteOperation>> quotesByRequestId = requestIds.isEmpty()
                ? Map.of()
                : adminMaintenanceQuoteOperationRepository
                        .findByRequestIdInAndDeletedAtIsNullOrderByQuoteIdAsc(requestIds)
                        .stream()
                        .collect(Collectors.groupingBy(AdminMaintenanceQuoteOperation::getRequestId));
        List<AdminMaintenanceSummary> requestSummaries = requestPage.getContent().stream()
                .map(request ->
                        summary(request, quotesByRequestId.getOrDefault(request.getRequestId(), List.of()), now))
                .toList();
        return new AdminMaintenanceListResponse(requestSummaries, page, size, requestPage.getTotalElements());
    }

    /** 요청의 표시 상태와 견적 집계·처리 정보를 목록 행으로 만든다. 처리 상태가 숨겨지면 사유와 시각도 숨긴다. */
    private AdminMaintenanceSummary summary(
            AdminMaintenanceRequestOperation request, List<AdminMaintenanceQuoteOperation> quotes, LocalDateTime now) {
        AdminMaintenanceProcessingStatus processingStatus =
                AdminMaintenanceResponseAssembler.processingStatus(request, now);
        return new AdminMaintenanceSummary(
                request.getRequestId(),
                request.getCategory(),
                AdminMaintenanceResponseAssembler.status(request, now),
                request.getSubmittedAt(),
                request.getClosesAt(),
                request.getCreatedAt(),
                AdminMaintenanceResponseAssembler.counts(
                        AdminMaintenanceResponseAssembler.quotes(request, quotes, now)),
                request.getUserId(),
                label(request.getUserId()),
                processingStatus,
                processingStatus == null ? null : request.getProcessingReason(),
                processingStatus == null ? null : request.getProcessingUpdatedAt());
    }

    /** 조회 가능한 요청 조건에 요청·업체 처리 상태와 제출 조건을 결합해 목록과 전체 개수에 같은 기준을 적용한다. */
    private Specification<AdminMaintenanceRequestOperation> filter(
            AdminMaintenanceRequestStatus status,
            AdminMaintenanceQuoteStatus quoteStatus,
            AdminMaintenanceProcessingStatus processingStatus,
            AdminMaintenanceProcessingStatus vendorProcessingStatus,
            AdminMaintenanceCategory category,
            LocalDateTime from,
            LocalDateTime to,
            LocalDateTime now) {
        return submittedActiveRequest()
                .and(requestStatusFilter(status, now))
                .and(requestProcessingFilter(processingStatus, now))
                .and(quoteStatusFilter(quoteStatus, now))
                .and(vendorProcessingFilter(vendorProcessingStatus, now))
                .and(submissionFilter(category, from, to));
    }

    /** 미제출 초안, 삭제된 요청, 탈퇴한 소유자의 요청을 운영 목록에서 제외한다. */
    private Specification<AdminMaintenanceRequestOperation> submittedActiveRequest() {
        return (requestRoot, query, builder) -> {
            Subquery<Long> ownerQuery = query.subquery(Long.class);
            Root<AdminUserAccount> userRoot = ownerQuery.from(AdminUserAccount.class);
            ownerQuery
                    .select(userRoot.get("userId"))
                    .where(
                            builder.equal(userRoot.get("userId"), requestRoot.get("userId")),
                            builder.isNull(userRoot.get("deletedAt")));
            return builder.and(
                    builder.isNull(requestRoot.get("deletedAt")),
                    builder.notEqual(requestRoot.get("status"), AdminMaintenanceRequestStatus.DRAFT),
                    builder.exists(ownerQuery));
        };
    }

    /** 분류와 제출 기간을 선택적으로 적용한다. 시작 시각은 포함하고 종료 시각은 제외한다. */
    private Specification<AdminMaintenanceRequestOperation> submissionFilter(
            AdminMaintenanceCategory category, LocalDateTime from, LocalDateTime to) {
        return (requestRoot, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (category != null) {
                predicates.add(builder.equal(requestRoot.get("category"), category));
            }
            if (from != null) {
                predicates.add(builder.greaterThanOrEqualTo(requestRoot.get("submittedAt"), from));
            }
            if (to != null) {
                predicates.add(builder.lessThan(requestRoot.get("submittedAt"), to));
            }
            return builder.and(predicates.toArray(Predicate[]::new));
        };
    }

    /** 마감 시각이 지난 요청을 저장 상태와 무관하게 실효 종료 상태로 조회해 화면 표시와 필터를 맞춘다. */
    private Specification<AdminMaintenanceRequestOperation> requestStatusFilter(
            AdminMaintenanceRequestStatus status, LocalDateTime now) {
        return (requestRoot, query, builder) -> {
            if (status == null) return builder.conjunction();
            return status == AdminMaintenanceRequestStatus.CLOSED
                    ? effectivelyClosed(requestRoot, builder, now)
                    : builder.and(
                            builder.equal(requestRoot.get("status"), status),
                            builder.not(overdue(requestRoot, builder, now)));
        };
    }

    /** 반려 기록은 유지하되 대기·지연은 아직 열린 요청에만 적용한다. 처리 상태 미기록은 대기로 간주한다. */
    private Specification<AdminMaintenanceRequestOperation> requestProcessingFilter(
            AdminMaintenanceProcessingStatus status, LocalDateTime now) {
        return (requestRoot, query, builder) -> {
            if (status == null) return builder.conjunction();
            Predicate storedStatus = builder.equal(requestRoot.get("processingStatus"), status);
            Predicate open = builder.not(effectivelyClosed(requestRoot, builder, now));
            return switch (status) {
                case REJECTED -> storedStatus;
                case DELAYED -> builder.and(open, storedStatus);
                case WAITING ->
                    builder.and(open, builder.or(storedStatus, builder.isNull(requestRoot.get("processingStatus"))));
            };
        };
    }

    // 업체 처리 상태와 견적 상태는 각각 EXISTS로 검사한다. 서로 다른 업체가 각 조건에 해당해도 포함한다.
    /** 업체 처리 상태가 일치하는 삭제되지 않은 견적의 존재로 요청을 고른다. 견적 상태 필터와는 별개여서 서로 다른 업체가 각 조건을 만족할 수 있다. */
    private Specification<AdminMaintenanceRequestOperation> vendorProcessingFilter(
            AdminMaintenanceProcessingStatus status, LocalDateTime now) {
        return (requestRoot, query, builder) -> {
            if (status == null) return builder.conjunction();
            Subquery<Long> quoteQuery = query.subquery(Long.class);
            Root<AdminMaintenanceQuoteOperation> quoteRoot = quoteQuery.from(AdminMaintenanceQuoteOperation.class);
            Predicate pending = quoteRoot
                    .get("status")
                    .in(AdminMaintenanceQuoteStatus.PENDING_DISPATCH, AdminMaintenanceQuoteStatus.WAITING);
            Predicate storedStatus = builder.equal(quoteRoot.get("processingStatus"), status);
            Predicate open = builder.not(effectivelyClosed(requestRoot, builder, now));
            Predicate effectiveStatus = switch (status) {
                case REJECTED -> storedStatus;
                case DELAYED -> builder.and(open, pending, storedStatus);
                case WAITING ->
                    builder.and(
                            open, pending, builder.or(storedStatus, builder.isNull(quoteRoot.get("processingStatus"))));
            };
            quoteQuery
                    .select(quoteRoot.get("quoteId"))
                    .where(
                            builder.equal(quoteRoot.get("requestId"), requestRoot.get("requestId")),
                            builder.isNull(quoteRoot.get("deletedAt")),
                            effectiveStatus);
            return builder.exists(quoteQuery);
        };
    }

    /** 저장된 견적 상태에 요청의 실효 종료와 종료 사유를 반영해 대기·만료·종료 필터를 공개 응답과 맞춘다. */
    private Specification<AdminMaintenanceRequestOperation> quoteStatusFilter(
            AdminMaintenanceQuoteStatus status, LocalDateTime now) {
        return (requestRoot, query, builder) -> {
            if (status == null) return builder.conjunction();
            Subquery<Long> quoteQuery = query.subquery(Long.class);
            Root<AdminMaintenanceQuoteOperation> quoteRoot = quoteQuery.from(AdminMaintenanceQuoteOperation.class);
            Predicate storedStatus = builder.equal(quoteRoot.get("status"), status);
            Predicate pending = quoteRoot
                    .get("status")
                    .in(AdminMaintenanceQuoteStatus.PENDING_DISPATCH, AdminMaintenanceQuoteStatus.WAITING);
            Predicate closed = effectivelyClosed(requestRoot, builder, now);
            Predicate deadline = builder.or(
                    builder.equal(requestRoot.get("closeReason"), AdminMaintenanceCloseReason.DEADLINE),
                    builder.and(
                            builder.notEqual(requestRoot.get("status"), AdminMaintenanceRequestStatus.CLOSED),
                            overdue(requestRoot, builder, now)));
            Predicate effectiveStatus = switch (status) {
                case PENDING_DISPATCH, WAITING -> builder.and(storedStatus, builder.not(closed));
                case EXPIRED -> builder.or(storedStatus, builder.and(pending, closed, deadline));
                case CLOSED ->
                    builder.or(
                            storedStatus,
                            builder.and(
                                    pending,
                                    closed,
                                    requestRoot
                                            .get("closeReason")
                                            .in(
                                                    AdminMaintenanceCloseReason.MANUAL,
                                                    AdminMaintenanceCloseReason.REJECTED)));
                default -> storedStatus;
            };
            quoteQuery
                    .select(quoteRoot.get("quoteId"))
                    .where(
                            builder.equal(quoteRoot.get("requestId"), requestRoot.get("requestId")),
                            builder.isNull(quoteRoot.get("deletedAt")),
                            effectiveStatus);
            return builder.exists(quoteQuery);
        };
    }

    /** 마감 시각이 존재하고 기준 시각 이하인 요청을 찾아 예약 종료가 아직 반영되지 않은 경우도 포함한다. */
    private Predicate overdue(
            Root<AdminMaintenanceRequestOperation> requestRoot, CriteriaBuilder builder, LocalDateTime now) {
        return builder.and(
                builder.isNotNull(requestRoot.get("closesAt")),
                builder.lessThanOrEqualTo(requestRoot.get("closesAt"), now));
    }

    /** DB에서 이미 종료되었거나 마감 시각이 지난 요청을 같은 종료 조건으로 취급한다. */
    private Predicate effectivelyClosed(
            Root<AdminMaintenanceRequestOperation> requestRoot, CriteriaBuilder builder, LocalDateTime now) {
        return builder.or(
                builder.equal(requestRoot.get("status"), AdminMaintenanceRequestStatus.CLOSED),
                overdue(requestRoot, builder, now));
    }

    /** 관리자 목록에서 임대인을 사용자 ID로 식별할 수 있는 표기를 만든다. */
    private String label(Long id) {
        return "임대인 #" + id;
    }
}
