package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.fixture.ContractDocumentStateFixture;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;
import com.landy.core.rental.contract.implementation.ContractJobReconciler;
import com.landy.core.rental.contract.implementation.ContractJobResultRecorder;
import com.landy.core.rental.contract.implementation.ContractRegistrationValuesResolver;
import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.core.rental.contract.implementation.ContractStoredDocumentManager;
import com.landy.core.rental.contract.implementation.ContractTenantRegistrationManager;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractTenantRegistrationReceiptRepository;
import com.landy.core.rental.contract.infra.s3.ContractDraftArtifactReader;
import com.landy.core.rental.tenant.implementation.TenantRegistrationManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

@ExtendWith(MockitoExtension.class)
class ContractTenantRegistrationManagerTest {

    @Mock
    private ContractDocumentRepository documentRepository;

    @Mock
    private ContractTenantRegistrationReceiptRepository receiptRepository;

    @Mock
    private ContractStoredDocumentManager contractStoredDocumentManager;

    @Mock
    private ContractDraftArtifactReader draftReader;

    @Mock
    private TenantRegistrationManager tenantRegistrationManager;

    @Mock
    private ContractRequestHasher requestHasher;

    @Mock
    private ContractJobReconciler contractJobReconciler;

    @ParameterizedTest
    @CsvSource({
        "ROOM,101,false,,1000000",
        "ROOM,101,true,12가3456,1000000",
        "COMMERCIAL,B동 상가,true,12가3456,1000000",
        "PARKING,,true,,1000000",
        "PARKING,,true,12가3456,1000000",
        "OTHERS,창고 A,false,,1000000",
        "ROOM,101,false,,0",
        "PARKING,,true,,0"
    })
    void ocrRegistrationPreservesContractAndBillingConditions(
            ExternalContractType type, String room, boolean parking, String vehicle, long rentPrice) {
        UUID jobId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        ContractDocument document = reviewRequiredDocument(jobId, documentId);
        ContractDraftValues values = new ContractDraftValues(
                "김랜디",
                room,
                "010-1234-5678",
                rentPrice,
                100_000L,
                100_000_000L,
                1,
                ExternalBillingTiming.POSTPAID,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2028, 7, 31),
                type,
                parking,
                vehicle);
        var command = new ContractTenantRegistrationCommand(values, true);
        givenUnregistered(document, command);
        given(tenantRegistrationManager.create(eq(7L), any())).willReturn(101L);
        ContractTenantRegistrationManager contractTenantRegistrationManager = contractTenantRegistrationManager();

        var response = contractTenantRegistrationManager.register(
                7L, jobId.toString(), documentId.toString(), "registration-key", command);

        ArgumentCaptor<CreateTenantCommand> commandCaptor = ArgumentCaptor.forClass(CreateTenantCommand.class);
        verify(tenantRegistrationManager).create(eq(7L), commandCaptor.capture());
        assertThat(commandCaptor.getValue().rentPrice()).isEqualTo(rentPrice);
        assertThat(commandCaptor.getValue().maintenanceFee()).isEqualTo(100_000L);
        assertThat(commandCaptor.getValue().billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
        assertThat(commandCaptor.getValue().propertyId()).isEqualTo(11L);
        assertThat(commandCaptor.getValue().contractType()).isEqualTo(type);
        assertThat(commandCaptor.getValue().roomNumber()).isEqualTo(room);
        assertThat(commandCaptor.getValue().parkingEnabled()).isEqualTo(parking);
        assertThat(commandCaptor.getValue().vehicleNumber()).isEqualTo(vehicle);
        assertThat(response.tenantId()).isEqualTo(101L);
        assertThat(response.decisionStatus()).isEqualTo(ExternalContractDecisionStatus.REGISTERED);
        verify(contractJobReconciler).reconcile(jobId);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {-1})
    void registrationRejectsMissingOrNegativeRent(Long rentPrice) {
        UUID jobId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        ContractDocument document = reviewRequiredDocument(jobId, documentId);
        var values = new ContractDraftValues(
                "김랜디",
                "101",
                "010-1234-5678",
                rentPrice,
                0L,
                0L,
                1,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 9, 1),
                null,
                ExternalContractType.ROOM,
                false,
                null);
        var command = new ContractTenantRegistrationCommand(values, true);
        givenUnregistered(document, command);

