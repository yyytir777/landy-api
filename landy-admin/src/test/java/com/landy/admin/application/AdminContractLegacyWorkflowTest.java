package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.admin.application.dto.AdminContractOcrSourceViewResponse;
import com.landy.admin.fixture.AdminContractOcrEntityFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminContractDecisionRecorder;
import com.landy.admin.implementation.AdminContractDocumentReader;
import com.landy.admin.implementation.AdminContractDraftReader;
import com.landy.admin.implementation.AdminContractManualRegistration;
import com.landy.admin.implementation.AdminContractRetryRequester;
import com.landy.admin.implementation.AdminContractSourceViewReader;
import com.landy.admin.implementation.AdminContractStoredDraftReader;
import com.landy.admin.implementation.AdminContractUploadStatusReader;
import com.landy.admin.infra.persistence.AdminContractOcrDocumentQueryRepository;
import com.landy.admin.infra.s3.AdminContractPresignedViewUrl;
import com.landy.admin.infra.s3.AdminContractSourceViewUrlIssuer;
import com.landy.contractocr.application.dto.ContractOcrDocumentRetryPayload;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrSource;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.implementation.ContractOcrAdmissionChecker;
import com.landy.contractocr.implementation.ContractOcrIdempotencyExecutor;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;
import com.landy.contractocr.infra.persistence.ContractOcrSourceRepository;

@ExtendWith(MockitoExtension.class)
class AdminContractLegacyWorkflowTest {

    @Mock
    private AdminContractOcrDocumentQueryRepository documentQueryRepository;

    @Mock
    private ContractOcrDocumentRepository documentRepository;

    @Mock
    private ContractOcrSourceRepository sourceRepository;

    @Mock
    private AdminContractSourceViewUrlIssuer viewUrlIssuer;

    @Mock
    private AdminContractManualRegistration registration;

    @Mock
    private AdminContractDecisionRecorder decisionRecorder;

    @Mock
    private ContractOcrRequestHasher requestHasher;

    @Mock
    private ContractOcrIdempotencyExecutor idempotencyExecutor;

    private AdminContractDocumentService service;
    private ContractOcrDocument document;

    @BeforeEach
    void setUp() {
        document = AdminContractOcrEntityFixture.uploading(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L);
        AdminContractDocumentReader documentReader =
                new AdminContractDocumentReader(documentRepository, documentQueryRepository);
        service = new AdminContractDocumentService(
                documentReader,
                new AdminContractSourceViewReader(documentReader, sourceRepository, viewUrlIssuer),
                registration,
                decisionRecorder,
                mock(AdminContractUploadStatusReader.class),
                new AdminContractRetryRequester(
                        documentRepository,
                        mock(ContractOcrJobRepository.class),
                        requestHasher,
                        idempotencyExecutor,
                        mock(ContractOcrAdmissionChecker.class),
                        mock(ContractOcrJobReconciler.class),
                        mock(ApplicationEventPublisher.class),
                        Clock.systemUTC()),
                new AdminContractDraftReader(documentReader, mock(AdminContractStoredDraftReader.class)));
    }

    @Test
    @DisplayName("업로드 확인 전 source는 열람 URL 대상에서 제외한다")
    void getSourceViewUrlsSkipsAwaitingUpload() {
        UUID documentId = document.getDocumentPublicId();
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(documentId))
                .willReturn(Optional.of(document));
        ContractOcrSource committed =
                AdminContractOcrEntityFixture.committedSource(documentId, document.getJobPublicId(), 7L, 0);
        ContractOcrSource awaiting =
                AdminContractOcrEntityFixture.awaitingSource(documentId, document.getJobPublicId(), 7L, 1);
        given(sourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(documentId))
                .willReturn(List.of(committed, awaiting));
        given(viewUrlIssuer.issue(committed.getObjectKey(), "version-0"))
                .willReturn(new AdminContractPresignedViewUrl(
                        "https://signed.example/0", Instant.parse("2026-08-14T10:10:00Z")));

        AdminContractOcrSourceViewResponse response = service.getSourceViewUrls(1L, documentId);

        assertThat(response.sources()).hasSize(1);
        assertThat(response.sources().getFirst().url()).isEqualTo("https://signed.example/0");
        assertThat(response.sources().getFirst().sourceIndex()).isZero();
    }

    @Test
    @DisplayName("열람 가능한 source가 없으면 NOT_FOUND를 던진다")
    void getSourceViewUrlsFailsWithoutViewableSources() {
        UUID documentId = document.getDocumentPublicId();
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(documentId))
                .willReturn(Optional.of(document));
        given(sourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(documentId))
                .willReturn(List.of(
                        AdminContractOcrEntityFixture.awaitingSource(documentId, document.getJobPublicId(), 7L, 0)));

        assertThatThrownBy(() -> service.getSourceViewUrls(1L, documentId))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_SOURCE_NOT_FOUND);
    }

    @Test
    void legacyListRejectsUppercaseStatus() {
        assertThatThrownBy(() -> service.getDocuments("PENDING", 0, 20))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("재시도 실패 문서는 관리자가 직전 attempt 기준 멱등 키로 다시 분석 요청한다")
    void retriesAnalysisAsAdmin() {
        UUID attemptId = UUID.randomUUID();
        ContractOcrDocument failed = AdminContractOcrEntityFixture.retryableFailed(
                document.getDocumentPublicId(),
                document.getJobPublicId(),
                7L,
                11L,
                attemptId,
                Instant.parse("2026-08-14T10:00:00Z"));
        UUID documentId = failed.getDocumentPublicId();
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(documentId))
                .willReturn(Optional.of(failed));
        given(requestHasher.hashPayload(new ContractOcrDocumentRetryPayload(failed.getJobPublicId(), documentId)))
                .willReturn("payload-hash");

        service.retryAnalysis(99L, documentId);

        verify(idempotencyExecutor)
                .execute(
                        eq("DOCUMENT_RETRY"),
                        eq(7L),
                        eq("admin-retry-" + attemptId),
                        eq("payload-hash"),
                        eq(documentId),
                        any(),
                        any());
    }

    @Test
    @DisplayName("재시도 기준 이전 attempt가 없는 문서는 관리자 재시도를 거절한다")
    void rejectsRetryWithoutPreviousAttempt() {
        UUID documentId = document.getDocumentPublicId();
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(documentId))
                .willReturn(Optional.of(document));

        assertThatThrownBy(() -> service.retryAnalysis(99L, documentId))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE);
        verifyNoInteractions(idempotencyExecutor);
    }
}
