package com.landy.admin.fixture;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.domain.entity.ContractOcrSource;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStage;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.domain.type.ContractOcrJobStatus;
import com.landy.contractocr.domain.type.ContractOcrSourceStatus;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;

/**
 * 관리자 계약서 단위 테스트가 사용자 경로나 배포 전 worker가 남긴 계약서 행 상태를 contract-ocr 엔티티로 재현한다.
 *
 * <p>관리자와 contract-ocr는 문서·원본·job 행을 만들지 않으므로 생성자 대신 필드를 직접 채운다. 저장 행 모양은 사용자 경로의 제출
 * 결과와 같게 둔다.
 */
public final class AdminContractOcrEntityFixture {

    private AdminContractOcrEntityFixture() {}

    /** 제출을 마쳐 검수를 기다리는 문서다. 현재 실행이 없고 결정 전이다. */
    public static ContractOcrDocument reviewRequired(UUID documentId, UUID jobId, Long userId, Long propertyId) {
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
        set(document, "createdAt", LocalDateTime.of(2026, 9, 1, 9, 0));
        set(document, "updatedAt", LocalDateTime.of(2026, 9, 1, 9, 0));
        return document;
    }

    /** 원본을 올리는 중이라 아직 제출되지 않은 문서다. */
    public static ContractOcrDocument uploading(UUID documentId, UUID jobId, Long userId, Long propertyId) {
        ContractOcrDocument document = reviewRequired(documentId, jobId, userId, propertyId);
        set(document, "analysisStatus", ContractOcrAnalysisStatus.UPLOADING);
        return document;
    }

    /** 이전 worker 실행이 재시도 가능하게 실패한 문서다. 재시도 가능 시각은 UTC 벽시계로 저장된다. */
    public static ContractOcrDocument retryableFailed(
            UUID documentId, UUID jobId, Long userId, Long propertyId, UUID attemptId, Instant retryAvailableAt) {
        ContractOcrDocument document = reviewRequired(documentId, jobId, userId, propertyId);
        set(document, "analysisStatus", ContractOcrAnalysisStatus.RETRYABLE_FAILED);
        set(document, "analysisStage", ContractOcrAnalysisStage.ANALYSIS);
        set(document, "currentAttemptPublicId", attemptId);
        set(document, "currentAttemptStatus", ContractOcrAttemptStatus.FAILED);
        set(document, "errorType", ContractOcrFailureType.WORKER_TIMEOUT);
        set(document, "errorRetryable", true);
        set(document, "retryAvailableAt", LocalDateTime.ofInstant(retryAvailableAt, ZoneOffset.UTC));
        return document;
    }

    /** 결정이 끝난 문서다. 등록이면 임차인이 연결된다. */
    public static ContractOcrDocument decided(
            UUID documentId, UUID jobId, Long userId, ContractOcrDecisionStatus decision, Long tenantId) {
        ContractOcrDocument document = reviewRequired(documentId, jobId, userId, 11L);
        set(document, "decisionStatus", decision);
        set(document, "tenantId", tenantId);
        return document;
    }

    /** 사용자 경로가 확인을 마친 원본이다. */
    public static ContractOcrSource committedSource(UUID documentId, UUID jobId, Long userId, int index) {
        ContractOcrSource source = awaitingSource(documentId, jobId, userId, index);
        set(source, "status", ContractOcrSourceStatus.COMMITTED);
        set(source, "objectVersionId", "version-" + index);
        return source;
    }

    /** 아직 업로드를 기다리는 원본이다. 버전이 없다. */
    public static ContractOcrSource awaitingSource(UUID documentId, UUID jobId, Long userId, int index) {
        ContractOcrSource source = BeanUtils.instantiateClass(ContractOcrSource.class);
        set(source, "sourcePublicId", UUID.randomUUID());
        set(source, "documentPublicId", documentId);
        set(source, "jobPublicId", jobId);
        set(source, "userId", userId);
        set(source, "sourceIndex", index);
        set(source, "status", ContractOcrSourceStatus.AWAITING_UPLOAD);
        set(
                source,
                "objectKey",
                "temporary/users/%d/jobs/%s/documents/%s/sources/%d/original"
                        .formatted(userId, jobId, documentId, index));
        set(source, "checksumSha256", "checksum-" + index);
        set(source, "contentType", "image/jpeg");
        set(source, "contentLength", 1024L);
        return source;
    }

    /** 사용자 경로가 만든 업로드 묶음이다. */
    public static ContractOcrJob job(UUID jobId, Long userId, ContractOcrJobStatus status) {
        ContractOcrJob job = BeanUtils.instantiateClass(ContractOcrJob.class);
        set(job, "jobPublicId", jobId);
        set(job, "userId", userId);
        set(job, "propertyId", 11L);
        set(job, "status", status);
        set(job, "rowVersion", 0L);
        return job;
    }

    /** 활성 보관본이다. */
    public static ContractOcrStoredDocument activeStored(UUID documentId, Long userId, String draftKey) {
        ContractOcrStoredDocument stored = ContractOcrStoredDocument.storing(documentId, userId, 11L, "prefix/");
        set(stored, "status", ContractOcrStoredDocumentStatus.ACTIVE);
        set(stored, "draftKey", draftKey);
        set(stored, "draftVersionId", "draft-version");
        set(stored, "draftChecksumSha256", "draft-checksum");
        return stored;
    }

    public static void set(Object target, String field, Object value) {
        ReflectionTestUtils.setField(target, field, value);
    }
}
