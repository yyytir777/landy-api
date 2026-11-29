package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDate;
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

import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.fixture.AdminContractOcrEntityFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminContractOcrDocumentQueryRepository;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrPreparedDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactWriter;
import com.landy.contractocr.infra.s3.ContractOcrKeyFactory;

@ExtendWith(MockitoExtension.class)
class AdminContractManualRegistrationTest {

    @Mock
    private ContractOcrDocumentRepository documentRepository;

    @Mock
    private AdminContractOcrDocumentQueryRepository documentQueryRepository;

    @Mock
    private ContractOcrDraftArtifactWriter draftWriter;

    @Mock
    private ContractOcrDraftArtifactReader draftReader;

    @Mock
    private AdminContractStoredDraftReader storedDraftReader;

    @Mock
    private AdminContractTenantRegistration tenantRegistration;

    @Mock
    private AdminContractDecisionRecorder decisionRecorder;

    @Mock
    private ContractOcrRequestHasher requestHasher;

    @Mock
    private ContractOcrKeyFactory keyFactory;

    private AdminContractManualRegistration registration;
    private ContractOcrDocument document;
    private final ContractOcrArtifactReference draft = new ContractOcrArtifactReference("draft", "v1", "sha");

    @BeforeEach
    void setUp() {
        document = AdminContractOcrEntityFixture.uploading(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L);
        registration = new AdminContractManualRegistration(
                new AdminContractDocumentReader(documentRepository, documentQueryRepository),
                draftWriter,
                draftReader,
                storedDraftReader,
                tenantRegistration,
                decisionRecorder,
                requestHasher,
                keyFactory);
    }

