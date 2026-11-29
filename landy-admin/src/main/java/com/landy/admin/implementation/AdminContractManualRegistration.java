package com.landy.admin.implementation;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.application.dto.AdminContractPropertySelection;
import com.landy.admin.application.dto.AdminContractRegistrationPayload;
import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrPreparedDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactWriter;
import com.landy.contractocr.infra.s3.ContractOcrKeyFactory;

/** 관리자 검수값의 상속·멱등키·S3 revision을 준비한 뒤 별도 트랜잭션으로 등록 결정을 확정한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminContractManualRegistration {

    private final AdminContractDocumentReader adminContractDocumentReader;
    private final ContractOcrDraftArtifactWriter contractOcrDraftArtifactWriter;
    private final ContractOcrDraftArtifactReader contractOcrDraftArtifactReader;
    private final AdminContractStoredDraftReader adminContractStoredDraftReader;
    private final AdminContractTenantRegistration adminContractTenantRegistration;
    private final AdminContractDecisionRecorder adminContractDecisionRecorder;
    private final ContractOcrRequestHasher contractOcrRequestHasher;
    private final ContractOcrKeyFactory contractOcrKeyFactory;

    /**
     * 검수값의 누락 필드와 멱등 키를 정리하고 S3 draft 작성 후 별도 저장 작업에서 등록을 확정한다. 이미 등록된 문서는 S3에 다시 쓰지 않고
     * 영수증으로 재생한다. S3 쓰기는 DB 트랜잭션 밖에서 끝내 저장소 지연이 문서 잠금을 붙잡지 않게 한다.
     */
    public AdminContractRegistrationResult complete(Long adminUserId, UUID documentId, ContractOcrDraftValues values) {
        return complete(adminUserId, documentId, values, null, false);
    }

    public AdminContractRegistrationResult complete(
            Long adminUserId,
            UUID documentId,
            ContractOcrDraftValues values,
            AdminContractPropertySelection propertySelection) {
        return complete(adminUserId, documentId, values, propertySelection, false);
    }

    public AdminContractRegistrationResult complete(
            Long adminUserId, UUID documentId, ContractOcrDraftValues values, boolean allowContractOverlap) {
        return complete(adminUserId, documentId, values, null, allowContractOverlap);
    }

    public AdminContractRegistrationResult complete(
            Long adminUserId,
            UUID documentId,
            ContractOcrDraftValues values,
            AdminContractPropertySelection propertySelection,
            boolean allowContractOverlap) {
        if (propertySelection != null && !propertySelection.hasChanges()) {
            propertySelection = null;
        }
        ContractOcrDocument document = adminContractDocumentReader.require(documentId);
        if (values == null
                || document.getAnalysisStatus() == ContractOcrAnalysisStatus.UPLOADING
                || document.getDecisionStatus() == ContractOcrDecisionStatus.DISCARDED) {
            throw AdminException.of(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED);
        }
        ContractOcrDraftValues inherited = null;
        if (values.hasMissingRegistrationFields()
                && document.getStoredDocumentStatus() == ContractOcrStoredDocumentStatus.ACTIVE) {
            ContractOcrArtifactReference storedDraft =
                    adminContractStoredDraftReader.requireActiveDraft(document.getUserId(), documentId);
            inherited = contractOcrDraftArtifactReader.read(storedDraft).values();
        }
        ContractOcrDraftValues resolved = values.inheritMissingRegistrationFieldsFrom(inherited);
        ContractOcrRegistrationPayload payload =
                new ContractOcrRegistrationPayload(resolved, true, allowContractOverlap);
        // 영수증 재생이 같은 키를 찾으므로 문서와 확정 입력 해시로 만든 키 형식을 바꾸지 않는다.
        Object hashPayload =
                propertySelection == null ? payload : new AdminContractRegistrationPayload(payload, propertySelection);
        String idempotencyKey =
                "manual-register-" + documentId + "-" + contractOcrRequestHasher.hashPayload(hashPayload);
        if (document.getDecisionStatus() == ContractOcrDecisionStatus.REGISTERED) {
            return propertySelection == null
                    ? adminContractTenantRegistration.register(
                            document.getUserId(), document.getJobPublicId(), documentId, idempotencyKey, payload)
                    : adminContractTenantRegistration.register(
                            document.getUserId(),
                            document.getJobPublicId(),
                            documentId,
                            idempotencyKey,
                            payload,
                            propertySelection);
        }
        ContractOcrDraftArtifact draftArtifact = new ContractOcrDraftArtifact(resolved, List.of());
        ContractOcrPreparedDraftArtifact prepared = contractOcrDraftArtifactWriter.prepare(draftArtifact);
        String prefix = contractOcrKeyFactory.documentPrefix(
                document.getUserId(), document.getJobPublicId().toString(), documentId.toString());
        int revision = document.getDraftRevision() + 1;
        ContractOcrArtifactReference draft = contractOcrDraftArtifactWriter.write(prefix, revision, prepared);
        AdminContractRegistrationResult result = propertySelection == null
                ? adminContractDecisionRecorder.register(documentId, prefix, draft, revision, idempotencyKey, payload)
                : adminContractDecisionRecorder.register(
                        documentId, prefix, draft, revision, idempotencyKey, payload, propertySelection);
        log.info(
                "[ContractReview] 임차인 등록 완료: adminUserId={}, documentId={}, tenantId={}",
                adminUserId,
                documentId,
                result.tenantId());
        return result;
    }
}
