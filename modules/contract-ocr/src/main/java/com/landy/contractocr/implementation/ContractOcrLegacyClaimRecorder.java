package com.landy.contractocr.implementation;

import java.time.Clock;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.contractocr.application.dto.ContractOcrClaimDecision;
import com.landy.contractocr.application.dto.ContractOcrClaimResponse;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;

/** 이전 worker의 attempt와 문서를 잠그고 현재 실행의 선점 결과를 자체 트랜잭션으로 기록한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyClaimRecorder {

    private final ContractOcrLegacyAttemptRepository contractOcrLegacyAttemptRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    /** attempt → 문서 순서로 잠그고 현재 attempt만 선점하게 한다. 오래됐거나 선점할 수 없는 실행에는 중단 결정을 반환한다. */
    @Transactional
    public ContractOcrClaimResponse claim(UUID attemptId, String invocationId) {
        ContractOcrLegacyAttempt attempt = contractOcrLegacyAttemptRepository
                .findByAttemptPublicIdForUpdate(attemptId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        ContractOcrDocument document = contractOcrDocumentRepository
                .findByDocumentPublicIdForUpdate(attempt.getDocumentPublicId())
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        if (!attemptId.equals(document.getCurrentAttemptPublicId())) {
            log.debug("[ContractClaim] attemptId={}, decision=STOP, reason=stale", attemptId);
            return new ContractOcrClaimResponse(ContractOcrClaimDecision.STOP, null);
        }
        if (!attempt.claim(invocationId, clock.instant())) {
            log.debug("[ContractClaim] attemptId={}, decision=STOP, reason=not_claimable", attemptId);
            return new ContractOcrClaimResponse(ContractOcrClaimDecision.STOP, null);
        }
        document.markProcessing(attemptId);
        log.debug("[ContractClaim] attemptId={}, decision=PROCEED", attemptId);
        return new ContractOcrClaimResponse(ContractOcrClaimDecision.PROCEED, attempt.deadlineAtInstant());
    }
}
