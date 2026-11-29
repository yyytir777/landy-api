package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractResultNotifications;
import com.landy.core.rental.contract.application.dto.ContractJobResult;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.event.ContractResultReadyEvent;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.domain.type.ContractJobStatus;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;

/**
 * 등록·거절·제외(사용자 제외·worker 최종 실패 포함) 트랜잭션에 참여해 문서 결정과 결과 알림 적재를 함께 확정한다.
 * 이전 버전의 미발송 결과 회수 시에는 독립 트랜잭션을 시작한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * 즉시 발송은 이 커밋 뒤 {@link ContractResultReadyEvent}의 AFTER_COMMIT 리스너가 한 번 요청한다. 적재하지 않았거나
 * 롤백되면 이벤트도 전달되지 않는다. 발송이 실패해도 알림·outbox는 남고, 다음 일일 알림 Job의
 * 발송 Step(09:00)이 회수한다.
 */
@Component
@RequiredArgsConstructor
public class ContractJobResultRecorder {

    private final ContractJobRepository contractJobRepository;
    private final ContractDocumentRepository contractDocumentRepository;
    private final ContractResultNotifications contractResultNotifications;
    private final Clock clock;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 적재한 결과를 돌려준다. 아직 적재할 때가 아니거나 모든 결과의 알림을 생략하면 {@code null}이다.
     *
     * <p>job이 COMPLETED이고 모든 document 결정이 끝났을 때만 적재한다. PENDING이 하나라도 있으면 부분 완료 결과와
     * 마커를 남기지 않는다. 저장된 안내문이 있는 반려는 문서별 알림으로 만들고 나머지만 묶음으로 집계한다.
     */
    @Transactional
    public ContractJobResult recordIfSettled(UUID jobId) {
        ContractJob job =
                contractJobRepository.findByJobPublicIdForUpdate(jobId).orElse(null);
        if (job == null || job.getStatus() != ContractJobStatus.COMPLETED || job.getResultNotifiedAt() != null) {
            return null;
        }
        List<ContractDocument> documents =
                contractDocumentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId);
        if (documents.isEmpty()
                || documents.stream()
                        .anyMatch(document -> document.getDecisionStatus() == ContractDecisionStatus.PENDING)) {
            return null;
        }
        List<ContractDocument> notificationDocuments = documents.stream()
                .filter(document -> document.getDecisionStatus() != ContractDecisionStatus.DISCARDED
                        || !document.isResultNotificationSuppressed())
                .toList();
        if (notificationDocuments.isEmpty()) {
            // 알림을 생략한 결과도 완료 표시를 남겨 미발송 결과 회수가 다시 통지하지 않게 한다.
            job.markResultNotified(clock.instant());
            return null;
        }
        List<ContractDocument> registered = notificationDocuments.stream()
                .filter(document -> document.getDecisionStatus() == ContractDecisionStatus.REGISTERED)
                .toList();
        int failedCount = (int) notificationDocuments.stream()
                .filter(document -> document.getDecisionStatus() == ContractDecisionStatus.DISCARDED)
                .count();
        List<ContractDocument> customRejections = notificationDocuments.stream()
                .filter(this::hasCustomRejectionMessage)
                .toList();
        for (ContractDocument document : customRejections) {
            contractResultNotifications.enqueueRejection(
                    job.getUserId(),
                    jobId.toString(),
                    document.getDocumentPublicId().toString(),
                    document.getRejectionNotificationMessage());
        }
        List<ContractDocument> ordinaryDocuments = notificationDocuments.stream()
                .filter(document -> !hasCustomRejectionMessage(document))
                .toList();
        if (!ordinaryDocuments.isEmpty()) {
            Long tenantId = registered.size() == 1 ? registered.get(0).getTenantId() : null;
            String documentId = ordinaryDocuments.size() == 1
                    ? ordinaryDocuments.get(0).getDocumentPublicId().toString()
                    : null;
            contractResultNotifications.enqueueResult(
                    job.getUserId(),
                    jobId.toString(),
                    registered.size(),
                    failedCount - customRejections.size(),
                    tenantId,
                    documentId);
        }
        job.markResultNotified(clock.instant());
        applicationEventPublisher.publishEvent(new ContractResultReadyEvent());
        return new ContractJobResult(registered.size(), failedCount);
    }

    /** 이미 정규화해 저장한 안내문은 반려된 문서에만 적용한다. 과거 빈 값은 기본 묶음 안내를 유지한다. */
    private boolean hasCustomRejectionMessage(ContractDocument document) {
        String notificationMessage = document.getRejectionNotificationMessage();
        return document.getDecisionStatus() == ContractDecisionStatus.DISCARDED
                && notificationMessage != null
                && !notificationMessage.isBlank();
    }
}
