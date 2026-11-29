package com.landy.core.rental.contract.implementation;

import com.landy.core.rental.contract.domain.type.ContractAnalysisStage;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStatus;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.core.rental.contract.domain.type.ContractJobStatus;
import com.landy.core.rental.contract.domain.type.ContractSourceStatus;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStage;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractFailureType;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/** 저장 모델의 상태를 공개 계약 코드로 바꾸며, 아직 정해지지 않은 상태는 null로 유지한다. */
public final class ContractTypeMapper {

    private ContractTypeMapper() {}

    /** ContractJobStatus 저장값을 같은 의미의 공개 코드로 변환한다. */
    public static ExternalContractJobStatus toContract(ContractJobStatus status) {
        if (status == null) return null;
        return switch (status) {
            case UPLOADING -> ExternalContractJobStatus.UPLOADING;
            case PROCESSING -> ExternalContractJobStatus.PROCESSING;
            case COMPLETED -> ExternalContractJobStatus.COMPLETED;
        };
    }

    /** ContractAnalysisStatus 저장값을 같은 의미의 공개 코드로 변환한다. */
    public static ExternalContractAnalysisStatus toContract(ContractAnalysisStatus status) {
        if (status == null) return null;
        return switch (status) {
            case UPLOADING -> ExternalContractAnalysisStatus.UPLOADING;
            case QUEUED -> ExternalContractAnalysisStatus.QUEUED;
            case PROCESSING -> ExternalContractAnalysisStatus.PROCESSING;
            case OCR_PROCESSING -> ExternalContractAnalysisStatus.OCR_PROCESSING;
            case LLM_PROCESSING -> ExternalContractAnalysisStatus.LLM_PROCESSING;
            case STORING -> ExternalContractAnalysisStatus.STORING;
            case REVIEW_REQUIRED -> ExternalContractAnalysisStatus.REVIEW_REQUIRED;
            case RETRYABLE_FAILED -> ExternalContractAnalysisStatus.RETRYABLE_FAILED;
            case FINAL_FAILED -> ExternalContractAnalysisStatus.FINAL_FAILED;
        };
    }

    /** ContractAnalysisStage 저장값을 같은 의미의 공개 코드로 변환한다. */
    public static ExternalContractAnalysisStage toContract(ContractAnalysisStage status) {
        if (status == null) return null;
        return switch (status) {
            case ANALYSIS -> ExternalContractAnalysisStage.ANALYSIS;
            case OCR -> ExternalContractAnalysisStage.OCR;
            case LLM -> ExternalContractAnalysisStage.LLM;
            case STORAGE -> ExternalContractAnalysisStage.STORAGE;
        };
    }

    /** ContractDecisionStatus 저장값을 같은 의미의 공개 코드로 변환한다. */
    public static ExternalContractDecisionStatus toContract(ContractDecisionStatus status) {
        if (status == null) return null;
        return switch (status) {
            case PENDING -> ExternalContractDecisionStatus.PENDING;
            case REGISTERED -> ExternalContractDecisionStatus.REGISTERED;
            case DISCARDED -> ExternalContractDecisionStatus.DISCARDED;
        };
    }

    /** ContractStoredDocumentStatus 저장값을 같은 의미의 공개 코드로 변환한다. */
    public static ExternalContractStoredDocumentStatus toContract(ContractStoredDocumentStatus status) {
        if (status == null) return null;
        return switch (status) {
            case STORING -> ExternalContractStoredDocumentStatus.STORING;
            case ACTIVE -> ExternalContractStoredDocumentStatus.ACTIVE;
            case DELETING -> ExternalContractStoredDocumentStatus.DELETING;
        };
    }

    /** ContractFailureType 저장값을 같은 의미의 공개 코드로 변환한다. */
    public static ExternalContractFailureType toContract(ContractFailureType status) {
        if (status == null) return null;
        return switch (status) {
            case SOURCE_INVALID -> ExternalContractFailureType.SOURCE_INVALID;
            case IMAGE_DECODE_FAILED -> ExternalContractFailureType.IMAGE_DECODE_FAILED;
            case IMAGE_LIMIT_EXCEEDED -> ExternalContractFailureType.IMAGE_LIMIT_EXCEEDED;
            case ARTIFACT_IO_ERROR -> ExternalContractFailureType.ARTIFACT_IO_ERROR;
            case LLAMAPARSE_TIMEOUT -> ExternalContractFailureType.LLAMAPARSE_TIMEOUT;
            case LLAMAPARSE_RATE_LIMIT -> ExternalContractFailureType.LLAMAPARSE_RATE_LIMIT;
            case LLAMAPARSE_UPSTREAM_ERROR -> ExternalContractFailureType.LLAMAPARSE_UPSTREAM_ERROR;
            case OPENAI_REFUSAL -> ExternalContractFailureType.OPENAI_REFUSAL;
            case OPENAI_INCOMPLETE -> ExternalContractFailureType.OPENAI_INCOMPLETE;
            case OPENAI_TIMEOUT -> ExternalContractFailureType.OPENAI_TIMEOUT;
            case OPENAI_RATE_LIMIT -> ExternalContractFailureType.OPENAI_RATE_LIMIT;
            case OPENAI_UPSTREAM_ERROR -> ExternalContractFailureType.OPENAI_UPSTREAM_ERROR;
            case DRAFT_SCHEMA_INVALID -> ExternalContractFailureType.DRAFT_SCHEMA_INVALID;
            case DRAFT_BUSINESS_INVALID -> ExternalContractFailureType.DRAFT_BUSINESS_INVALID;
            case STORAGE_FINALIZATION_FAILED -> ExternalContractFailureType.STORAGE_FINALIZATION_FAILED;
            case WORKER_TIMEOUT -> ExternalContractFailureType.WORKER_TIMEOUT;
            case DISPATCH_FAILED -> ExternalContractFailureType.DISPATCH_FAILED;
            case CALLBACK_LOST -> ExternalContractFailureType.CALLBACK_LOST;
        };
    }

    /** ContractSourceStatus 저장값을 같은 의미의 공개 코드로 변환한다. */
    public static ExternalContractSourceStatus toContract(ContractSourceStatus status) {
        if (status == null) return null;
        return switch (status) {
            case AWAITING_UPLOAD -> ExternalContractSourceStatus.AWAITING_UPLOAD;
            case UPLOADED -> ExternalContractSourceStatus.UPLOADED;
            case COMMITTED -> ExternalContractSourceStatus.COMMITTED;
        };
    }
}
