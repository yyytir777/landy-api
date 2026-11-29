package com.landy.contractocr.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import com.landy.contractocr.ContractOcrLegacyFixtures;
import com.landy.contractocr.application.ContractOcrLegacyAutoRegistrationPort;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.global.exception.ContractDraftArtifactInvalidException;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractOcrRegistrationRejectedException;
import com.landy.contractocr.global.exception.ContractOcrRetryableException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;
import com.landy.contractocr.infra.slack.SlackContractOcrLegacyOpsNotifier;

@ExtendWith(MockitoExtension.class)
class ContractOcrLegacyAutoRegistrarTest {

    private static final ContractOcrArtifactReference DRAFT =
            new ContractOcrArtifactReference("key", "version", "checksum");

    @Mock
    private ContractOcrDocumentRepository documentRepository;

    @Mock
    private ContractOcrDraftArtifactReader draftReader;

    @Mock
    private ContractOcrLegacyAutoRegistrationPort registrationPort;

    @Mock
    private ContractOcrJobResultNotifier jobResultNotifier;

    @Mock
    private SlackContractOcrLegacyOpsNotifier opsNotifier;

    private ContractOcrDocument document;
    private UUID attemptId;

    @BeforeEach
    void setUp() {
        document = ContractOcrLegacyFixtures.reviewRequiredDocument(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L);
        attemptId = UUID.randomUUID();
    }

    @Test
    @DisplayName("manual 모드가 아니면 아무것도 하지 않는다")
    void skipsWhenDisabled() {
        registrar("worker").tryRegister(document.getDocumentPublicId(), attemptId, DRAFT);

        verifyNoInteractions(documentRepository, draftReader, registrationPort, jobResultNotifier);
    }

    @Test
    @DisplayName("draft 값으로 문서 소유자 명의의 임차인 등록을 시도한다")
    void registersWithDraftValues() {
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(document.getDocumentPublicId()))
                .willReturn(Optional.of(document));
        ContractOcrDraftValues values = new ContractOcrDraftValues(
                "홍길동", "101", "01012345678", 500000L, 0L, 5000000L, 25, null, null, null, null);
        given(draftReader.read(DRAFT)).willReturn(new ContractOcrDraftArtifact(values, List.of()));

        registrar("manual").tryRegister(document.getDocumentPublicId(), attemptId, DRAFT);

