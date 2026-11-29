package com.landy.contractocr.implementation;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.ContractOcrResultNotificationPort;
import com.landy.contractocr.application.dto.ContractOcrJobResult;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.domain.event.ContractOcrResultReadyEvent;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrJobStatus;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;

/**
 * 등록·거절·제외 트랜잭션에 참여해 문서 결정과 결과 알림 적재를 함께 확정한다. 미발송 결과 회수 시에는 독립 트랜잭션을 시작한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다. 즉시 발송은 이
 * 커밋 뒤 {@link ContractOcrResultReadyEvent}의 AFTER_COMMIT 리스너가 한 번 요청한다. 적재하지 않았거나 롤백되면 이벤트도
 * 전달되지 않는다. 적재 기준과 집계는 사용자 경로(core)와 같다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrJobResultRecorder {

    private final ContractOcrJobRepository contractOcrJobRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrResultNotificationPort contractOcrResultNotificationPort;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 적재한 결과를 돌려준다. 아직 적재할 때가 아니거나 모든 결과의 알림을 생략하면 {@code null}이다.
     *
     * <p>job이 COMPLETED이고 모든 문서 결정이 끝났을 때만 적재한다. PENDING이 하나라도 있으면 부분 완료 결과와 표시를 남기지
     * 않는다. 무알림 반려를 뺀 알림 대상에서 등록 1건이면 그 임차인을, 문서 1건이면 그 문서를 알림에 싣는다.
     */
    @Transactional
    public ContractOcrJobResult recordIfSettled(UUID jobId) {
        ContractOcrJob job =
                contractOcrJobRepository.findByJobPublicIdForUpdate(jobId).orElse(null);
        if (job == null || job.getStatus() != ContractOcrJobStatus.COMPLETED || job.getResultNotifiedAt() != null) {
            return null;
        }
        List<ContractOcrDocument> documents =
                contractOcrDocumentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId);
        if (documents.isEmpty()
                || documents.stream()
                        .anyMatch(document -> document.getDecisionStatus() == ContractOcrDecisionStatus.PENDING)) {
            return null;
        }
        List<ContractOcrDocument> notificationDocuments = documents.stream()
                .filter(document -> document.getDecisionStatus() != ContractOcrDecisionStatus.DISCARDED
                        || !document.isResultNotificationSuppressed())
                .toList();
        if (notificationDocuments.isEmpty()) {
            // 알림을 생략한 결과도 완료 표시를 남겨 미발송 결과 회수가 다시 통지하지 않게 한다.
            job.markResultNotified(clock.instant());
            return null;
        }
        List<ContractOcrDocument> registered = notificationDocuments.stream()
                .filter(document -> document.getDecisionStatus() == ContractOcrDecisionStatus.REGISTERED)
                .toList();
        int failedCount = (int) notificationDocuments.stream()
                .filter(document -> document.getDecisionStatus() == ContractOcrDecisionStatus.DISCARDED)
                .count();
        List<ContractOcrDocument> customRejections = notificationDocuments.stream()
                .filter(document -> document.getDecisionStatus() == ContractOcrDecisionStatus.DISCARDED
                        && document.getRejectionNotificationMessage() != null
                        && !document.getRejectionNotificationMessage().isBlank())
                .toList();
        List<ContractOcrDocument> ordinaryDocuments = notificationDocuments.stream()
                .filter(document -> document.getDecisionStatus() != ContractOcrDecisionStatus.DISCARDED
                        || document.getRejectionNotificationMessage() == null
                        || document.getRejectionNotificationMessage().isBlank())
                .toList();
        Long tenantId = registered.size() == 1 ? registered.get(0).getTenantId() : null;
        String documentId = ordinaryDocuments.size() == 1
                ? ordinaryDocuments.get(0).getDocumentPublicId().toString()
                : null;
        if (!ordinaryDocuments.isEmpty()) {
            contractOcrResultNotificationPort.enqueue(
                    job.getUserId(),
                    jobId.toString(),
                    registered.size(),
                    failedCount - customRejections.size(),
                    tenantId,
                    documentId);
        }
        for (ContractOcrDocument rejected : customRejections) {
            contractOcrResultNotificationPort.enqueueRejection(
                    job.getUserId(),
                    jobId.toString(),
                    rejected.getDocumentPublicId().toString(),
                    rejected.getRejectionNotificationMessage());
        }
        job.markResultNotified(clock.instant());
        applicationEventPublisher.publishEvent(new ContractOcrResultReadyEvent());
        return new ContractOcrJobResult(registered.size(), failedCount);
    }
}
