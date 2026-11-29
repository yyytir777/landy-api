package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.dto.ContractArtifactPromotionTask;
import com.landy.core.rental.contract.application.dto.ContractPrefixPurgeTask;
import com.landy.core.rental.contract.application.dto.ContractStorageMessage;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractStorageOutboxEvent;
import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractStorageOutboxRepository;
import com.landy.core.rental.contract.infra.persistence.ContractStoredDocumentRepository;

/**
 * storage outbox의 선점과 결과 확정을 각자 짧은 트랜잭션으로 커밋한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * S3 작업은 이 커밋들 사이에서 일어난다. 객체 태깅·삭제를 먼저 끝낸 뒤 DB 상태를 확정해야, 중단되더라도 같은
 * 작업을 다시 수행하는 것으로 회복된다. 배포 전에 시작한 worker attempt의 보존 작업은 contract-ocr가 따로 선점·확정한다.
 */
@Component
@RequiredArgsConstructor
public class ContractStorageOutboxRecorder {

    private static final Duration STALE_PROCESSING = Duration.ofMinutes(15);

    private final ContractStorageOutboxRepository contractStorageOutboxRepository;
    private final ContractDocumentRepository contractDocumentRepository;
    private final ContractStoredDocumentRepository contractStoredDocumentRepository;
    private final Clock clock;

    /** 처리할 건을 PROCESSING으로 선점한다. S3 처리 후 DB 확정 전에 중단된 건과 구버전이 활성화 없이 끝낸 수동 보존 건도 다시 집는다. */
    @Transactional
    public List<ContractStorageMessage> claim(int batchSize) {
        Instant now = clock.instant();
        LocalDateTime localNow = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        // 업무 시각(available_at·last_attempted_at)은 UTC 벽시계, 갱신 시각은 엔티티 감사와 같은 Clock 시각(KST)으로 쓴다.
        LocalDateTime auditNow = LocalDateTime.now(clock);
        contractStorageOutboxRepository.recoverStaleProcessing(
                auditNow, localNow, LocalDateTime.ofInstant(now.minus(STALE_PROCESSING), ZoneOffset.UTC));
        contractStorageOutboxRepository.reopenManualPromotionsLeftStoring(localNow, auditNow);
        List<ContractStorageMessage> messages = new ArrayList<>();
        List<ContractStorageOutboxEvent> readyEvents =
                contractStorageOutboxRepository.findReadyForUpdate(localNow, PageRequest.of(0, batchSize));
        for (ContractStorageOutboxEvent event : readyEvents) {
            event.claim(now);
            messages.add(new ContractStorageMessage(
                    event.getContractStorageOutboxId(),
                    event.getOperationType(),
                    event.getPayloadJson(),
                    event.getAttempts()));
        }
        return messages;
    }

    /** S3 태깅이 끝난 뒤 draft 보존 작업이면 보존 대기 중인 같은 draft만 활성화한다. 원본 보존은 작업 성공만 기록한다. */
    @Transactional
    public void completePromotion(Long eventId, ContractArtifactPromotionTask task) {
        ContractStorageOutboxEvent event = processingEvent(eventId);
        if (task.draft() != null) {
            ContractStoredDocument stored = contractStoredDocumentRepository
                    .findByDocumentPublicIdForUpdate(task.documentId())
                    .orElse(null);
            ContractDocument document = contractDocumentRepository
                    .findByDocumentPublicIdForUpdate(task.documentId())
                    .orElse(null);
            // 삭제·탈퇴 또는 더 최신 draft가 저장됐으면 이전 보존 작업이 상태를 되돌리지 않는다.
            if (stored != null
                    && !stored.isDeleted()
                    && document != null
                    && !document.isDeleted()
                    && stored.getStatus() == ContractStoredDocumentStatus.STORING
                    && Objects.equals(stored.draftReference(), task.draft())) {
                stored.activate(task.draft(), task.warningCount());
                document.markStoredActive();
            }
        }
        // 더 최신 draft로 바뀌었어도 멱등하게 처리된 storage 작업 자체는 성공으로 종료한다.
        event.succeed(clock.instant());
    }

    /** prefix 삭제가 끝난 뒤 DB의 삭제 상태와 workflow 참조를 함께 정리한다. */
    @Transactional
    public void completePurge(Long eventId, ContractPrefixPurgeTask task) {
        ContractStorageOutboxEvent event = processingEvent(eventId);
        ContractStoredDocument stored = contractStoredDocumentRepository
                .findByDocumentPublicIdForUpdate(task.documentId())
                .orElse(null);
        if (stored != null) {
            stored.completeDeletion(LocalDateTime.now(clock));
        }
        Optional<ContractDocument> document =
                contractDocumentRepository.findByDocumentPublicIdForUpdate(task.documentId());
        document.ifPresent(ContractDocument::clearStoredDocument);
        event.succeed(clock.instant());
    }

    /** 이미 다른 경로가 상태를 옮겼으면 건드리지 않는다. */
    @Transactional
    public void recordFailure(Long eventId, String errorType, String errorMessage, Duration retryDelay) {
        ContractStorageOutboxEvent event =
                contractStorageOutboxRepository.findByIdForUpdate(eventId).orElse(null);
        if (event == null || event.isDeleted() || event.getStatus() != ContractStorageOutboxStatus.PROCESSING) {
            return;
        }
        event.fail(clock.instant(), errorType, errorMessage, clock.instant().plus(retryDelay));
    }

    /** 외부 파일 작업 결과를 적용하기 전에 outbox가 삭제되지 않은 선점 상태인지 잠금 아래에서 확인한다. */
    private ContractStorageOutboxEvent processingEvent(Long id) {
        ContractStorageOutboxEvent event =
                contractStorageOutboxRepository.findByIdForUpdate(id).orElseThrow();
        if (event.isDeleted() || event.getStatus() != ContractStorageOutboxStatus.PROCESSING) {
            throw new IllegalStateException("claim된 storage outbox만 완료할 수 있습니다.");
        }
        return event;
    }
}