    @Test
    @DisplayName("아직 제출하지 않은 문서는 파일 쓰기와 등록 없이 거부한다")
    void rejectsUploadingDocument() {
        givenDocument();
        assertThatThrownBy(() -> registration.complete(1L, document.getDocumentPublicId(), values()))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED);
        verifyNoInteractions(draftWriter, decisionRecorder, tenantRegistration);
    }

    @Test
    @DisplayName("OCR attempt 없이 검수 입력을 저장하고 동기 등록 결과를 반환한다")
    void registersWithoutWorkerAttempt() {
        prepareReview();
        AdminContractRegistrationResult response = response();
        given(decisionRecorder.register(any(), eq("prefix"), eq(draft), eq(1), anyString(), any()))
                .willReturn(response);

        assertThat(registration.complete(1L, document.getDocumentPublicId(), values()))
                .isEqualTo(response);
        assertThat(document.getCurrentAttemptPublicId()).isNull();
        ArgumentCaptor<ContractOcrDraftArtifact> artifact = ArgumentCaptor.forClass(ContractOcrDraftArtifact.class);
        verify(draftWriter).prepare(artifact.capture());
        assertThat(artifact.getValue().values().resolvedContractType()).isEqualTo(ContractOcrContractType.PARKING);
        assertThat(artifact.getValue().values().resolvedParkingEnabled()).isTrue();
        assertThat(artifact.getValue().values().vehicleNumber()).isEqualTo("12가3456");
        assertThat(artifact.getValue().warnings()).isEmpty();
        ArgumentCaptor<ContractOcrRegistrationPayload> payload =
                ArgumentCaptor.forClass(ContractOcrRegistrationPayload.class);
        verify(decisionRecorder)
                .register(
                        eq(document.getDocumentPublicId()),
                        eq("prefix"),
                        eq(draft),
                        eq(1),
                        eq("manual-register-" + document.getDocumentPublicId() + "-hash"),
                        payload.capture());
        // 관리자 확정 값은 알림을 켠 등록 입력이고, 해시를 만든 값과 등록에 넘기는 값이 같다.
        assertThat(payload.getValue().notifyEnabled()).isTrue();
        assertThat(payload.getValue().allowContractOverlap()).isFalse();
        assertThat(payload.getValue().values()).isEqualTo(artifact.getValue().values());
        verify(requestHasher).hashPayload(payload.getValue());
        verify(keyFactory)
                .documentPrefix(
                        7L,
                        document.getJobPublicId().toString(),
                        document.getDocumentPublicId().toString());
        verifyNoInteractions(tenantRegistration, storedDraftReader, draftReader);
    }

    @Test
    void explicitOverlapApprovalIsIncludedInTheRegistrationHashAndPayload() {
        prepareReview();
        given(decisionRecorder.register(any(), eq("prefix"), eq(draft), eq(1), anyString(), any()))
                .willReturn(response());
        registration.complete(1L, document.getDocumentPublicId(), values(), true);
        ArgumentCaptor<ContractOcrRegistrationPayload> payload =
                ArgumentCaptor.forClass(ContractOcrRegistrationPayload.class);
        verify(decisionRecorder).register(any(), eq("prefix"), eq(draft), eq(1), anyString(), payload.capture());
        assertThat(payload.getValue().allowContractOverlap()).isTrue();
        verify(requestHasher).hashPayload(payload.getValue());
    }

    @Test
    @DisplayName("등록 검증 실패는 그대로 반환하고 문서를 검수 대기에 남긴다")
    void propagatesRegistrationFailure() {
        prepareReview();
        given(decisionRecorder.register(any(), anyString(), any(), anyInt(), anyString(), any()))
                .willThrow(AdminException.of(AdminErrorCode.TENANT_ROOM_NUMBER_DUPLICATED));

        assertThatThrownBy(() -> registration.complete(1L, document.getDocumentPublicId(), values()))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        assertThat(document.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.PENDING);
    }

    @Test
    @DisplayName("이미 등록한 같은 입력은 등록 영수증으로 재생하고 파일을 다시 쓰지 않는다")
    void replaysRegisteredDocument() {
        document.awaitManualReview();
        document.markRegistered(41L);
        givenDocument();
        given(requestHasher.hashPayload(any())).willReturn("hash");
        given(tenantRegistration.register(any(), any(), any(), anyString(), any()))
                .willReturn(response());

        assertThat(registration
                        .complete(1L, document.getDocumentPublicId(), values())
                        .tenantId())
                .isEqualTo(41L);
        verify(tenantRegistration)
                .register(
                        eq(7L),
                        eq(document.getJobPublicId()),
                        eq(document.getDocumentPublicId()),
                        eq("manual-register-" + document.getDocumentPublicId() + "-hash"),
                        any());
        verifyNoInteractions(draftWriter, decisionRecorder);
    }

    @Test
    @DisplayName("반려된 문서와 빈 입력은 파일 쓰기와 등록 없이 거부한다")
    void rejectsDiscardedDocumentAndMissingValues() {
        document.awaitManualReview();
        document.markDiscarded();
        givenDocument();

        assertThatThrownBy(() -> registration.complete(1L, document.getDocumentPublicId(), values()))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED);
        assertThatThrownBy(() -> registration.complete(1L, document.getDocumentPublicId(), null))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED);
        verifyNoInteractions(draftWriter, decisionRecorder, tenantRegistration);
    }

    // 구 화면처럼 계약 조건을 생략하면 활성 보관 draft의 값을 상속한 뒤 그 결과로 멱등 키와 새 draft를 만든다.
    @Test
    @DisplayName("생략한 계약 조건은 활성 보관 draft에서 상속해 해시·draft·등록에 같은 값을 쓴다")
    void missingTermsInheritFromTheActiveStoredDraft() {
        prepareReview();
        AdminContractOcrEntityFixture.set(document, "storedDocumentStatus", ContractOcrStoredDocumentStatus.ACTIVE);
        ContractOcrArtifactReference stored = new ContractOcrArtifactReference("stored", "v0", "stored-sha");
        given(storedDraftReader.requireActiveDraft(7L, document.getDocumentPublicId()))
                .willReturn(stored);
        ContractOcrDraftValues storedValues = new ContractOcrDraftValues(
                "보관 임차인",
                "101",
                "010-1234-5678",
                100000L,
                0L,
                0L,
                5,
                ContractOcrBillingTiming.POSTPAID,
                ContractOcrBillingCycle.MONTHLY,
                LocalDate.of(2026, 9, 1),
                null,
                ContractOcrContractType.COMMERCIAL,
                true,
                "34나5678");
        given(draftReader.read(stored)).willReturn(new ContractOcrDraftArtifact(storedValues, List.of()));
        given(decisionRecorder.register(any(), anyString(), any(), anyInt(), anyString(), any()))
                .willReturn(response());
        ContractOcrDraftValues legacyValues = new ContractOcrDraftValues(
                "새 임차인", "102", "010-1234-5678", 100000L, 0L, 0L, 5, null, null, LocalDate.of(2026, 9, 1), null);

        registration.complete(1L, document.getDocumentPublicId(), legacyValues);

        ContractOcrDraftValues expected = legacyValues.inheritMissingRegistrationFieldsFrom(storedValues);
        assertThat(expected.billingTiming()).isEqualTo(ContractOcrBillingTiming.POSTPAID);
        assertThat(expected.contractType()).isEqualTo(ContractOcrContractType.COMMERCIAL);
        assertThat(expected.vehicleNumber()).isEqualTo("34나5678");
        verify(requestHasher).hashPayload(new ContractOcrRegistrationPayload(expected, true));
        verify(draftWriter).prepare(new ContractOcrDraftArtifact(expected, List.of()));
        verify(decisionRecorder)
                .register(
                        eq(document.getDocumentPublicId()),
                        eq("prefix"),
                        eq(draft),
                        eq(1),
                        anyString(),
                        eq(new ContractOcrRegistrationPayload(expected, true)));
    }

    // 보관본이 아직 활성이 아니면 상속할 값이 없으므로 기본 조건(선불·월 주기·주거)으로 등록한다.
    @Test
    @DisplayName("활성 보관본이 없는 문서의 생략 조건은 보관 draft를 읽지 않고 기본값으로 정한다")
    void missingTermsWithoutAnActiveDraftUseDefaults() {
        prepareReview();
        given(decisionRecorder.register(any(), anyString(), any(), anyInt(), anyString(), any()))
                .willReturn(response());
        ContractOcrDraftValues legacyValues = new ContractOcrDraftValues(
                "새 임차인", "102", "010-1234-5678", 100000L, 0L, 0L, 5, null, null, LocalDate.of(2026, 9, 1), null);

        registration.complete(1L, document.getDocumentPublicId(), legacyValues);

        ContractOcrDraftValues expected = legacyValues.inheritMissingRegistrationFieldsFrom(null);
        assertThat(expected.contractType()).isEqualTo(ContractOcrContractType.ROOM);
        assertThat(expected.parkingEnabled()).isFalse();
        verify(draftWriter).prepare(new ContractOcrDraftArtifact(expected, List.of()));
        verifyNoInteractions(storedDraftReader, draftReader);
    }

    private void givenDocument() {
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(document.getDocumentPublicId()))
                .willReturn(Optional.of(document));
    }

    private void prepareReview() {
        document.awaitManualReview();
        givenDocument();
        given(requestHasher.hashPayload(any())).willReturn("hash");
        given(keyFactory.documentPrefix(any(), anyString(), anyString())).willReturn("prefix");
        ContractOcrPreparedDraftArtifact prepared =
                new ContractOcrPreparedDraftArtifact(null, new byte[] {1}, "sha", "hex");
        given(draftWriter.prepare(any())).willReturn(prepared);
        given(draftWriter.write("prefix", 1, prepared)).willReturn(draft);
    }

    private AdminContractRegistrationResult response() {
        return new AdminContractRegistrationResult(document.getDocumentPublicId(), 41L);
    }

    private ContractOcrDraftValues values() {
        return new ContractOcrDraftValues(
                "김주차",
                null,
                "01012345678",
                100000L,
                0L,
                0L,
                5,
                null,
                null,
                LocalDate.of(2026, 9, 1),
                null,
                ContractOcrContractType.PARKING,
                true,
                "12가3456");
    }
}