        ArgumentCaptor<ContractOcrRegistrationPayload> payload =
                ArgumentCaptor.forClass(ContractOcrRegistrationPayload.class);
        verify(registrationPort)
                .register(
                        eq(document.getUserId()),
                        eq(document.getJobPublicId()),
                        eq(document.getDocumentPublicId()),
                        eq("manual-auto-" + attemptId),
                        payload.capture());
        assertThat(payload.getValue()).isEqualTo(new ContractOcrRegistrationPayload(values, true));
        verify(jobResultNotifier).notifyIfSettled(document.getJobPublicId());
        verifyNoInteractions(opsNotifier);
    }

    @Test
    @DisplayName("등록 포트의 업무 거절은 예외를 삼키고 거절한 오류 코드 이름으로 운영 경고를 보낸다")
    void swallowsRegistrationRejection() {
        givenReadableDraft();
        willThrow(new ContractOcrRegistrationRejectedException(
                        "TENANT_ROOM_NUMBER_DUPLICATED", new IllegalStateException("rejected")))
                .given(registrationPort)
                .register(any(), any(), any(), any(), any());

        assertThatCode(() -> registrar("manual").tryRegister(document.getDocumentPublicId(), attemptId, DRAFT))
                .doesNotThrowAnyException();
        verify(opsNotifier)
                .notifyAutoRegisterFallback(document.getDocumentPublicId().toString(), "TENANT_ROOM_NUMBER_DUPLICATED");
        verify(jobResultNotifier).notifyIfSettled(document.getJobPublicId());
    }

    // PLAN V5의 업무 거절 코드 중 contract-ocr 오류다. 임차인·건물·납부·요청 형식 오류는 등록 포트가 거절 사유로 알린다.
    @ParameterizedTest
    @EnumSource(
            value = ContractOcrErrorCode.class,
            names = {
                "CONTRACT_OCR_REGISTRATION_NOT_ALLOWED",
                "CONTRACT_OCR_IDEMPOTENCY_CONFLICT",
                "CONTRACT_OCR_DRAFT_INVALID",
                "CONTRACT_OCR_DOCUMENT_NOT_FOUND"
            })
    @DisplayName("계약서 업무 거절 코드는 재시도 없이 검수 대기로 남기고 코드 이름으로 운영 경고를 보낸다")
    void contractOcrBusinessCodesAreRejections(ContractOcrErrorCode code) {
        givenReadableDraft();
        willThrow(ContractOcrException.of(code)).given(registrationPort).register(any(), any(), any(), any(), any());

        assertThatCode(() -> registrar("manual").tryRegister(document.getDocumentPublicId(), attemptId, DRAFT))
                .doesNotThrowAnyException();
        verify(opsNotifier)
                .notifyAutoRegisterFallback(document.getDocumentPublicId().toString(), code.name());
        verify(jobResultNotifier).notifyIfSettled(document.getJobPublicId());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "TENANT_ROOM_NUMBER_DUPLICATED",
                "TENANT_BILLING_AMOUNT_INVALID",
                "PROPERTY_NOT_FOUND",
                "PROPERTY_FORBIDDEN",
                "PAYMENT_DUPLICATED",
                "INVALID_REQUEST"
            })
    @DisplayName("등록 포트가 알린 임차인·건물·납부·요청 형식 거절은 그 코드 이름으로 운영 경고를 보낸다")
    void portRejectionsAreReportedWithTheirCodeName(String reason) {
        givenReadableDraft();
        willThrow(new ContractOcrRegistrationRejectedException(reason, new IllegalStateException(reason)))
                .given(registrationPort)
                .register(any(), any(), any(), any(), any());

        assertThatCode(() -> registrar("manual").tryRegister(document.getDocumentPublicId(), attemptId, DRAFT))
                .doesNotThrowAnyException();
        verify(opsNotifier)
                .notifyAutoRegisterFallback(document.getDocumentPublicId().toString(), reason);
    }

    @Test
    @DisplayName("등록 중 접수 포화·저장소 장애·제약 위반은 업무 거절이 아니므로 그대로 던져 재시도하게 한다")
    void retrySignalsFromThePortAreRethrown() {
        for (RuntimeException failure : List.of(
                new ContractOcrRetryableException(
                        ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED, Duration.ofSeconds(30)),
                new ContractStorageUnavailableException(Duration.ofSeconds(5), new RuntimeException()),
                new DataIntegrityViolationException("ux_contract_ocr_tenant_registration_document"))) {
            org.mockito.Mockito.reset(
                    documentRepository, draftReader, registrationPort, jobResultNotifier, opsNotifier);
            givenReadableDraft();
            willThrow(failure).given(registrationPort).register(any(), any(), any(), any(), any());

            assertThatThrownBy(() -> registrar("manual").tryRegister(document.getDocumentPublicId(), attemptId, DRAFT))
                    .isSameAs(failure);
            verifyNoInteractions(opsNotifier);
            verify(jobResultNotifier, never()).notifyIfSettled(any());
        }
    }

    @Test
    @DisplayName("저장소 장애는 업무 거절이 아니므로 그대로 던져 action outbox가 재시도하게 한다")
    void storageFailureIsRetried() {
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(document.getDocumentPublicId()))
                .willReturn(Optional.of(document));
        given(draftReader.read(DRAFT))
                .willThrow(new ContractStorageUnavailableException(Duration.ofSeconds(5), new RuntimeException()));

        assertThatThrownBy(() -> registrar("manual").tryRegister(document.getDocumentPublicId(), attemptId, DRAFT))
                .isInstanceOf(ContractStorageUnavailableException.class);
        verifyNoInteractions(registrationPort, opsNotifier);
        verify(jobResultNotifier, never()).notifyIfSettled(any());
    }

    @Test
    @DisplayName("읽을 수 없는 초안은 업무 거절이 아니므로 그대로 던진다")
    void invalidDraftIsRetried() {
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(document.getDocumentPublicId()))
                .willReturn(Optional.of(document));
        given(draftReader.read(DRAFT))
                .willThrow(new ContractDraftArtifactInvalidException(ContractOcrFailureType.DRAFT_SCHEMA_INVALID));

        assertThatThrownBy(() -> registrar("manual").tryRegister(document.getDocumentPublicId(), attemptId, DRAFT))
                .isInstanceOf(ContractDraftArtifactInvalidException.class);
        verifyNoInteractions(registrationPort, opsNotifier);
    }

    @Test
    @DisplayName("이미 결정된 문서로 재진입하면 등록 없이 결과 알림만 다시 평가한다")
    void decidedDocumentOnlyReevaluatesResult() {
        document.markRegistered(41L);
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(document.getDocumentPublicId()))
                .willReturn(Optional.of(document));

        registrar("manual").tryRegister(document.getDocumentPublicId(), attemptId, DRAFT);

        verifyNoInteractions(draftReader, registrationPort, opsNotifier);
        verify(jobResultNotifier).notifyIfSettled(document.getJobPublicId());
    }

    private void givenReadableDraft() {
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(document.getDocumentPublicId()))
                .willReturn(Optional.of(document));
        given(draftReader.read(DRAFT))
                .willReturn(new ContractOcrDraftArtifact(
                        new ContractOcrDraftValues(null, null, null, null, null, null, null, null, null, null, null),
                        List.of()));
    }

    private ContractOcrLegacyAutoRegistrar registrar(String mode) {
        return new ContractOcrLegacyAutoRegistrar(
                documentRepository, draftReader, registrationPort, jobResultNotifier, opsNotifier, mode);
    }
}
