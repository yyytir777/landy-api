package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.application.dto.ContractOcrArtifactPromotionTask;
import com.landy.contractocr.application.dto.ContractOcrPrefixPurgeTask;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrStorageOutboxEvent;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.domain.event.ContractOcrStorageReadyEvent;
import com.landy.contractocr.domain.type.ContractOcrStorageOperationType;
import com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrStorageOutboxRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;

/**
 * 관리자 검수 원본·draft 보존과 문서 경로 삭제를 사용자·관리자 storage outbox 파티션({@code attempt_public_id IS NULL})에 적재한다.
 *
 * <p>사용자 경로(core)와 같은 행을 서로 처리하므로 작업 키·payload·요청 순서를 core와 같게 둔다. 호출 트랜잭션과 함께 커밋되며,
 * 커밋 뒤 {@link ContractOcrStorageReadyEvent} 리스너가 즉시 처리를 깨운다. 관리자 반려는 원본을 보존하고 회원 탈퇴는 삭제를 적재한다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrStorageOutboxAppender {

    private final ContractOcrStorageOutboxRepository contractOcrStorageOutboxRepository;
    private final ContractOcrStoredDocumentRepository contractOcrStoredDocumentRepository;
    private final ObjectMapper objectMapper;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 반려된 등록용 초안과 미완료 draft·이전 worker 보존 작업을 비활성화하고 원본 전용 보존을 유지한다. 제출 때 원본 전용
     * 작업이 없던 이전 문서도 같은 형식으로 보완한다. 삭제 요청의 목적을 추정할 수 없으므로 기존 purge가 있으면 되돌리지 않는다.
     */
    public void preserveRejectedSources(UUID jobId, UUID documentId, List<ContractOcrArtifactReference> references) {
        if (contractOcrStorageOutboxRepository
                .findByOperationKeyAndDeletedAtIsNull("PURGE:" + documentId)
                .isPresent()) {
            return;
        }
        LocalDateTime retiredAt = LocalDateTime.now(clock);
        contractOcrStoredDocumentRepository
                .findByDocumentPublicIdForUpdate(documentId)
                .ifPresent(stored -> stored.retireAfterRejection(retiredAt));
        String sourceOperationKey = "PROMOTE:SOURCES:" + documentId;
        List<ContractOcrStorageOutboxEvent> promotions =
                contractOcrStorageOutboxRepository.findAllByDocumentPublicIdAndOperationTypeAndDeletedAtIsNull(
                        documentId, ContractOcrStorageOperationType.PROMOTE_ARTIFACTS);
        promotions.stream()
                .filter(event -> !sourceOperationKey.equals(event.getOperationKey()))
                .filter(event -> event.getStatus() != ContractOcrStorageOutboxStatus.SUCCEEDED)
                .forEach(event -> event.markDeleted(retiredAt));
        if (references.isEmpty()) {
            return;
        }
        if (contractOcrStorageOutboxRepository
                .findByOperationKeyAndDeletedAtIsNull(sourceOperationKey)
                .isEmpty()) {
            ContractOcrArtifactPromotionTask task =
                    new ContractOcrArtifactPromotionTask(documentId, null, 0, references);
            String payloadJson = json(task);
            ContractOcrStorageOutboxEvent event =
                    ContractOcrStorageOutboxEvent.promoteSources(jobId, documentId, payloadJson, clock.instant());
            contractOcrStorageOutboxRepository.save(event);
        }
        applicationEventPublisher.publishEvent(new ContractOcrStorageReadyEvent());
    }

    /**
     * draft revision과 함께 보존할 파일 참조(원본 포함)를 같은 작업으로 적재하고 후속 실행을 요청한다. 작업 키는 문서·revision·
     * draft checksum으로 만들며, 보존을 마친 뒤 STORING 보관본을 활성화하는 기준이 된다.
     */
    public void enqueueDraftPromotion(
            UUID documentId,
            int revision,
            ContractOcrArtifactReference draft,
            List<ContractOcrArtifactReference> references) {
        ContractOcrArtifactPromotionTask task = new ContractOcrArtifactPromotionTask(documentId, draft, 0, references);
        String draftChecksum = draft.checksumSha256();
        String payloadJson = json(task);
        ContractOcrStorageOutboxEvent event = ContractOcrStorageOutboxEvent.promoteDraft(
                documentId, revision, draftChecksum, payloadJson, clock.instant());
        contractOcrStorageOutboxRepository.save(event);
        applicationEventPublisher.publishEvent(new ContractOcrStorageReadyEvent());
    }

    /**
     * 보존 대기 작업을 중단하고 문서 경로 삭제를 적재한다. 보관 행을 삭제 여부와 무관하게 잠가 삭제 중으로 바꾸고, 이 문서의
     * 모든 보존 작업(이전 worker 실행 작업 포함)을 삭제 표시한다. 기존 미완료 삭제는 즉시 재시도 가능하게 하되 완료된 삭제는
     * 되돌리지 않는다.
     */
    public void enqueuePurge(UUID documentId, String prefix) {
        Optional<ContractOcrStoredDocument> storedDocument =
                contractOcrStoredDocumentRepository.findByDocumentPublicIdForUpdate(documentId);
        storedDocument.ifPresent(ContractOcrStoredDocument::beginDeletionAfterDecision);
        // 대기 중 승격을 끊어, purge가 버전을 물리 삭제한 뒤 승격이 재시도되며 404로 영구 실패-재시도하는 경합을 막는다.
        List<ContractOcrStorageOutboxEvent> promotionEvents =
                contractOcrStorageOutboxRepository.findAllByDocumentPublicIdAndOperationTypeAndDeletedAtIsNull(
                        documentId, ContractOcrStorageOperationType.PROMOTE_ARTIFACTS);
        promotionEvents.forEach(event -> event.markDeleted(LocalDateTime.now(clock)));
        String operationKey = "PURGE:" + documentId;
        Optional<ContractOcrStorageOutboxEvent> existing =
                contractOcrStorageOutboxRepository.findByOperationKeyAndDeletedAtIsNull(operationKey);
        if (existing.isPresent()) {
            // 완료 건은 그대로 두고, 실패했거나 대기 중인 기존 outbox만 즉시 재시도 가능하게 만든다.
            existing.get().requeue(clock.instant());
            applicationEventPublisher.publishEvent(new ContractOcrStorageReadyEvent());
            return;
        }
        ContractOcrPrefixPurgeTask task = new ContractOcrPrefixPurgeTask(documentId, prefix);
        String payloadJson = json(task);
        ContractOcrStorageOutboxEvent event =
                ContractOcrStorageOutboxEvent.purge(documentId, payloadJson, clock.instant());
        contractOcrStorageOutboxRepository.save(event);
        applicationEventPublisher.publishEvent(new ContractOcrStorageReadyEvent());
    }

    /** 파일 작업 입력을 outbox에 보관할 JSON으로 만들고 직렬화 실패는 저장 트랜잭션에 전달한다. */
    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("계약서 storage outbox payload를 직렬화할 수 없습니다.", exception);
        }
    }
}
