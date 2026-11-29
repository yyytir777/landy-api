package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;
import com.landy.core.rental.contract.implementation.ContractDocumentReader;
import com.landy.core.rental.contract.implementation.ContractDraftInspection;
import com.landy.core.rental.contract.implementation.ContractDraftRevisionWriter;
import com.landy.core.rental.contract.implementation.ContractStoredDocumentManager;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.s3.ContractDraftArtifactReader;
import com.landy.core.rental.contract.infra.s3.ContractDraftArtifactWriter;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.SaveContractDraftCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

@ExtendWith(MockitoExtension.class)
class ContractDocumentDraftTest {

    @Mock
    private ContractStoredDocumentManager contractStoredDocumentManager;

    @Mock
    private ContractDocumentRepository documentRepository;

    @Mock
    private ContractDraftArtifactReader draftReader;

    @Mock
    private ContractDraftArtifactWriter draftWriter;

    private ContractDocumentService service;
    private UUID jobId;
    private UUID documentId;
    private ContractStoredDocumentSnapshot current;

    @BeforeEach
    void setUp() {
        service = new ContractDocumentService(
                org.mockito.Mockito.mock(ContractDocumentReader.class),
                org.mockito.Mockito.mock(
                        com.landy.core.rental.contract.implementation.ContractDocumentDecisionWriter.class),
                org.mockito.Mockito.mock(com.landy.core.rental.contract.implementation.ContractJobReconciler.class),
                org.mockito.Mockito.mock(com.landy.core.rental.contract.implementation.ContractJobResultRecorder.class),
                org.mockito.Mockito.mock(
                        com.landy.core.rental.contract.implementation.ContractDocumentRetryWriter.class),
                org.mockito.Mockito.mock(
                        com.landy.core.rental.contract.implementation.ContractTenantRegistrationManager.class),
                new ContractDraftInspection(
                        contractStoredDocumentManager,
                        new ContractDocumentReader(
                                org.mockito.Mockito.mock(
                                        com.landy.core.usage.implementation.UsageAllowanceManager.class),
                                documentRepository,
                                null,
                                null),
                        draftReader),
                new ContractDraftRevisionWriter(
                        contractStoredDocumentManager,
                        new ContractDocumentReader(
                                org.mockito.Mockito.mock(
                                        com.landy.core.usage.implementation.UsageAllowanceManager.class),
                                documentRepository,
                                null,
                                null),
                        draftReader,
                        draftWriter));
        jobId = UUID.randomUUID();
        documentId = UUID.randomUUID();
        ContractDocument document = ContractDocument.create(documentId, jobId, 7L, 11L, 0);
        given(documentRepository.findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(documentId, 7L))
                .willReturn(Optional.of(document));
        current = snapshot(0, new ContractArtifactReference("draft-0", "v0", "checksum-0"));
        given(contractStoredDocumentManager.getActiveOwned(7L, documentId)).willReturn(current);
    }

    @Test
    @DisplayName("현재 revision + 1을 새 revision으로 저장하고, 필드가 모두 있으면 저장된 artifact를 읽지 않는다")
    void savesNextRevision() {
        SaveContractDraftCommand command = new SaveContractDraftCommand(1, values());
        ContractPreparedDraftArtifact prepared = new ContractPreparedDraftArtifact(
                new ContractDraftArtifact(values(), List.of()), new byte[] {1}, "checksum-1", "hex-1");
        ContractArtifactReference next = new ContractArtifactReference("draft-1", "v1", "checksum-1");
        ContractStoredDocumentSnapshot updated = snapshot(1, next);
        given(draftWriter.prepare(org.mockito.ArgumentMatchers.any())).willReturn(prepared);
        given(draftWriter.write("stored/users/7/documents/", 1, prepared)).willReturn(next);
        given(contractStoredDocumentManager.replaceDraft(7L, documentId, 0, current.draftReference(), next, 0))
                .willReturn(new ContractStoredDraftUpdateResult(true, updated));

        var response = service.saveDraft(7L, jobId.toString(), documentId.toString(), command);

        assertThat(response.clientRevision()).isEqualTo(1);
        assertThat(response.values()).isEqualTo(values());
        verify(draftReader, never()).read(any());
    }

