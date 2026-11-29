package com.landy.core.rental.contract.application;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.implementation.ContractDocumentDecisionWriter;
import com.landy.core.rental.contract.implementation.ContractDocumentReader;
import com.landy.core.rental.contract.implementation.ContractDocumentRetryWriter;
import com.landy.core.rental.contract.implementation.ContractDraftInspection;
import com.landy.core.rental.contract.implementation.ContractDraftRevisionWriter;
import com.landy.core.rental.contract.implementation.ContractIdentifiers;
import com.landy.core.rental.contract.implementation.ContractJobReconciler;
import com.landy.core.rental.contract.implementation.ContractJobResultRecorder;
import com.landy.core.rental.contract.implementation.ContractTenantRegistrationManager;
import com.landy.usecases.rental.contract.application.ContractDocumentUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractDraftResponse;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationResponse;
import com.landy.usecases.rental.contract.application.dto.SaveContractDraftCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;

/** 사용자 계약서의 draft 조회·수정과 제외·검수 재요청·임차인 등록을 조립한다. 외부 파일 I/O를 감싸는 트랜잭션을 만들지 않으며 제외 결정만 하나의 쓰기 트랜잭션으로 묶는다. */
@Service
@RequiredArgsConstructor
public class ContractDocumentService implements ContractDocumentUseCase {

    private final ContractDocumentReader contractDocumentReader;
    private final ContractDocumentDecisionWriter contractDocumentDecisionWriter;
    private final ContractJobReconciler contractJobReconciler;
    private final ContractJobResultRecorder contractJobResultRecorder;
    private final ContractDocumentRetryWriter contractDocumentRetryWriter;
    private final ContractTenantRegistrationManager contractTenantRegistrationManager;
    private final ContractDraftInspection contractDraftInspection;
    private final ContractDraftRevisionWriter contractDraftRevisionWriter;

    @Transactional
    @Override
    public ContractDocumentSnapshot discard(Long userId, String jobId, String documentIdValue) {
        UUID documentId = ContractIdentifiers.parse(documentIdValue);
        ContractDocument contractDocument = contractDocumentReader.lockOwned(userId, jobId, documentId);
        contractDocumentDecisionWriter.discard(contractDocument);
        contractJobReconciler.reconcile(contractDocument.getJobPublicId());
        contractJobResultRecorder.recordIfSettled(contractDocument.getJobPublicId());
        contractDocumentDecisionWriter.enqueueDeletion(contractDocument, userId, documentId);
        return contractDocumentReader.snapshot(contractDocument);
    }

    @Override
    public ContractDocumentSnapshot retry(Long userId, String jobId, String documentId, String idempotencyKey) {
        return contractDocumentRetryWriter.request(userId, jobId, documentId, idempotencyKey);
    }

    @Override
    public ContractTenantRegistrationResponse register(
            Long userId,
            String jobId,
            String documentId,
            String idempotencyKey,
            ContractTenantRegistrationCommand command) {
        return contractTenantRegistrationManager.register(userId, jobId, documentId, idempotencyKey, command);
    }

    @Override
    public ContractDraftResponse getDraft(Long userId, String jobId, String documentId) {
        return contractDraftInspection.getDraft(userId, jobId, documentId);
    }

    @Override
    public ContractDraftResponse saveDraft(
            Long userId, String jobId, String documentId, SaveContractDraftCommand command) {
        return contractDraftRevisionWriter.saveDraft(userId, jobId, documentId, command);
    }
}
