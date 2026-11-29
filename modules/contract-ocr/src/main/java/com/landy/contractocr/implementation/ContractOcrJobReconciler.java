package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;

/**
 * 문서 상태를 기준으로 job 집계를 하나의 잠금 경계에서 재계산한다. 사용자 경로(core)와 같은 행을 같은 규칙으로 바꾸므로
 * 진행 중 만료 7일·완료 만료 30일, UTC 업무 시각을 core와 같게 둔다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrJobReconciler {

    private static final Duration PROCESSING_TTL = Duration.ofDays(7);
    private static final Duration COMPLETED_TTL = Duration.ofDays(30);

    private final ContractOcrJobRepository contractOcrJobRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    /** 문서들의 분석 종료 여부로 업로드 상태와 만료 시각을 잠금 아래에서 맞춘다. 분석 종료와 등록·반려 결정 완료는 구분한다. */
    @Transactional
    public void reconcile(UUID jobId) {
        ContractOcrJob job =
                contractOcrJobRepository.findByJobPublicIdForUpdate(jobId).orElse(null);
        if (job == null) {
            return;
        }
        boolean hasInFlight =
                contractOcrDocumentRepository
                        .findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId)
                        .stream()
                        .anyMatch(document -> !document.isAnalysisTerminal());
        Instant now = clock.instant();
        job.reconcile(hasInFlight, now, now.plus(PROCESSING_TTL), now.plus(COMPLETED_TTL));
    }
}
