package com.landy.core.fixture;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStage;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStatus;
import com.landy.core.rental.contract.domain.type.ContractAttemptStatus;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;

/**
 * 사용자 흐름이 직접 만들지 않는 계약서 행 상태를 재현한다. 배포 전 worker 실행의 전이와 관리자 검수의 보관 행 생성은
 * contract-ocr의 같은 테이블 엔티티가 소유하므로 core 엔티티에는 그 전이가 없다. 값은 그 전이가 남기는 컬럼과 같다.
 */
public final class ContractDocumentStateFixture {

    private ContractDocumentStateFixture() {}

    /** 이전 worker 실행이 대기열에 오른 상태다. */
    public static ContractDocument queued(ContractDocument document, UUID attemptId) {
        set(document, "analysisStatus", ContractAnalysisStatus.QUEUED);
        set(document, "analysisStage", ContractAnalysisStage.ANALYSIS);
        set(document, "currentAttemptPublicId", attemptId);
        set(document, "currentAttemptStatus", ContractAttemptStatus.QUEUED);
        return document;
    }

    /** 이전 worker가 실행을 선점해 분석 중인 상태다. */
    public static ContractDocument processing(ContractDocument document, UUID attemptId) {
        queued(document, attemptId);
        set(document, "analysisStatus", ContractAnalysisStatus.PROCESSING);
        set(document, "currentAttemptStatus", ContractAttemptStatus.PROCESSING);
        return document;
    }

    /** 이전 worker 결과의 보존이 끝나 검수 대기로 확정된 상태다. */
    public static ContractDocument reviewRequired(ContractDocument document, UUID attemptId, int warningCount) {
        queued(document, attemptId);
        set(document, "analysisStatus", ContractAnalysisStatus.REVIEW_REQUIRED);
        set(document, "analysisStage", ContractAnalysisStage.STORAGE);
        set(document, "currentAttemptStatus", ContractAttemptStatus.SUCCEEDED);
        set(document, "storedDocumentStatus", ContractStoredDocumentStatus.ACTIVE);
        set(document, "warningCount", warningCount);
        return document;
    }

    /** 이전 worker 실행이 실패해 재시도 대기(RETRYABLE_FAILED) 또는 최종 실패(FINAL_FAILED)로 남은 상태다. */
    public static ContractDocument failed(
            ContractDocument document,
            UUID attemptId,
            ContractFailureType failureType,
            boolean retryable,
            Instant retryAt) {
        queued(document, attemptId);
        set(
                document,
                "analysisStatus",
                retryable ? ContractAnalysisStatus.RETRYABLE_FAILED : ContractAnalysisStatus.FINAL_FAILED);
        set(document, "currentAttemptStatus", ContractAttemptStatus.FAILED);
        set(document, "errorType", failureType);
        set(document, "errorRetryable", retryable);
        set(document, "retryAvailableAt", retryable ? LocalDateTime.ofInstant(retryAt, ZoneOffset.UTC) : null);
        return document;
    }

    /** core 문서가 노출하지 않는 이전 실행 식별자 컬럼 값을 읽는다. */
    public static UUID currentAttemptId(ContractDocument document) {
        return (UUID) ReflectionTestUtils.getField(document, "currentAttemptPublicId");
    }

    /** core 문서가 노출하지 않는 이전 실행 상태 컬럼 값을 읽는다. */
    public static ContractAttemptStatus currentAttemptStatus(ContractDocument document) {
        return (ContractAttemptStatus) ReflectionTestUtils.getField(document, "currentAttemptStatus");
    }

    /** 관리자 검수나 이전 worker 결과가 contract-ocr 엔티티로 만드는 보관 행의 초기 상태(STORING, revision 0, 경고 0)다. */
    public static ContractStoredDocument storingDocument(
            UUID documentPublicId, Long userId, Long propertyId, String s3Prefix) {
        ContractStoredDocument document = BeanUtils.instantiateClass(ContractStoredDocument.class);
        set(document, "documentPublicId", documentPublicId);
        set(document, "userId", userId);
        set(document, "propertyId", propertyId);
        set(document, "s3Prefix", s3Prefix);
        set(document, "status", ContractStoredDocumentStatus.STORING);
        set(document, "draftRevision", 0);
        set(document, "warningCount", 0);
        return document;
    }

    private static void set(Object target, String field, Object value) {
        FixtureReflectionSupport.setField(target, field, value);
    }
}
