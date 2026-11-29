package com.landy.core.rental.contract.implementation;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractDraftReader;
import com.landy.core.rental.contract.application.ContractDraftWriter;
import com.landy.core.rental.contract.application.ContractPreparedDraftArtifact;
import com.landy.core.rental.contract.application.ContractStoredDocumentSnapshot;
import com.landy.core.rental.contract.application.ContractStoredDraftUpdateResult;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractDraftResponse;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.SaveContractDraftCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

/** 이전 필드를 상속·검증한 draft를 새 S3 revision에 쓰고 DB CAS로 현재 revision을 교체한다. */
@Component
@RequiredArgsConstructor
public class ContractDraftRevisionWriter {

    private final ContractStoredDocumentManager contractStoredDocumentManager;
    private final ContractDocumentReader documents;
    private final ContractDraftReader draftReader;
    private final ContractDraftWriter draftWriter;

    /** 구버전 입력의 누락 필드를 보관값에서 보완하고 새 검수 파일을 먼저 쓴다. DB 참조는 예상 revision과 일치할 때만 교체해 덮어쓰기를 막는다. */
    public ContractDraftResponse saveDraft(
            Long userId, String jobId, String documentIdValue, SaveContractDraftCommand command) {
        UUID documentId = ContractIdentifiers.parse(documentIdValue);
        UUID jobPublicId = ContractIdentifiers.parse(jobId);
        ContractDocument document = documents.requireOwned(userId, jobPublicId, documentId);
        ContractStoredDocumentSnapshot storedDocument =
                contractStoredDocumentManager.getActiveOwned(userId, documentId);
        if (command.clientRevision() != storedDocument.draftRevision() + 1) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_DRAFT_REVISION_CONFLICT);
        }
        ContractDraftValues nextValues = command.values();
        if (nextValues.hasMissingRegistrationFields()) {
            // 구버전 클라이언트가 새 청구·계약·주차 필드를 생략해도 저장된 검수 결과를 보존한다.
            ContractDraftArtifact currentArtifact = draftReader.read(storedDocument.draftReference());
            nextValues = nextValues.inheritMissingRegistrationFieldsFrom(currentArtifact.values());
        }
        // 상속 결과가 등록 불가 조합이 되면 draft를 오염시킨 이 저장 요청 시점에 실패시킨다.
        // 등록 단계에서만 검증하면 구버전 클라이언트는 조합을 고칠 수단(주기 필드)이 없어 422에 갇힌다.
        if (nextValues.resolvedRentBillingCycle() == ExternalBillingCycle.ONE_TIME
                && nextValues.resolvedBillingTiming() == ExternalBillingTiming.POSTPAID) {
            throw BusinessException.of(ErrorCode.TENANT_BILLING_CYCLE_TIMING_INVALID);
        }
        ContractDraftArtifact nextArtifact = new ContractDraftArtifact(nextValues, List.of());
        ContractPreparedDraftArtifact prepared = draftWriter.prepare(nextArtifact);
        // S3에는 새 revision으로 먼저 쓰고, DB는 아래 CAS로 현재 revision일 때만 교체한다.
        ContractArtifactReference nextReference =
                draftWriter.write(storedDocument.s3Prefix(), command.clientRevision(), prepared);
        ContractStoredDraftUpdateResult update = contractStoredDocumentManager.replaceDraft(
                userId,
                documentId,
                storedDocument.draftRevision(),
                storedDocument.draftReference(),
                nextReference,
                nextArtifact.warnings().size());
        if (!update.updated()) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_DRAFT_REVISION_CONFLICT);
        }
        ContractStoredDocumentSnapshot currentDocument = update.currentDocument();
        return ContractDraftResponse.of(
                currentDocument.documentId(),
                currentDocument.draftRevision(),
                nextArtifact.values(),
                nextArtifact.warnings(),
                currentDocument.updatedAt());
    }
}
