package com.landy.contractocr;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStage;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrJobStatus;

/**
 * contract-ocr는 attempt·문서 행을 만들지 않으므로, 사용자 경로나 배포 전 버전이 저장한 행 상태를 엔티티로 재현한다.
 */
public final class ContractOcrLegacyFixtures {

    private ContractOcrLegacyFixtures() {}

    /** 이전 버전이 대기열에 올린 attempt다. */
    public static ContractOcrLegacyAttempt queuedAttempt(
            UUID attemptId, UUID documentId, UUID jobId, Long userId, Instant deadlineAt) {
        ContractOcrLegacyAttempt attempt = BeanUtils.instantiateClass(ContractOcrLegacyAttempt.class);
        set(attempt, "attemptPublicId", attemptId);
        set(attempt, "documentPublicId", documentId);
        set(attempt, "jobPublicId", jobId);
        set(attempt, "userId", userId);
        set(attempt, "stage", ContractOcrAnalysisStage.ANALYSIS);
        set(attempt, "status", ContractOcrAttemptStatus.QUEUED);
        set(attempt, "deadlineAt", LocalDateTime.ofInstant(deadlineAt, ZoneOffset.UTC));
        set(attempt, "retryCount", 0);
        return attempt;
    }

    /** 사용자 경로가 제출을 마쳐 검수를 기다리는 문서다. 현재 실행이 없고 결정 전이다. */
    public static ContractOcrDocument reviewRequiredDocument(
            UUID documentId, UUID jobId, Long userId, Long propertyId) {
        ContractOcrDocument document = BeanUtils.instantiateClass(ContractOcrDocument.class);
        set(document, "documentPublicId", documentId);
        set(document, "jobPublicId", jobId);
        set(document, "userId", userId);
        set(document, "propertyId", propertyId);
        set(document, "documentIndex", 0);
        set(document, "analysisStatus", ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        set(document, "decisionStatus", ContractOcrDecisionStatus.PENDING);
        set(document, "draftRevision", 0);
        set(document, "warningCount", 0);
        set(document, "rowVersion", 0L);
        return document;
    }

    /** 이전 버전이 attempt를 대기열에 올린 뒤의 문서다. */
    public static ContractOcrDocument queuedDocument(
            UUID documentId, UUID jobId, Long userId, Long propertyId, UUID attemptId) {
        ContractOcrDocument document = reviewRequiredDocument(documentId, jobId, userId, propertyId);
        set(document, "analysisStatus", ContractOcrAnalysisStatus.QUEUED);
        set(document, "analysisStage", ContractOcrAnalysisStage.ANALYSIS);
        set(document, "currentAttemptPublicId", attemptId);
        set(document, "currentAttemptStatus", ContractOcrAttemptStatus.QUEUED);
        return document;
    }

    /** worker가 선점해 분석 중인 문서다. */
    public static ContractOcrDocument processingDocument(
            UUID documentId, UUID jobId, Long userId, Long propertyId, UUID attemptId) {
        ContractOcrDocument document = queuedDocument(documentId, jobId, userId, propertyId, attemptId);
        document.markProcessing(attemptId);
        return document;
    }

    /** 사용자 경로가 만든 처리 중 job이다. */
    public static ContractOcrJob processingJob(UUID jobId, Long userId, Long propertyId) {
        ContractOcrJob job = BeanUtils.instantiateClass(ContractOcrJob.class);
        set(job, "jobPublicId", jobId);
        set(job, "userId", userId);
        set(job, "propertyId", propertyId);
        set(job, "status", ContractOcrJobStatus.PROCESSING);
        set(job, "rowVersion", 0L);
        return job;
    }

    public static void set(Object target, String field, Object value) {
        ReflectionTestUtils.setField(target, field, value);
    }
}
