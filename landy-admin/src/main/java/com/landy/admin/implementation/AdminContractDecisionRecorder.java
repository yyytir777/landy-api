package com.landy.admin.implementation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminContractPropertySelection;
import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.domain.type.AdminUsageFeature;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrSource;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrSourceStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.implementation.ContractOcrAnalysisRetention;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrJobResultRecorder;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxAppender;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrSourceRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;

/**
 * 관리자 검수의 임차인 등록·반려 결정과 결과 알림·파일 보존 요청을 같은 업무 트랜잭션으로 확정한다.
 *
 * <p>사용자 앱의 결정과 같은 행을 같은 순서로 쓴다. 사용자 행과 문서를 순서대로 잠가 사용자 결정·재시도·탈퇴와 직렬화하고, 등록은 문서 →
 * 보관 문서 → 등록 단계(건물 → 호실 → 임차인 → job), 반려는 문서 → job → 보관 문서 → storage outbox → 분석 순으로 잠근다. 검수
 * 확정·반려 변경은 등록·집계 단계가 문서를 다시 읽기 전에 먼저 반영해 지금과 같은 변경 단위를 유지한다.
 */
@Component
@RequiredArgsConstructor
public class AdminContractDecisionRecorder {

    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrStoredDocumentRepository contractOcrStoredDocumentRepository;
    private final ContractOcrSourceRepository contractOcrSourceRepository;
    private final ContractOcrStorageOutboxAppender contractOcrStorageOutboxAppender;
    private final AdminContractTenantRegistration adminContractTenantRegistration;
    private final ContractOcrJobReconciler contractOcrJobReconciler;
    private final ContractOcrJobResultRecorder contractOcrJobResultRecorder;
    private final ContractOcrAnalysisRetention contractOcrAnalysisRetention;
    private final AdminUsageSettlement adminUsageSettlement;

    /**
     * 수동 검수 draft와 보존 요청을 준비하고 임차인 등록·결정·결과 알림을 한 트랜잭션으로 확정한다. 이미 등록된 문서는
     * 등록 영수증으로 재생한다. 잠금 순서는 문서 → 보관 행이고, 사용자 draft 교체(core {@code
     * ContractStoredDocumentManager.replaceDraft})는 반대 순서다. 두 요청이 같은 문서에 동시에 들어오면 PostgreSQL이
     * 교착을 감지해 한쪽을 롤백하므로(일시 충돌 503, 재시도로 해소) 데이터는 깨지지 않는다. 한 사용자·한 기기
     * 흐름에서는 재현되지 않고 이런 동시성은 MVP 범위 밖이라 두 경로의 잠금 순서를 맞추지 않는다.
     */
    @Transactional
    public AdminContractRegistrationResult register(
            UUID documentId,
            String prefix,
            ContractOcrArtifactReference draft,
            int revision,
            String idempotencyKey,
            ContractOcrRegistrationPayload payload) {
        return register(documentId, prefix, draft, revision, idempotencyKey, payload, null);
    }

    @Transactional
    public AdminContractRegistrationResult register(
            UUID documentId,
            String prefix,
            ContractOcrArtifactReference draft,
            int revision,
            String idempotencyKey,
            ContractOcrRegistrationPayload payload,
            AdminContractPropertySelection propertySelection) {
        ContractOcrDocument document = loadForUpdate(documentId);
        if (document.getDecisionStatus() == ContractOcrDecisionStatus.REGISTERED) {
            return registerTenant(document, documentId, idempotencyKey, payload, propertySelection);
        }
        if (document.getAnalysisStatus() == ContractOcrAnalysisStatus.UPLOADING
                || document.getDecisionStatus() != ContractOcrDecisionStatus.PENDING) {
            throw AdminException.of(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED);
        }
        document.stageManualDraft(revision);
        stageStoredDraft(documentId, document.getUserId(), document.getPropertyId(), prefix, draft, revision);
        List<ContractOcrSource> sources =
                contractOcrSourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(
                        documentId);
        List<ContractOcrArtifactReference> references = new ArrayList<>(
                sources.stream().map(ContractOcrSource::artifactReference).toList());
        references.add(draft);
        contractOcrStorageOutboxAppender.enqueueDraftPromotion(documentId, revision, draft, references);
        // 등록 단계가 같은 문서를 다시 잠그고 읽기 전에 검수 확정을 등록 결정과 별도의 변경으로 먼저 반영한다.
        contractOcrDocumentRepository.flush();
        AdminContractRegistrationResult result =
                registerTenant(document, documentId, idempotencyKey, payload, propertySelection);
        if (propertySelection != null && result.propertyId() != null) {
            // 업로드/S3 identity를 바꾸지 않고 사용자 보관 목록의 건물을 실제 등록 대상으로 맞춘다.
            contractOcrStoredDocumentRepository
                    .findOwnedForUpdate(documentId, document.getUserId())
                    .orElseThrow(() -> new IllegalStateException("등록한 계약서의 보관 행이 없습니다."))
                    .assignRegisteredProperty(result.propertyId());
        }
        return result;
    }