    @Test
    @DisplayName("구버전 RN이 billingTiming을 생략하면 현재 artifact의 POSTPAID를 새 revision에 보존한다")
    void missingBillingTimingInheritsCurrentArtifactValue() {
        ContractDraftValues currentValues = values(ExternalBillingTiming.POSTPAID);
        ContractDraftValues requestedValues = missingTimingValues();
        SaveContractDraftCommand command = new SaveContractDraftCommand(1, requestedValues);
        ContractPreparedDraftArtifact prepared = new ContractPreparedDraftArtifact(
                new ContractDraftArtifact(currentValues, List.of()), new byte[] {1}, "checksum-1", "hex-1");
        ContractArtifactReference next = new ContractArtifactReference("draft-1", "v1", "checksum-1");
        ContractStoredDocumentSnapshot updated = snapshot(1, next);
        given(draftReader.read(current.draftReference()))
                .willReturn(new ContractDraftArtifact(currentValues, List.of()));
        given(draftWriter.prepare(any())).willReturn(prepared);
        given(draftWriter.write("stored/users/7/documents/", 1, prepared)).willReturn(next);
        given(contractStoredDocumentManager.replaceDraft(7L, documentId, 0, current.draftReference(), next, 0))
                .willReturn(new ContractStoredDraftUpdateResult(true, updated));

        var response = service.saveDraft(7L, jobId.toString(), documentId.toString(), command);

        ArgumentCaptor<ContractDraftArtifact> artifactCaptor = ArgumentCaptor.forClass(ContractDraftArtifact.class);
        verify(draftWriter).prepare(artifactCaptor.capture());
        assertThat(artifactCaptor.getValue().values().billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
        assertThat(response.values().billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
    }

    @Test
    @DisplayName("현재 revision 이하나 건너뛴 revision은 S3 쓰기 전에 409로 거절한다")
    void rejectsStaleOrSkippedRevisionBeforeWriting() {
        for (int revision : new int[] {0, 2}) {
            assertThatThrownBy(() -> service.saveDraft(
                            7L,
                            jobId.toString(),
                            documentId.toString(),
                            new SaveContractDraftCommand(revision, values())))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.CONTRACT_OCR_DRAFT_REVISION_CONFLICT);
        }
        verify(draftWriter, never())
                .write(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.any());
    }

    private ContractStoredDocumentSnapshot snapshot(int revision, ContractArtifactReference draft) {
        return new ContractStoredDocumentSnapshot(
                documentId,
                7L,
                11L,
                "stored/users/7/documents/",
                ContractStoredDocumentStatus.ACTIVE,
                draft,
                revision,
                0,
                LocalDateTime.parse("2026-08-02T10:00:00"),
                LocalDateTime.parse("2026-08-02T10:00:00"));
    }

    @Test
    @DisplayName("연 주기+후불 조합이 되는 draft 저장은 즉시 422로 거절된다")
    void rejectsDraftSaveResultingInYearlyPostpaid() {
        ContractDraftValues requestedValues = new ContractDraftValues(
                "김랜디",
                "101",
                "010-1234-5678",
                1_000_000L,
                100_000L,
                100_000_000L,
                1,
                ExternalBillingTiming.POSTPAID,
                ExternalBillingCycle.ONE_TIME,
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2028, 7, 31),
                ExternalContractType.ROOM,
                false,
                null);
        SaveContractDraftCommand command = new SaveContractDraftCommand(1, requestedValues);

        assertThatThrownBy(() -> service.saveDraft(7L, jobId.toString(), documentId.toString(), command))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_BILLING_CYCLE_TIMING_INVALID);
    }

    private ContractDraftValues values() {
        return values(ExternalBillingTiming.PREPAID);
    }

    private ContractDraftValues values(ExternalBillingTiming billingTiming) {
        return new ContractDraftValues(
                "김랜디",
                "101",
                "010-1234-5678",
                1_000_000L,
                100_000L,
                100_000_000L,
                1,
                billingTiming,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2028, 7, 31),
                ExternalContractType.ROOM,
                false,
                null);
    }

    private ContractDraftValues missingTimingValues() {
        return new ContractDraftValues(
                "김랜디",
                "101",
                "010-1234-5678",
                1_000_000L,
                100_000L,
                100_000_000L,
                1,
                null,
                null,
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2028, 7, 31));
    }
}
