package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;

/** callback이 오지 않은 만료 attempt를 실패로 회수하고 job 집계를 복구한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class ContractOcrLegacyAttemptReconciler {

    private static final Duration RETRY_BACKOFF = Duration.ofMinutes(1);

    private final ContractOcrLegacyAttemptRepository contractOcrLegacyAttemptRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrJobReconciler contractOcrJobReconciler;
    private final ContractOcrLegacyMetrics contractOcrLegacyMetrics;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    /** 기한이 지난 이전 worker 실행을 실패로 회수하고 문서 재시도 시각을 설정한다. 관련 업로드 상태는 작업별 한 번씩 재계산한다. */
    @Transactional
    public int reconcileExpiredAttempts(int batchSize) {
        Instant now = clock.instant();
        List<ContractOcrLegacyAttempt> attempts = contractOcrLegacyAttemptRepository.findExpiredForUpdate(
                LocalDateTime.ofInstant(now, ZoneOffset.UTC), PageRequest.of(0, batchSize));
        // 여러 attempt가 같은 job에 속해도 aggregate 재계산은 job당 한 번만 수행한다.
        Set<UUID> jobIds = new LinkedHashSet<>();
        for (ContractOcrLegacyAttempt attempt : attempts) {
            attempt.markTimedOut(ContractOcrFailureType.WORKER_TIMEOUT, now);
            ContractOcrDocument document = contractOcrDocumentRepository
                    .findByDocumentPublicIdForUpdate(attempt.getDocumentPublicId())
                    .orElse(null);
            // document가 이미 정리됐어도 attempt timeout 이력은 확정하고 aggregate 갱신만 생략한다.
            if (document != null) {
                document.markFailed(
                        attempt.getAttemptPublicId(),
                        ContractOcrFailureType.WORKER_TIMEOUT,
                        true,
                        now.plus(RETRY_BACKOFF));
                jobIds.add(attempt.getJobPublicId());
            }
            log.warn(
                    "[ContractReconciliation] attemptId={}, documentId={}, jobId={}, result=WORKER_TIMEOUT",
                    attempt.getAttemptPublicId(),
                    attempt.getDocumentPublicId(),
                    attempt.getJobPublicId());
        }
        // job 재계산이 같은 문서 행을 다시 읽으므로 문서 변경을 먼저 반영한다.
        contractOcrDocumentRepository.flush();
        jobIds.forEach(contractOcrJobReconciler::reconcile);
        contractOcrLegacyMetrics.recordTimeout(attempts.size());
        return attempts.size();
    }
}