    private AdminContractRegistrationResult registerTenant(
            ContractOcrDocument document,
            UUID documentId,
            String idempotencyKey,
            ContractOcrRegistrationPayload payload,
            AdminContractPropertySelection propertySelection) {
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

    /**
     * 반려 결정과 업로드 집계·결과 알림·원본 보존 요청·분석 개인정보 정리를 같은 트랜잭션에 남긴다. 등록용 보관 초안은
     * 비활성화하고 원본은 관리자 열람용으로 남긴다. 재요청은 첫 반려 정책을 유지하며 이미 적재된 삭제를 취소하지 않는다.
     */
    @Transactional
    public void reject(UUID documentId, String reason, boolean notifyUser) {
        reject(documentId, reason, notifyUser, null);
    }

    @Transactional
    public void reject(UUID documentId, String reason, boolean notifyUser, String notificationMessage) {
        ContractOcrDocument document = loadForUpdate(documentId);
        try {
            document.rejectManually(reason, notifyUser, notificationMessage);
        } catch (IllegalStateException exception) {
            throw AdminException.of(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED, exception);
        }
        adminUsageSettlement.settle(
                document.getUserId(), AdminUsageFeature.CONTRACT_REGISTRATION, documentId.toString(), false);
        // 업로드 집계와 결과 알림이 문서를 다시 읽기 전에 반려 상태를 먼저 반영한다.
        contractOcrDocumentRepository.flush();
        contractOcrJobReconciler.reconcile(document.getJobPublicId());
        contractOcrJobResultRecorder.recordIfSettled(document.getJobPublicId());
        List<ContractOcrArtifactReference> references =
                contractOcrSourceRepository
                        .findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(documentId)
                        .stream()
                        .filter(source -> source.getStatus() != ContractOcrSourceStatus.AWAITING_UPLOAD)
                        .map(ContractOcrSource::artifactReference)
                        .toList();
        contractOcrStorageOutboxAppender.preserveRejectedSources(document.getJobPublicId(), documentId, references);
        document.clearStoredDocument();
        contractOcrAnalysisRetention.eraseForDocument(documentId);
    }

    /** 수동 검수 파일을 보존 대기 상태로 연결한다. 기존 보관 행은 소유자·건물·경로가 일치할 때만 재사용한다. */
    private void stageStoredDraft(
            UUID documentId,
            Long userId,
            Long propertyId,
            String documentPrefix,
            ContractOcrArtifactReference draft,
            int revision) {
        ContractOcrStoredDocument stored = contractOcrStoredDocumentRepository
                .findOwnedForUpdate(documentId, userId)
                .orElseGet(() -> contractOcrStoredDocumentRepository.save(
                        ContractOcrStoredDocument.storing(documentId, userId, propertyId, documentPrefix)));
        stored.validateIdentity(userId, propertyId, documentPrefix);
        stored.stageManualDraft(draft, revision);
    }

    /** 관리자 결정을 확정하기 전에 문서를 잠가 등록과 반려가 서로의 상태를 덮어쓰지 않게 한다. */
    private ContractOcrDocument loadForUpdate(UUID documentId) {
        Long userId = contractOcrDocumentRepository
                .findOwnerIdByDocumentPublicId(documentId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        adminUsageSettlement.lockAccount(userId);
        return contractOcrDocumentRepository
                .findByDocumentPublicIdForUpdate(documentId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
    }
}
