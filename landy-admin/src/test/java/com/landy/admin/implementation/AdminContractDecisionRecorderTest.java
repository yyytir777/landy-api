package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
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
import com.landy.admin.fixture.AdminContractOcrEntityFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrSource;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.implementation.ContractOcrAnalysisRetention;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrJobResultRecorder;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxAppender;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrSourceRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;

/** 관리자 결정 트랜잭션이 사용자 경로와 같은 행을 같은 순서로 바꾸고 사라진 사용자 경로 리스너의 일을 직접 하는지 확인한다. */
@ExtendWith(MockitoExtension.class)
class AdminContractDecisionRecorderTest {

    private static final UUID DOCUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000021");
    private static final UUID JOB_ID = UUID.fromString("00000000-0000-0000-0000-000000000020");
    private static final String PREFIX = "temporary/users/7/jobs/" + JOB_ID + "/documents/" + DOCUMENT_ID + "/";
    private static final ContractOcrArtifactReference DRAFT =
            new ContractOcrArtifactReference(PREFIX + "review/revisions/1/ab.json", "draft-v1", "draft-sha");
    private static final ContractOcrRegistrationPayload PAYLOAD = new ContractOcrRegistrationPayload(null, true);

    @Mock
    private ContractOcrDocumentRepository documentRepository;

    @Mock
    private ContractOcrStoredDocumentRepository storedDocumentRepository;

    @Mock
    private ContractOcrSourceRepository sourceRepository;

    @Mock
    private ContractOcrStorageOutboxAppender storageOutboxAppender;

    @Mock
    private AdminContractTenantRegistration tenantRegistration;

    @Mock
    private ContractOcrJobReconciler jobReconciler;

    @Mock
    private ContractOcrJobResultRecorder jobResultRecorder;

    @Mock
    private ContractOcrAnalysisRetention analysisRetention;

    @Mock
    private AdminUsageSettlement usageSettlement;

    private AdminContractDecisionRecorder recorder;
    private ContractOcrDocument document;

    @BeforeEach
    void setUp() {
        recorder = new AdminContractDecisionRecorder(
                documentRepository,
                storedDocumentRepository,
                sourceRepository,
                storageOutboxAppender,
                tenantRegistration,
                jobReconciler,
                jobResultRecorder,
                analysisRetention,
                usageSettlement);
        document = AdminContractOcrEntityFixture.reviewRequired(DOCUMENT_ID, JOB_ID, 7L, 11L);
        org.mockito.Mockito.lenient()
                .when(documentRepository.findOwnerIdByDocumentPublicId(DOCUMENT_ID))
                .thenAnswer(invocation -> Optional.of(document.getUserId()));
    }

