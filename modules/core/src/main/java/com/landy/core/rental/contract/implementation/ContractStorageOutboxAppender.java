package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.core.rental.contract.application.dto.ContractArtifactPromotionTask;
import com.landy.core.rental.contract.application.dto.ContractPrefixPurgeTask;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractStorageOutboxEvent;
import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.domain.event.ContractStorageReadyEvent;
import com.landy.core.rental.contract.domain.type.ContractStorageOperationType;
import com.landy.core.rental.contract.infra.persistence.ContractStorageOutboxRepository;
import com.landy.core.rental.contract.infra.persistence.ContractStoredDocumentRepository;

/**
 * storage outbox payload 생성 규칙을 한 곳에서 관리한다.
 */
@Component
@RequiredArgsConstructor
public class ContractStorageOutboxAppender {

    private final ContractStorageOutboxRepository contractStorageOutboxRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final ContractStoredDocumentRepository contractStoredDocumentRepository;

    /** 검수 대기 중에도 원본을 보존하며, 거절·삭제·탈퇴는 같은 outbox의 purge로 회수한다. */
    public void enqueueSourcePromotion(UUID jobId, UUID documentId, List<ContractArtifactReference> references) {
        if (contractStorageOutboxRepository
                .findByOperationKeyAndDeletedAtIsNull("PROMOTE:SOURCES:" + documentId)
                .isEmpty()) {
            ContractArtifactPromotionTask task = new ContractArtifactPromotionTask(documentId, null, 0, references);
            String payloadJson = json(task);
            ContractStorageOutboxEvent event =
                    ContractStorageOutboxEvent.promoteSources(jobId, documentId, payloadJson, clock.instant());
            contractStorageOutboxRepository.save(event);
        }
        applicationEventPublisher.publishEvent(new ContractStorageReadyEvent());
    }

    /** 교체한 draft revision의 보존 요청을 DB 참조 변경과 함께 저장하고 후속 실행을 요청한다. */
    public void enqueueDraftPromotion(UUID documentId, int revision, ContractArtifactReference draft) {
        enqueueDraftPromotion(documentId, revision, draft, List.of(draft));
    }

    /**
     * draft revision과 함께 보존할 파일 참조(원본 포함 가능)를 같은 작업 키로 적재하고 후속 실행을 요청한다.
     * 작업 키는 문서·revision·draft checksum으로 만들며, 보존을 마친 뒤 STORING 보관본을 활성화하는 기준이 된다.
     */
    public void enqueueDraftPromotion(
            UUID documentId,
            int revision,
            ContractArtifactReference draft,
            List<ContractArtifactReference> references) {
        ContractArtifactPromotionTask task = new ContractArtifactPromotionTask(documentId, draft, 0, references);
        String draftChecksum = draft.checksumSha256();
        String payloadJson = json(task);
        ContractStorageOutboxEvent event = ContractStorageOutboxEvent.promoteDraft(
                documentId, revision, draftChecksum, payloadJson, clock.instant());
        contractStorageOutboxRepository.save(event);
        applicationEventPublisher.publishEvent(new ContractStorageReadyEvent());
    }

    /** 보존 대기 작업을 중단하고 문서 경로 삭제를 적재한다. 기존 미완료 삭제는 즉시 재시도 가능하게 하되 완료된 삭제는 되돌리지 않는다. */
    public void enqueuePurge(UUID documentId, String prefix) {
        Optional<ContractStoredDocument> storedDocument =
                contractStoredDocumentRepository.findByDocumentPublicIdForUpdate(documentId);
        storedDocument.ifPresent(ContractStoredDocument::beginDeletionAfterDecision);
        // 대기 중 승격을 끊어, purge가 버전을 물리 삭제한 뒤 승격이 재시도되며 404로 영구 실패-재시도하는 경합을 막는다.
        List<ContractStorageOutboxEvent> promotionEvents =
                contractStorageOutboxRepository.findAllByDocumentPublicIdAndOperationTypeAndDeletedAtIsNull(
                        documentId, ContractStorageOperationType.PROMOTE_ARTIFACTS);
        promotionEvents.forEach(event -> event.markDeleted(LocalDateTime.now(clock)));
        String operationKey = "PURGE:" + documentId;
        Optional<ContractStorageOutboxEvent> existing =
                contractStorageOutboxRepository.findByOperationKeyAndDeletedAtIsNull(operationKey);
        if (existing.isPresent()) {
            // 완료 건은 그대로 두고, 실패했거나 대기 중인 기존 outbox만 즉시 재시도 가능하게 만든다.
            existing.get().requeue(clock.instant());
            applicationEventPublisher.publishEvent(new ContractStorageReadyEvent());
            return;
        }
        ContractPrefixPurgeTask task = new ContractPrefixPurgeTask(documentId, prefix);
        String payloadJson = json(task);
        ContractStorageOutboxEvent event = ContractStorageOutboxEvent.purge(documentId, payloadJson, clock.instant());
        contractStorageOutboxRepository.save(event);
        applicationEventPublisher.publishEvent(new ContractStorageReadyEvent());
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
