package com.landy.contractocr.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import com.landy.contractocr.ContractOcrLegacyFixtures;
import com.landy.contractocr.application.dto.ContractOcrLegacyPromotionTask;
import com.landy.contractocr.application.dto.ContractOcrLegacyStorageMessage;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.domain.entity.ContractOcrStorageOutboxEvent;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStorageOutboxRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;
import com.landy.contractocr.infra.s3.ContractOcrRetentionTagger;

/** 이전 attempt 보존 작업이 S3 태깅 뒤 현재 실행일 때만 검수 대기를 확정하고 실패는 재시도 상태로 남기는지 확인한다. */
class ContractOcrLegacyPromotionTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final ContractOcrArtifactReference DRAFT = new ContractOcrArtifactReference("draft", "v1", "sha");

    private final ContractOcrStorageOutboxRepository outbox = mock(ContractOcrStorageOutboxRepository.class);
    private final ContractOcrLegacyAttemptRepository attempts = mock(ContractOcrLegacyAttemptRepository.class);
    private final ContractOcrDocumentRepository documents = mock(ContractOcrDocumentRepository.class);
    private final ContractOcrStoredDocumentRepository stored = mock(ContractOcrStoredDocumentRepository.class);
    private final ContractOcrLegacyStoredDocumentWriter storedWriter =
            new ContractOcrLegacyStoredDocumentWriter(stored);
    private final ContractOcrJobReconciler jobReconciler = mock(ContractOcrJobReconciler.class);
    private final ContractOcrLegacyActionAppender actionAppender = mock(ContractOcrLegacyActionAppender.class);
    private final ContractOcrLegacyPromotionRecorder recorder = new ContractOcrLegacyPromotionRecorder(
            outbox,
            attempts,
            documents,
            stored,
            storedWriter,
            jobReconciler,
            actionAppender,
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID jobId = UUID.randomUUID();
    private final UUID documentId = UUID.randomUUID();
    private final UUID attemptId = UUID.randomUUID();

    @Test
    @DisplayName("현재 실행의 보존이 끝나면 보관본을 활성화하고 검수 대기·Job 재계산·자동 등록 적재를 함께 확정한다")
    void completesCurrentAttemptPromotion() {
        ContractOcrStorageOutboxEvent event = claimedEvent();
        ContractOcrLegacyAttempt attempt = finalizingAttempt();
        ContractOcrDocument document = finalizingDocument();
        ContractOcrStoredDocument storedDocument = ContractOcrStoredDocument.storing(documentId, 7L, 11L, "prefix/");
        given(outbox.findByIdForUpdate(21L)).willReturn(Optional.of(event));
        given(attempts.findByAttemptPublicIdForUpdate(attemptId)).willReturn(Optional.of(attempt));
        given(documents.findByDocumentPublicIdForUpdate(documentId)).willReturn(Optional.of(document));
        given(stored.findByDocumentPublicIdForUpdate(documentId)).willReturn(Optional.of(storedDocument));
        given(stored.findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(documentId, 7L))
                .willReturn(Optional.of(storedDocument));

        recorder.completePromotion(21L, task());

        assertThat(storedDocument.getStatus()).isEqualTo(ContractOcrStoredDocumentStatus.ACTIVE);
        assertThat(storedDocument.getDraftVersionId()).isEqualTo("v1");
        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        assertThat(document.getWarningCount()).isEqualTo(2);
        assertThat(attempt.getStatus()).isEqualTo(ContractOcrAttemptStatus.SUCCEEDED);
        assertThat(event.getStatus()).isEqualTo(ContractOcrStorageOutboxStatus.SUCCEEDED);
        InOrder order = inOrder(documents, jobReconciler, actionAppender);
        order.verify(documents).flush();
        order.verify(jobReconciler).reconcile(jobId);
        order.verify(actionAppender).enqueueAutoRegistration(jobId, documentId, attemptId, DRAFT);
    }

    @Test
    @DisplayName("태깅 중 재시도로 현재 실행이 바뀌었으면 문서를 바꾸지 않고 보존 작업만 성공으로 끝낸다")
    void stalePromotionOnlySucceedsTheOperation() {
        ContractOcrStorageOutboxEvent event = claimedEvent();
        ContractOcrDocument document =
                ContractOcrLegacyFixtures.processingDocument(documentId, jobId, 7L, 11L, UUID.randomUUID());
        given(outbox.findByIdForUpdate(21L)).willReturn(Optional.of(event));
        given(attempts.findByAttemptPublicIdForUpdate(attemptId)).willReturn(Optional.of(finalizingAttempt()));
        given(documents.findByDocumentPublicIdForUpdate(documentId)).willReturn(Optional.of(document));

        recorder.completePromotion(21L, task());

        assertThat(event.getStatus()).isEqualTo(ContractOcrStorageOutboxStatus.SUCCEEDED);
        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.PROCESSING);
        verifyNoInteractions(stored, jobReconciler, actionAppender);
    }

    @Test
    @DisplayName("거절·탈퇴로 취소된 보존 작업은 늦은 완료나 실패가 상태를 되돌리지 않는다")
    void cancelledPromotionCannotRestoreDocument() {
        ContractOcrStorageOutboxEvent event = claimedEvent();
        ReflectionTestUtils.setField(event, "deletedAt", LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        given(outbox.findByIdForUpdate(21L)).willReturn(Optional.of(event));

        assertThatThrownBy(() -> recorder.completePromotion(21L, task())).isInstanceOf(IllegalStateException.class);
        recorder.recordFailure(21L, "ignored", "late callback", Duration.ofSeconds(30));

        assertThat(event.getStatus()).isEqualTo(ContractOcrStorageOutboxStatus.PROCESSING);
        assertThat(event.getAttempts()).isZero();
        verifyNoInteractions(attempts, documents, stored);
    }

    @Test
    @DisplayName("payload를 읽지 못하면 S3를 건드리지 않고 30초 뒤 재시도 가능한 실패로 기록한다")
    void malformedPayloadIsRecordedAsRetryableFailure() {
        ContractOcrStorageOutboxEvent event = claimedEvent();
        given(outbox.findByIdForUpdate(21L)).willReturn(Optional.of(event));
        ContractOcrRetentionTagger tagger = mock(ContractOcrRetentionTagger.class);
        ContractOcrLegacyPromotionProcessor processor = new ContractOcrLegacyPromotionProcessor(
                tagger, recorder, JsonMapper.builder().build());

        processor.execute(new ContractOcrLegacyStorageMessage(21L, "{invalid", 0));

        verifyNoInteractions(tagger);
        assertThat(event.getStatus()).isEqualTo(ContractOcrStorageOutboxStatus.FAILED);
        assertThat(event.getAttempts()).isOne();
        assertThat(event.getLastErrorMessage()).isEqualTo("계약서 storage outbox payload를 읽을 수 없습니다.");
        assertThat(event.getAvailableAt()).isEqualTo(LocalDateTime.ofInstant(NOW.plusSeconds(30), ZoneOffset.UTC));
    }

    @ParameterizedTest
    @CsvSource({"warningCount, true", "warningCount, false", "completeAnalysis, true", "completeAnalysis, false"})
    @DisplayName("필수 보존 값이 누락되거나 null이면 S3·문서를 바꾸지 않고 재시도 가능한 실패로 기록한다")
    void missingOrNullPrimitiveIsRecordedAsRetryableFailure(String field, boolean omitted) {
        ContractOcrStorageOutboxEvent event = claimedEvent();
        given(outbox.findByIdForUpdate(21L)).willReturn(Optional.of(event));
        ContractOcrRetentionTagger tagger = mock(ContractOcrRetentionTagger.class);
        JsonMapper mapper = JsonMapper.builder().build();
        ContractOcrLegacyPromotionProcessor processor =
                new ContractOcrLegacyPromotionProcessor(tagger, recorder, mapper);
        ObjectNode payload = mapper.valueToTree(task());
        if (omitted) {
            payload.remove(field);
        } else {
            payload.putNull(field);
        }

        processor.execute(new ContractOcrLegacyStorageMessage(21L, mapper.writeValueAsString(payload), 0));

        verifyNoInteractions(tagger, attempts, documents, stored, jobReconciler, actionAppender);
        assertThat(event.getStatus()).isEqualTo(ContractOcrStorageOutboxStatus.FAILED);
        assertThat(event.getAttempts()).isOne();
        assertThat(event.getLastErrorMessage()).isEqualTo("계약서 storage outbox payload를 읽을 수 없습니다.");
        assertThat(event.getAvailableAt()).isEqualTo(LocalDateTime.ofInstant(NOW.plusSeconds(30), ZoneOffset.UTC));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("필수 보존 값 0·false는 허용하고 선택 draft·attempt는 누락·null이어도 읽는다")
    void zeroAndFalseRemainReadableWithoutDraftOrAttempt(boolean explicitNull) {
        ContractOcrStorageOutboxEvent event = claimedEvent();
        given(outbox.findByIdForUpdate(21L)).willReturn(Optional.of(event));
        ContractOcrRetentionTagger tagger = mock(ContractOcrRetentionTagger.class);
        JsonMapper mapper = JsonMapper.builder().build();
        ContractOcrLegacyPromotionProcessor processor =
                new ContractOcrLegacyPromotionProcessor(tagger, recorder, mapper);
        ContractOcrLegacyPromotionTask sourceTask =
                new ContractOcrLegacyPromotionTask(documentId, null, null, 0, false, List.of(DRAFT));
        ObjectNode payload = mapper.valueToTree(sourceTask);
        if (!explicitNull) {
            payload.remove("draft");
            payload.remove("attemptId");
        }
        String json = mapper.writeValueAsString(payload);

        assertThat(mapper.readValue(json, ContractOcrLegacyPromotionTask.class)).isEqualTo(sourceTask);
        processor.execute(new ContractOcrLegacyStorageMessage(21L, json, 0));

        verify(tagger).markStored(List.of(DRAFT));
        verifyNoInteractions(attempts, documents, stored, jobReconciler, actionAppender);
        assertThat(event.getStatus()).isEqualTo(ContractOcrStorageOutboxStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("배포 전 버전이 저장한 payload를 읽어 산출물 태그를 먼저 적용한 뒤 상태를 확정한다")
    void processorTagsReferencesBeforeCompletion() {
        ContractOcrStorageOutboxEvent event = claimedEvent();
        given(outbox.findByIdForUpdate(21L)).willReturn(Optional.of(event));
        given(attempts.findByAttemptPublicIdForUpdate(any())).willReturn(Optional.empty());
        given(documents.findByDocumentPublicIdForUpdate(any())).willReturn(Optional.empty());
        ContractOcrRetentionTagger tagger = mock(ContractOcrRetentionTagger.class);
        ContractOcrLegacyPromotionProcessor processor = new ContractOcrLegacyPromotionProcessor(
                tagger, recorder, JsonMapper.builder().build());
        String legacyPayload = """
                {"documentId":"%s","attemptId":"%s","draft":{"key":"draft","versionId":"v1","checksumSha256":"sha"},
                "warningCount":2,"completeAnalysis":true,
                "references":[{"key":"draft","versionId":"v1","checksumSha256":"sha"}]}
                """.formatted(documentId, attemptId);

        processor.execute(new ContractOcrLegacyStorageMessage(21L, legacyPayload, 0));

        verify(tagger).markStored(List.of(DRAFT));
        assertThat(event.getStatus()).isEqualTo(ContractOcrStorageOutboxStatus.SUCCEEDED);
    }

    private ContractOcrLegacyPromotionTask task() {
        return new ContractOcrLegacyPromotionTask(documentId, attemptId, DRAFT, 2, true, List.of(DRAFT));
    }

    private ContractOcrStorageOutboxEvent claimedEvent() {
        ContractOcrStorageOutboxEvent event =
                ContractOcrStorageOutboxEvent.promoteAttempt(jobId, documentId, attemptId, "{}", NOW.minusSeconds(60));
        event.claim(NOW);
        return event;
    }

    private ContractOcrLegacyAttempt finalizingAttempt() {
        ContractOcrLegacyAttempt attempt =
                ContractOcrLegacyFixtures.queuedAttempt(attemptId, documentId, jobId, 7L, NOW.plusSeconds(300));
        attempt.claim("invoke-1", NOW.minusSeconds(30));
        attempt.markFinalizing("invoke-1");
        return attempt;
    }

    private ContractOcrDocument finalizingDocument() {
        ContractOcrDocument document =
                ContractOcrLegacyFixtures.processingDocument(documentId, jobId, 7L, 11L, attemptId);
        document.markFinalizing(attemptId);
        return document;
    }
}