        assertThatThrownBy(() -> contractTenantRegistrationManager()
                        .register(7L, jobId.toString(), documentId.toString(), "registration-key", command))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_DRAFT_INVALID);
        assertThat(document.getDecisionStatus()).isEqualTo(ContractDecisionStatus.PENDING);
        verifyNoInteractions(tenantRegistrationManager, contractJobReconciler);
    }

    @Test
    void legacyRegistrationInheritsBillingAndParkingFromStoredArtifact() {
        UUID jobId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        ContractDocument document = reviewRequiredDocument(jobId, documentId);
        ContractDraftValues rnValues = new ContractDraftValues(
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
        ContractDraftValues storedValues = new ContractDraftValues(
                "김랜디",
                "101",
                "010-1234-5678",
                1_000_000L,
                100_000L,
                100_000_000L,
                1,
                ExternalBillingTiming.POSTPAID,
                null,
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2028, 7, 31),
                ExternalContractType.ROOM,
                true,
                "12가3456");
        ContractArtifactReference reference = new ContractArtifactReference("draft-1", "v1", "checksum-1");
        var command = new ContractTenantRegistrationCommand(rnValues, true);
        givenUnregistered(document, command);
        given(contractStoredDocumentManager.getActiveOwned(7L, documentId))
                .willReturn(new ContractStoredDocumentSnapshot(
                        documentId,
                        7L,
                        11L,
                        "stored/users/7/documents/",
                        ContractStoredDocumentStatus.ACTIVE,
                        reference,
                        1,
                        0,
                        LocalDateTime.parse("2026-08-02T10:00:00"),
                        LocalDateTime.parse("2026-08-02T10:00:00")));
        given(draftReader.read(reference)).willReturn(new ContractDraftArtifact(storedValues, List.of()));
        given(tenantRegistrationManager.create(eq(7L), any())).willReturn(101L);

        contractTenantRegistrationManager()
                .register(7L, jobId.toString(), documentId.toString(), "registration-key", command);

        ArgumentCaptor<CreateTenantCommand> commandCaptor = ArgumentCaptor.forClass(CreateTenantCommand.class);
        verify(tenantRegistrationManager).create(eq(7L), commandCaptor.capture());
        assertThat(commandCaptor.getValue().billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
        assertThat(commandCaptor.getValue().parkingEnabled()).isTrue();
        assertThat(commandCaptor.getValue().vehicleNumber()).isEqualTo("12가3456");
    }

    private static ContractDocument reviewRequiredDocument(UUID jobId, UUID documentId) {
        ContractDocument document = ContractDocument.create(documentId, jobId, 7L, 11L, 0);
        return ContractDocumentStateFixture.reviewRequired(document, UUID.randomUUID(), 0);
    }

    private void givenUnregistered(ContractDocument document, ContractTenantRegistrationCommand command) {
        UUID documentId = document.getDocumentPublicId();
        given(documentRepository.findByDocumentPublicIdForUpdate(documentId)).willReturn(Optional.of(document));
        given(receiptRepository.findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(7L, documentId))
                .willReturn(Optional.empty());
        given(requestHasher.hashIdempotencyKey("registration-key")).willReturn("key-hash");
        given(requestHasher.hashPayload(command)).willReturn("payload-hash");
    }

    private ContractTenantRegistrationManager contractTenantRegistrationManager() {
        return new ContractTenantRegistrationManager(
                org.mockito.Mockito.mock(com.landy.core.usage.implementation.UsageAllowanceManager.class),
                documentRepository,
                receiptRepository,
                new ContractRegistrationValuesResolver(contractStoredDocumentManager, draftReader),
                tenantRegistrationManager,
                requestHasher,
                contractJobReconciler,
                mock(ContractJobResultRecorder.class));
    }
}
