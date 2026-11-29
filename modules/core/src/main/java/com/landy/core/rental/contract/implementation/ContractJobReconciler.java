package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;

/**
 * document 상태를 기준으로 Job aggregate를 하나의 잠금 경계에서 재계산한다.
 */
@Component
@RequiredArgsConstructor
public class ContractJobReconciler {

    private static final Duration PROCESSING_TTL = Duration.ofDays(7);
    private static final Duration COMPLETED_TTL = Duration.ofDays(30);

    private final ContractJobRepository contractJobRepository;
    private final ContractDocumentRepository contractDocumentRepository;
    private final Clock clock;

    /** 문서들의 분석 종료 여부로 업로드 상태와 만료 시각을 잠금 아래에서 맞춘다. 분석 종료와 사용자 등록·반려 결정 완료는 구분한다. */
    @Transactional
    public void reconcile(UUID jobId) {
        ContractJob job =
                contractJobRepository.findByJobPublicIdForUpdate(jobId).orElse(null);
        if (job == null) {
            return;
        }
        boolean hasInFlight =
                contractDocumentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId).stream()
                        .anyMatch(document -> !document.isAnalysisTerminal());
        Instant now = clock.instant();
        job.reconcile(hasInFlight, now, now.plus(PROCESSING_TTL), now.plus(COMPLETED_TTL));
    }
}
