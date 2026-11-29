package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.application.dto.AdminTenantRegistrationCommand;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.fixture.AdminContractOcrEntityFixture;
import com.landy.admin.infra.persistence.AdminTenantRepository;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrTenantRegistrationReceipt;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrJobResultRecorder;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrTenantRegistrationReceiptRepository;

/** 계약서로 임차인을 등록하는 단계가 사용자 앱 등록과 같은 판정·순서·영수증으로 문서 결정을 확정하는지 확인한다. */
@ExtendWith(MockitoExtension.class)
class AdminContractTenantRegistrationTest {

    private static final UUID DOCUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000021");
    private static final UUID JOB_ID = UUID.fromString("00000000-0000-0000-0000-000000000020");
    private static final String KEY = "manual-auto-attempt";

    @Mock
    private ContractOcrDocumentRepository documentRepository;

    @Mock
    private ContractOcrTenantRegistrationReceiptRepository receiptRepository;

    @Mock
    private AdminContractRegistrationValues registrationValues;

    @Mock
    private AdminTenantRegistrar tenantRegistrar;

    @Mock
    private ContractOcrRequestHasher requestHasher;

    @Mock
    private ContractOcrJobReconciler jobReconciler;

    @Mock
    private ContractOcrJobResultRecorder jobResultRecorder;

    @Mock
    private AdminContractPropertyResolver propertyResolver;

    @Mock
    private AdminTenantRepository tenantRepository;

    @Mock
    private AdminUsageSettlement usageSettlement;

    private AdminContractTenantRegistration registration;
    private ContractOcrDocument document;

    @BeforeEach
    void setUp() {
        registration = new AdminContractTenantRegistration(
                documentRepository,
                receiptRepository,
                registrationValues,
                tenantRegistrar,
                requestHasher,
                jobReconciler,
                jobResultRecorder,
                propertyResolver,
                tenantRepository,
                usageSettlement);
        document = AdminContractOcrEntityFixture.reviewRequired(DOCUMENT_ID, JOB_ID, 7L, 11L);
    }

    @Test
    @DisplayName("처음 등록은 임차인 생성·문서 결정·영수증·집계·결과 알림을 순서대로 확정한다")
    void firstRegistrationLinksTenantAndStoresReceiptBeforeSettlingTheUpload() {
        ContractOcrRegistrationPayload payload = new ContractOcrRegistrationPayload(parkingValues(), true);
        givenHashes(payload);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(document));
        given(receiptRepository.findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(7L, DOCUMENT_ID))
                .willReturn(Optional.empty());
        given(registrationValues.resolveRegistrationFields(7L, DOCUMENT_ID, payload.values()))
                .willReturn(payload.values());
        given(registrationValues.validate(payload.values())).willReturn(payload.values());
        given(tenantRegistrar.create(any(), any())).willReturn(41L);

        AdminContractRegistrationResult result = registration.register(7L, JOB_ID, DOCUMENT_ID, KEY, payload);
        verify(usageSettlement).lockAccount(7L);
        verify(usageSettlement)
                .settle(
                        7L,
                        com.landy.admin.domain.type.AdminUsageFeature.CONTRACT_REGISTRATION,
                        DOCUMENT_ID.toString(),
                        true);

