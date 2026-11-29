package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrLegacyPromotionTask;
import com.landy.contractocr.application.dto.ContractOcrLegacyStorageMessage;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.domain.entity.ContractOcrStorageOutboxEvent;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStorageOutboxRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;

/**
 * attempt별 보존 작업의 선점과 결과 확정을 각자 짧은 트랜잭션으로 커밋한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * S3 작업은 이 커밋들 사이에서 일어난다. 객체 태깅을 먼저 끝낸 뒤 DB 상태를 확정해야, 중단되더라도 같은
 * 작업을 다시 수행하는 것으로 회복된다. 잠금은 outbox → attempt → 문서 → 보관 문서 순서를 따른다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyPromotionRecorder {

    private static final Duration STALE_PROCESSING = Duration.ofMinutes(15);

    private final ContractOcrStorageOutboxRepository contractOcrStorageOutboxRepository;
    private final ContractOcrLegacyAttemptRepository contractOcrLegacyAttemptRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrStoredDocumentRepository contractOcrStoredDocumentRepository;
    private final ContractOcrLegacyStoredDocumentWriter contractOcrLegacyStoredDocumentWriter;
    private final ContractOcrJobReconciler contractOcrJobReconciler;
    private final ContractOcrLegacyActionAppender contractOcrLegacyActionAppender;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    /** 처리할 attempt 보존 작업을 PROCESSING으로 선점한다. S3 처리 후 DB 확정 전에 중단된 건도 다시 집는다. */
    @Transactional
    public List<ContractOcrLegacyStorageMessage> claim(int batchSize) {
        Instant now = clock.instant();
        LocalDateTime localNow = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        // 업무 시각(available_at·last_attempted_at)은 UTC 벽시계, 갱신 시각은 엔티티 감사와 같은 Clock 시각(KST)으로 쓴다.
        contractOcrStorageOutboxRepository.recoverStaleAttemptPromotions(
                LocalDateTime.now(clock),
                localNow,
                LocalDateTime.ofInstant(now.minus(STALE_PROCESSING), ZoneOffset.UTC));
        List<ContractOcrLegacyStorageMessage> messages = new ArrayList<>();
        List<ContractOcrStorageOutboxEvent> readyEvents =
                contractOcrStorageOutboxRepository.findReadyAttemptPromotionsForUpdate(
                        localNow, PageRequest.of(0, batchSize));
        for (ContractOcrStorageOutboxEvent event : readyEvents) {
            event.claim(now);
            messages.add(new ContractOcrLegacyStorageMessage(
                    event.getContractStorageOutboxId(), event.getPayloadJson(), event.getAttempts()));
        }
        return messages;
    }

    /** S3 태깅이 끝난 뒤, 그 사이 attempt가 바뀌지 않았을 때만 검수 대기를 확정한다. 오래된 attempt여도 작업 자체는 성공으로 끝낸다. */
    @Transactional
    public void completePromotion(Long eventId, ContractOcrLegacyPromotionTask task) {
        ContractOcrStorageOutboxEvent event = processingEvent(eventId);
        if (task.completeAnalysis() && task.attemptId() != null) {
            ContractOcrLegacyAttempt attempt = contractOcrLegacyAttemptRepository
                    .findByAttemptPublicIdForUpdate(task.attemptId())
                    .orElse(null);
            ContractOcrDocument document = contractOcrDocumentRepository
                    .findByDocumentPublicIdForUpdate(task.documentId())
                    .orElse(null);
            if (attempt != null
                    && document != null
                    && attempt.getStatus() == ContractOcrAttemptStatus.FINALIZING
                    && task.attemptId().equals(document.getCurrentAttemptPublicId())) {
                ContractOcrStoredDocument storedDocument = contractOcrStoredDocumentRepository
                        .findByDocumentPublicIdForUpdate(document.getDocumentPublicId())
                        .orElseThrow();
                contractOcrLegacyStoredDocumentWriter.activate(
                        document.getDocumentPublicId(),
                        document.getUserId(),
                        document.getPropertyId(),
                        storedDocument.getS3Prefix(),
                        task.draft(),
                        task.warningCount());
                document.markReviewRequired(task.attemptId(), task.warningCount());
                attempt.markSucceeded(clock.instant());
                // job 재계산이 같은 문서 행을 다시 읽으므로 문서 변경을 먼저 반영한다.
                contractOcrDocumentRepository.flush();
                contractOcrJobReconciler.reconcile(attempt.getJobPublicId());
                contractOcrLegacyActionAppender.enqueueAutoRegistration(
                        attempt.getJobPublicId(),
                        document.getDocumentPublicId(),
                        attempt.getAttemptPublicId(),
                        task.draft());
            }
        }
        // 이미 오래된 attempt여도 멱등하게 처리된 storage 작업 자체는 성공으로 종료한다.
        event.succeed(clock.instant());
    }

    /** 이미 다른 경로가 상태를 옮겼거나 거절·탈퇴로 취소된 작업은 건드리지 않는다. */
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
