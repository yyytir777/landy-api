package com.landy.contractocr.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;

/**
 * 이전 worker callback의 attempt·문서·작업을 잠금 없이 사전 조회한다. 상태 확정 전 재검사는
 * {@link ContractOcrLegacyCallbackRecorder}가 잠금 아래에서 한다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyCallbackReader {

    private final ContractOcrLegacyAttemptRepository contractOcrLegacyAttemptRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrJobRepository contractOcrJobRepository;

    /** 이전 worker callback이 참조한 삭제되지 않은 실행을 조회해 호출 식별자와 상태 검사에 사용한다. */
    public ContractOcrLegacyAttempt loadAttempt(UUID attemptId) {
        return contractOcrLegacyAttemptRepository
                .findByAttemptPublicIdAndDeletedAtIsNull(attemptId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
    }

    /** callback 산출물이 현재 문서의 실행에 속하는지 판단할 수 있도록 활성 문서를 조회한다. */
    public ContractOcrDocument loadDocument(UUID documentId) {
        return contractOcrDocumentRepository
                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
    }

    /** callback 산출물 검증에 필요한 활성 작업을 조회한다. attempt는 생성 시 작업 소유자를 그대로 복사했으므로 같은 소유자로 찾는다. */
    public ContractOcrJob loadJob(ContractOcrLegacyAttempt attempt) {
        return contractOcrJobRepository
                .findByJobPublicIdAndUserIdAndDeletedAtIsNull(attempt.getJobPublicId(), attempt.getUserId())
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_JOB_NOT_FOUND));
    }
}