        assertThat(result).isEqualTo(new AdminContractRegistrationResult(DOCUMENT_ID, 41L, 11L));
        assertThat(document.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.REGISTERED);
        assertThat(document.getTenantId()).isEqualTo(41L);
        ArgumentCaptor<AdminTenantRegistrationCommand> command =
                ArgumentCaptor.forClass(AdminTenantRegistrationCommand.class);
        ArgumentCaptor<ContractOcrTenantRegistrationReceipt> receipt =
                ArgumentCaptor.forClass(ContractOcrTenantRegistrationReceipt.class);
        InOrder order = inOrder(tenantRegistrar, receiptRepository, jobReconciler, jobResultRecorder);
        order.verify(tenantRegistrar).create(org.mockito.ArgumentMatchers.eq(7L), command.capture());
        order.verify(receiptRepository).save(receipt.capture());
        order.verify(jobReconciler).reconcile(JOB_ID);
        order.verify(jobResultRecorder).recordIfSettled(JOB_ID);
        assertThat(command.getValue())
                .isEqualTo(new AdminTenantRegistrationCommand(
                        "김주차",
                        null,
                        "010-1234-5678",
                        100000L,
                        null,
                        0L,
                        5,
                        AdminBillingTiming.PREPAID,
                        AdminRentChargeFrequency.MONTHLY,
                        LocalDate.of(2026, 9, 1),
                        null,
                        true,
                        11L,
                        AdminContractType.PARKING,
                        true,
                        "12가3456",
                        null));
        assertThat(receipt.getValue().getDocumentPublicId()).isEqualTo(DOCUMENT_ID);
        assertThat(receipt.getValue().getUserId()).isEqualTo(7L);
        assertThat(receipt.getValue().getIdempotencyKeyHash()).isEqualTo("key-hash");
        assertThat(receipt.getValue().getPayloadHash()).isEqualTo("payload-hash");
        assertThat(receipt.getValue().getTenantId()).isEqualTo(41L);
    }

    @Test
    @DisplayName("등록 영수증이 있으면 같은 키·payload만 기존 임차인으로 재생하고 아무것도 다시 쓰지 않는다")
    void existingReceiptReplaysOnlyTheSameRequest() {
        ContractOcrRegistrationPayload payload = new ContractOcrRegistrationPayload(parkingValues(), true);
        givenHashes(payload);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(document));
        given(receiptRepository.findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(7L, DOCUMENT_ID))
                .willReturn(Optional.of(
                        ContractOcrTenantRegistrationReceipt.create(DOCUMENT_ID, 7L, "key-hash", "payload-hash", 41L)));

        assertThat(registration.register(7L, JOB_ID, DOCUMENT_ID, KEY, payload).tenantId())
                .isEqualTo(41L);
        verifyNoInteractions(registrationValues, tenantRegistrar, jobReconciler, jobResultRecorder);
        verify(receiptRepository, never()).save(any());
    }

    @Test
    @DisplayName("다른 키나 다른 payload의 재요청은 등록 불가·멱등 충돌로 거절한다")
    void differentReplayIsRejected() {
        ContractOcrRegistrationPayload payload = new ContractOcrRegistrationPayload(parkingValues(), true);
        givenHashes(payload);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(document));
        given(receiptRepository.findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(7L, DOCUMENT_ID))
                .willReturn(Optional.of(
                        ContractOcrTenantRegistrationReceipt.create(DOCUMENT_ID, 7L, "other-key", "payload-hash", 41L)))
                .willReturn(Optional.of(
                        ContractOcrTenantRegistrationReceipt.create(DOCUMENT_ID, 7L, "key-hash", "other", 41L)));

        assertThatThrownBy(() -> registration.register(7L, JOB_ID, DOCUMENT_ID, KEY, payload))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_REGISTRATION_NOT_ALLOWED);
        assertThatThrownBy(() -> registration.register(7L, JOB_ID, DOCUMENT_ID, KEY, payload))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        verifyNoInteractions(tenantRegistrar);
    }

    @Test
    @DisplayName("다른 소유자·업로드의 문서와 없는 문서는 같은 문서 없음 오류다")
    void foreignOrMissingDocumentIsNotFound() {
        ContractOcrRegistrationPayload payload = new ContractOcrRegistrationPayload(parkingValues(), true);
        givenHashes(payload);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID))
                .willReturn(Optional.of(document))
                .willReturn(Optional.of(document))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> registration.register(8L, JOB_ID, DOCUMENT_ID, KEY, payload))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        assertThatThrownBy(() -> registration.register(7L, UUID.randomUUID(), DOCUMENT_ID, KEY, payload))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        assertThatThrownBy(() -> registration.register(7L, JOB_ID, DOCUMENT_ID, KEY, payload))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        verifyNoInteractions(receiptRepository, tenantRegistrar);
    }

    @Test
    @DisplayName("검수 대기가 아니거나 결정된 문서는 영수증이 없으면 등록하지 않는다")
    void onlyPendingReviewDocumentsRegister() {
        ContractOcrRegistrationPayload payload = new ContractOcrRegistrationPayload(parkingValues(), true);
        givenHashes(payload);
        ContractOcrDocument discarded = AdminContractOcrEntityFixture.decided(
                DOCUMENT_ID, JOB_ID, 7L, ContractOcrDecisionStatus.DISCARDED, null);
        ContractOcrDocument uploading = AdminContractOcrEntityFixture.uploading(DOCUMENT_ID, JOB_ID, 7L, 11L);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID))
                .willReturn(Optional.of(discarded))
                .willReturn(Optional.of(uploading));
        given(receiptRepository.findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(7L, DOCUMENT_ID))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> registration.register(7L, JOB_ID, DOCUMENT_ID, KEY, payload))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_REGISTRATION_NOT_ALLOWED);
        assertThatThrownBy(() -> registration.register(7L, JOB_ID, DOCUMENT_ID, KEY, payload))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_REGISTRATION_NOT_ALLOWED);
        verifyNoInteractions(registrationValues, tenantRegistrar);
    }

    @Test
    @DisplayName("보완·검증된 값의 빈 청구 조건과 계약 유형은 선불·월 주기·주거로, 주차 이용은 유형으로 해석한다")
    void resolvedValuesUseRegistrationDefaults() {
        ContractOcrDraftValues requested = new ContractOcrDraftValues(
                "임차인",
                "101",
                "010-1234-5678",
                500000L,
                50000L,
                1000000L,
                10,
                null,
                null,
                LocalDate.of(2026, 9, 1),
                null);
        ContractOcrRegistrationPayload payload = new ContractOcrRegistrationPayload(requested, false);
        givenHashes(payload);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(document));
        given(receiptRepository.findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(7L, DOCUMENT_ID))
                .willReturn(Optional.empty());
        given(registrationValues.resolveRegistrationFields(7L, DOCUMENT_ID, requested))
                .willReturn(requested);
        given(registrationValues.validate(requested)).willReturn(requested);
        given(tenantRegistrar.create(any(), any())).willReturn(41L);

        registration.register(7L, JOB_ID, DOCUMENT_ID, KEY, payload);

        ArgumentCaptor<AdminTenantRegistrationCommand> command =
                ArgumentCaptor.forClass(AdminTenantRegistrationCommand.class);
        verify(tenantRegistrar).create(anyLong(), command.capture());
        assertThat(command.getValue().billingTiming()).isEqualTo(AdminBillingTiming.PREPAID);
        assertThat(command.getValue().rentChargeFrequency()).isEqualTo(AdminRentChargeFrequency.MONTHLY);
        assertThat(command.getValue().contractType()).isEqualTo(AdminContractType.ROOM);
        assertThat(command.getValue().parkingEnabled()).isFalse();
        assertThat(command.getValue().notifyEnabled()).isFalse();
        assertThat(command.getValue().propertyId()).isEqualTo(11L);
        assertThat(command.getValue().dueAlimtalkEnabled()).isNull();
    }

    private void givenHashes(ContractOcrRegistrationPayload payload) {
        given(requestHasher.hashIdempotencyKey(KEY)).willReturn("key-hash");
        given(requestHasher.hashPayload(payload)).willReturn("payload-hash");
    }

    private ContractOcrDraftValues parkingValues() {
        return new ContractOcrDraftValues(
                "김주차",
                null,
                "010-1234-5678",
                100000L,
                null,
                0L,
                5,
                ContractOcrBillingTiming.PREPAID,
                ContractOcrBillingCycle.MONTHLY,
                LocalDate.of(2026, 9, 1),
                null,
                ContractOcrContractType.PARKING,
                true,
                "12가3456");
    }
}