    @Test
    @DisplayName("등록은 검수 확정·보관 행·원본과 draft 보존 적재를 먼저 반영한 뒤 같은 트랜잭션에서 임차인을 등록한다")
    void registrationStagesTheDraftBeforeRegistering() {
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(document));
        given(storedDocumentRepository.findOwnedForUpdate(DOCUMENT_ID, 7L)).willReturn(Optional.empty());
        given(storedDocumentRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));
        ContractOcrSource first = AdminContractOcrEntityFixture.committedSource(DOCUMENT_ID, JOB_ID, 7L, 0);
        ContractOcrSource second = AdminContractOcrEntityFixture.committedSource(DOCUMENT_ID, JOB_ID, 7L, 1);
        given(sourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(DOCUMENT_ID))
                .willReturn(List.of(first, second));
        AdminContractRegistrationResult registered = new AdminContractRegistrationResult(DOCUMENT_ID, 41L);
        given(tenantRegistration.register(7L, JOB_ID, DOCUMENT_ID, "key", PAYLOAD))
                .willReturn(registered);

        assertThat(recorder.register(DOCUMENT_ID, PREFIX, DRAFT, 1, "key", PAYLOAD))
                .isSameAs(registered);

        assertThat(document.getDraftRevision()).isEqualTo(1);
        assertThat(document.getStoredDocumentStatus()).isEqualTo(ContractOcrStoredDocumentStatus.STORING);
        ArgumentCaptor<ContractOcrStoredDocument> stored = ArgumentCaptor.forClass(ContractOcrStoredDocument.class);
        verify(storedDocumentRepository).save(stored.capture());
        assertThat(stored.getValue().draftReference()).isEqualTo(DRAFT);
        assertThat(stored.getValue().getS3Prefix()).isEqualTo(PREFIX);
        assertThat(stored.getValue().getDraftRevision()).isEqualTo(1);
        InOrder order = inOrder(storageOutboxAppender, documentRepository, tenantRegistration);
        order.verify(storageOutboxAppender)
                .enqueueDraftPromotion(
                        DOCUMENT_ID, 1, DRAFT, List.of(first.artifactReference(), second.artifactReference(), DRAFT));
        order.verify(documentRepository).flush();
        order.verify(tenantRegistration).register(7L, JOB_ID, DOCUMENT_ID, "key", PAYLOAD);
    }

    @Test
    @DisplayName("기존 보관 행은 소유자·건물·경로가 같을 때만 새 검수 draft로 바꾼다")
    void existingStoredDocumentMustMatchTheDocument() {
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(document));
        ContractOcrStoredDocument other = ContractOcrStoredDocument.storing(DOCUMENT_ID, 7L, 11L, "other/");
        given(storedDocumentRepository.findOwnedForUpdate(DOCUMENT_ID, 7L)).willReturn(Optional.of(other));

        assertThatThrownBy(() -> recorder.register(DOCUMENT_ID, PREFIX, DRAFT, 1, "key", PAYLOAD))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(storageOutboxAppender, tenantRegistration);
    }

    @Test
    @DisplayName("이미 등록된 문서는 검수 확정·보존 적재 없이 등록 영수증으로 재생한다")
    void registeredDocumentOnlyReplays() {
        ContractOcrDocument registered = AdminContractOcrEntityFixture.decided(
                DOCUMENT_ID, JOB_ID, 7L, ContractOcrDecisionStatus.REGISTERED, 41L);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(registered));

        recorder.register(DOCUMENT_ID, PREFIX, DRAFT, 1, "key", PAYLOAD);

        verify(tenantRegistration).register(7L, JOB_ID, DOCUMENT_ID, "key", PAYLOAD);
        assertThat(registered.getDraftRevision()).isZero();
        verifyNoInteractions(storedDocumentRepository, sourceRepository, storageOutboxAppender);
    }

    @Test
    @DisplayName("제출 전이거나 반려된 문서와 없는 문서는 등록 결정을 남기지 않는다")
    void invalidRegistrationTargetsAreRejected() {
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID))
                .willReturn(Optional.of(AdminContractOcrEntityFixture.uploading(DOCUMENT_ID, JOB_ID, 7L, 11L)))
                .willReturn(Optional.of(AdminContractOcrEntityFixture.decided(
                        DOCUMENT_ID, JOB_ID, 7L, ContractOcrDecisionStatus.DISCARDED, null)))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> recorder.register(DOCUMENT_ID, PREFIX, DRAFT, 1, "key", PAYLOAD))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED);
        assertThatThrownBy(() -> recorder.register(DOCUMENT_ID, PREFIX, DRAFT, 1, "key", PAYLOAD))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED);
        assertThatThrownBy(() -> recorder.register(DOCUMENT_ID, PREFIX, DRAFT, 1, "key", PAYLOAD))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        verifyNoInteractions(storedDocumentRepository, storageOutboxAppender, tenantRegistration);
    }

    @Test
    @DisplayName("반려는 원본을 삭제하지 않고 집계·결과 알림과 분석 개인정보 정리를 확정한다")
    void rejectionPreservesSourcesAndErasesAnalysesInTheDecision() {
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(document));
        ContractOcrSource source = AdminContractOcrEntityFixture.committedSource(DOCUMENT_ID, JOB_ID, 7L, 0);
        given(sourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(DOCUMENT_ID))
                .willReturn(List.of(source));

        recorder.reject(DOCUMENT_ID, "UNREADABLE", true, "서명 부분을 다시 촬영해 주세요.");

        assertThat(document.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.DISCARDED);
        assertThat(document.getRejectionReason()).isEqualTo("UNREADABLE");
        assertThat(document.isResultNotificationSuppressed()).isFalse();
        assertThat(document.getRejectionNotificationMessage()).isEqualTo("서명 부분을 다시 촬영해 주세요.");
        InOrder order =
                inOrder(documentRepository, jobReconciler, jobResultRecorder, storageOutboxAppender, analysisRetention);
        order.verify(documentRepository).flush();
        order.verify(jobReconciler).reconcile(JOB_ID);
        order.verify(jobResultRecorder).recordIfSettled(JOB_ID);
        order.verify(storageOutboxAppender)
                .preserveRejectedSources(JOB_ID, DOCUMENT_ID, List.of(source.artifactReference()));
        order.verify(analysisRetention).eraseForDocument(DOCUMENT_ID);
        verify(storageOutboxAppender, never()).enqueuePurge(any(), any());
    }

    @Test
    @DisplayName("이미 반려된 문서의 재요청도 첫 사유와 원본을 보존하고 분석 정리를 다시 한다")
    void repeatedRejectionPreservesSourcesWithoutChangingTheReason() {
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(document));
        recorder.reject(DOCUMENT_ID, "UNREADABLE", true);

        recorder.reject(DOCUMENT_ID, "DUPLICATE", false);

        assertThat(document.getRejectionReason()).isEqualTo("UNREADABLE");
        assertThat(document.isResultNotificationSuppressed()).isFalse();
        verify(storageOutboxAppender, never()).enqueuePurge(any(), any());
        verify(analysisRetention, org.mockito.Mockito.times(2)).eraseForDocument(DOCUMENT_ID);
    }

    @Test
    @DisplayName("무알림 반려의 재요청도 첫 알림 정책과 원본을 보존하고 분석 정리를 수행한다")
    void silentRejectionKeepsItsPolicyOnNotifyingReplay() {
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(document));

        recorder.reject(DOCUMENT_ID, "DUPLICATE", false);
        recorder.reject(DOCUMENT_ID, "UNREADABLE", true);

        assertThat(document.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.DISCARDED);
        assertThat(document.getRejectionReason()).isEqualTo("DUPLICATE");
        assertThat(document.isResultNotificationSuppressed()).isTrue();
        verify(jobResultRecorder, org.mockito.Mockito.times(2)).recordIfSettled(JOB_ID);
        verify(storageOutboxAppender, never()).enqueuePurge(any(), any());
        verify(analysisRetention, org.mockito.Mockito.times(2)).eraseForDocument(DOCUMENT_ID);
    }

    @Test
    @DisplayName("제출 전·등록된 문서의 반려는 검수 완료 불가이고 집계·삭제·분석 정리를 하지 않는다")
    void invalidRejectionHasNoSideEffects() {
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID))
                .willReturn(Optional.of(AdminContractOcrEntityFixture.uploading(DOCUMENT_ID, JOB_ID, 7L, 11L)))
                .willReturn(Optional.of(AdminContractOcrEntityFixture.decided(
                        DOCUMENT_ID, JOB_ID, 7L, ContractOcrDecisionStatus.REGISTERED, 41L)));

        assertThatThrownBy(() -> recorder.reject(DOCUMENT_ID, "UNREADABLE", true))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED);
        assertThatThrownBy(() -> recorder.reject(DOCUMENT_ID, "UNREADABLE", true))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED);
        verify(documentRepository, never()).flush();
        verifyNoInteractions(jobReconciler, jobResultRecorder, storageOutboxAppender, analysisRetention);
    }
}
