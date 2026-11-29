package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrArtifactPromotionTask;
import com.landy.contractocr.application.dto.ContractOcrPrefixPurgeTask;
import com.landy.contractocr.application.dto.ContractOcrStorageMessage;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrStorageOutboxEvent;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStorageOutboxRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;

/**
 * 사용자·관리자 storage outbox 파티션의 선점과 결과 확정을 각자 짧은 트랜잭션으로 커밋한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다. S3 작업은 이
 * 커밋들 사이에서 일어난다. 객체 태깅·삭제를 먼저 끝낸 뒤 DB 상태를 확정해야, 중단되더라도 같은 작업을 다시 수행하는 것으로
 * 회복된다. 사용자 경로(core)도 같은 행을 집으므로 선점·방치 회수(15분)·재개·완료 전이·실패 기록을 core와 같게 둔다. 잠금은
 * outbox → 보관 문서 → 문서 순서다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrStorageOutboxRecorder {

    private static final Duration STALE_PROCESSING = Duration.ofMinutes(15);

    private final ContractOcrStorageOutboxRepository contractOcrStorageOutboxRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrStoredDocumentRepository contractOcrStoredDocumentRepository;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    /** 처리할 건을 PROCESSING으로 선점한다. S3 처리 후 DB 확정 전에 중단된 건과 구버전이 활성화 없이 끝낸 수동 보존 건도 다시 집는다. */
    @Transactional
    public List<ContractOcrStorageMessage> claim(int batchSize) {
        Instant now = clock.instant();
        LocalDateTime localNow = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        // 업무 시각(available_at·last_attempted_at)은 UTC 벽시계, 갱신 시각은 엔티티 감사와 같은 Clock 시각(KST)으로 쓴다.
        LocalDateTime auditNow = LocalDateTime.now(clock);
        contractOcrStorageOutboxRepository.recoverStaleProcessing(
                auditNow, localNow, LocalDateTime.ofInstant(now.minus(STALE_PROCESSING), ZoneOffset.UTC));
        contractOcrStorageOutboxRepository.reopenManualPromotionsLeftStoring(localNow, auditNow);
        List<ContractOcrStorageMessage> messages = new ArrayList<>();
        List<ContractOcrStorageOutboxEvent> readyEvents =
                contractOcrStorageOutboxRepository.findReadyForUpdate(localNow, PageRequest.of(0, batchSize));
        for (ContractOcrStorageOutboxEvent event : readyEvents) {
            event.claim(now);
            messages.add(new ContractOcrStorageMessage(
                    event.getContractStorageOutboxId(),
                    event.getOperationType(),
                    event.getPayloadJson(),
                    event.getAttempts()));
        }
        return messages;
    }

    /** S3 태깅이 끝난 뒤 draft 보존 작업이면 보존 대기 중인 같은 draft만 활성화한다. 원본 보존은 작업 성공만 기록한다. */
    @Transactional
    public void completePromotion(Long eventId, ContractOcrArtifactPromotionTask task) {
        ContractOcrStorageOutboxEvent event = processingEvent(eventId);
        if (task.draft() != null) {
            ContractOcrStoredDocument stored = contractOcrStoredDocumentRepository
                    .findByDocumentPublicIdForUpdate(task.documentId())
                    .orElse(null);
            ContractOcrDocument document = contractOcrDocumentRepository
                    .findByDocumentPublicIdForUpdate(task.documentId())
                    .orElse(null);
            // 삭제·탈퇴 또는 더 최신 draft가 저장됐으면 이전 보존 작업이 상태를 되돌리지 않는다.
            if (stored != null
                    && !stored.isDeleted()
                    && document != null
                    && !document.isDeleted()
                    && stored.getStatus() == ContractOcrStoredDocumentStatus.STORING
                    && Objects.equals(stored.draftReference(), task.draft())) {
                stored.activate(task.draft(), task.warningCount());
                document.markStoredActive();
            }
        }
        // 더 최신 draft로 바뀌었어도 멱등하게 처리된 storage 작업 자체는 성공으로 종료한다.
        event.succeed(clock.instant());
    }

    /** prefix 삭제가 끝난 뒤 보관 행의 삭제 완료와 문서의 보관본 참조 정리를 함께 기록한다. */
    @Transactional
    public void completePurge(Long eventId, ContractOcrPrefixPurgeTask task) {
        ContractOcrStorageOutboxEvent event = processingEvent(eventId);
        ContractOcrStoredDocument stored = contractOcrStoredDocumentRepository
                .findByDocumentPublicIdForUpdate(task.documentId())
                .orElse(null);
        if (stored != null) {
            stored.completeDeletion(LocalDateTime.now(clock));
        }
        Optional<ContractOcrDocument> document =
                contractOcrDocumentRepository.findByDocumentPublicIdForUpdate(task.documentId());
        document.ifPresent(ContractOcrDocument::clearStoredDocument);
        event.succeed(clock.instant());
    }

    /** 이미 다른 경로가 상태를 옮겼거나 삭제 표시된 작업은 건드리지 않는다. */
    @Transactional
    public void recordFailure(Long eventId, String errorType, String errorMessage, Duration retryDelay) {
        ContractOcrStorageOutboxEvent event =
                contractOcrStorageOutboxRepository.findByIdForUpdate(eventId).orElse(null);
        if (event == null || event.isDeleted() || event.getStatus() != ContractOcrStorageOutboxStatus.PROCESSING) {
            return;
        }
        event.fail(clock.instant(), errorType, errorMessage, clock.instant().plus(retryDelay));
    }

    /** 외부 파일 작업 결과를 적용하기 전에 outbox가 삭제되지 않은 선점 상태인지 잠금 아래에서 확인한다. */
    private ContractOcrStorageOutboxEvent processingEvent(Long id) {
        ContractOcrStorageOutboxEvent event =
                contractOcrStorageOutboxRepository.findByIdForUpdate(id).orElseThrow();
        if (event.isDeleted() || event.getStatus() != ContractOcrStorageOutboxStatus.PROCESSING) {
            throw new IllegalStateException("claim된 storage outbox만 완료할 수 있습니다.");
        }
        return event;
    }
}
