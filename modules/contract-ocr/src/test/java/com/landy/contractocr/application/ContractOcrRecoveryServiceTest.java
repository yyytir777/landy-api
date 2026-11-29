package com.landy.contractocr.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.json.JsonMapper;

import com.landy.contractocr.application.dto.ContractOcrLegacyAutoRegistrationTask;
import com.landy.contractocr.application.dto.ContractOcrLegacyStorageMessage;
import com.landy.contractocr.application.dto.ContractOcrStorageMessage;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrLegacyActionOutboxEvent;
import com.landy.contractocr.domain.type.ContractOcrLegacyActionStatus;
import com.landy.contractocr.domain.type.ContractOcrStorageOperationType;
import com.landy.contractocr.implementation.ContractOcrIdempotencyExecutor;
import com.landy.contractocr.implementation.ContractOcrJobResultNotifier;
import com.landy.contractocr.implementation.ContractOcrLegacyActionPayloadDecoder;
import com.landy.contractocr.implementation.ContractOcrLegacyActionProcessor;
import com.landy.contractocr.implementation.ContractOcrLegacyActionRecorder;
import com.landy.contractocr.implementation.ContractOcrLegacyAttemptReconciler;
import com.landy.contractocr.implementation.ContractOcrLegacyAutoRegistrar;
import com.landy.contractocr.implementation.ContractOcrLegacyPromotionProcessor;
import com.landy.contractocr.implementation.ContractOcrLegacyPromotionRecorder;
import com.landy.contractocr.implementation.ContractOcrLegacyRecoveryEligibility;
import com.landy.contractocr.implementation.ContractOcrRecoveryPolicy;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxRecorder;
import com.landy.contractocr.implementation.ContractOcrStorageProcessor;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyActionOutboxRepository;

class ContractOcrRecoveryServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-15T01:00:00Z");

    private final ContractOcrLegacyRecoveryEligibility eligibility = mock(ContractOcrLegacyRecoveryEligibility.class);
    private final ContractOcrLegacyPromotionRecorder promotions = mock(ContractOcrLegacyPromotionRecorder.class);
    private final ContractOcrLegacyPromotionProcessor promotionProcessor =
            mock(ContractOcrLegacyPromotionProcessor.class);
    private final ContractOcrLegacyAttemptReconciler attempts = mock(ContractOcrLegacyAttemptReconciler.class);
    private final ContractOcrLegacyActionRecorder actions = mock(ContractOcrLegacyActionRecorder.class);
    private final ContractOcrLegacyActionProcessor actionProcessor = mock(ContractOcrLegacyActionProcessor.class);
    private final ContractOcrStorageOutboxRecorder storage = mock(ContractOcrStorageOutboxRecorder.class);
    private final ContractOcrStorageProcessor storageProcessor = mock(ContractOcrStorageProcessor.class);
    private final ContractOcrJobResultNotifier results = mock(ContractOcrJobResultNotifier.class);
    private final ContractOcrIdempotencyExecutor receipts = mock(ContractOcrIdempotencyExecutor.class);

    @Test
    void normalRecoveryDoesNotAccessLegacyTables() {
        ContractOcrStorageMessage purge =
                new ContractOcrStorageMessage(2L, ContractOcrStorageOperationType.PURGE_PREFIX, "{}", 0);
        given(storage.claim(100)).willReturn(List.of(purge));

        assertThat(service(actions, actionProcessor).recoverPending(100)).isOne();

        verifyNoInteractions(eligibility, promotions, promotionProcessor, attempts, actions, actionProcessor);
        verify(storageProcessor).execute(purge);
        verify(results).reconcileUnnotified(100);
        verify(receipts).deleteExpired(100);
    }

    @Test
    void startupWithoutLegacyMarkersDoesNotAccessLegacyTables() {
        var recovery = service(actions, actionProcessor);
        given(eligibility.hasPendingLegacyWork()).willReturn(false);

        assertThat(recovery.recoverLegacyPending(100)).isZero();

        verifyNoInteractions(promotions, promotionProcessor, attempts, actions, actionProcessor);
        verify(results).reconcileUnnotified(100);
    }

    @Test
    @DisplayName("이전 실행 작업을 먼저 회수한 뒤 사용자·관리자 작업, 결과 알림, 만료 영수증을 차례로 회수하고 두 파티션의 선점 수를 더한다")
    void recoversEveryStepInOrderAndCountsBothPartitions() {
        ContractOcrLegacyStorageMessage promotion = new ContractOcrLegacyStorageMessage(1L, "{}", 0);
        ContractOcrStorageMessage purge =
                new ContractOcrStorageMessage(2L, ContractOcrStorageOperationType.PURGE_PREFIX, "{}", 0);
        given(promotions.claim(100)).willReturn(List.of(promotion));
        given(storage.claim(100)).willReturn(List.of(purge));

        assertThat(service(actions, actionProcessor).recoverLegacyPending(100)).isEqualTo(2);

        InOrder order = inOrder(
                promotions, promotionProcessor, attempts, actions, storage, storageProcessor, results, receipts);
        order.verify(promotions).claim(100);
        order.verify(promotionProcessor).execute(promotion);
        order.verify(attempts).reconcileExpiredAttempts(100);
        order.verify(actions).claim(100);
        order.verify(storage).claim(100);
        order.verify(storageProcessor).execute(purge);
        order.verify(results).reconcileUnnotified(100);
        order.verify(receipts).deleteExpired(100);
    }

    @Test
    @DisplayName("시작 이벤트 하나가 작업을 무한히 점유하지 않도록 파티션마다 열 번으로 제한한다")
    void boundsRecoveryWork() {
        given(promotions.claim(100))
                .willReturn(Collections.nCopies(100, new ContractOcrLegacyStorageMessage(1L, "{}", 0)));
        given(storage.claim(100))
                .willReturn(Collections.nCopies(
                        100, new ContractOcrStorageMessage(2L, ContractOcrStorageOperationType.PURGE_PREFIX, "{}", 0)));

        assertThat(service(actions, actionProcessor).recoverLegacyPending(100)).isEqualTo(2000);

        verify(promotions, times(10)).claim(100);
        verify(storage, times(10)).claim(100);
    }

    @Test
    void rejectsInvalidBatchSize() {
        var service = service(actions, actionProcessor);

        assertThatThrownBy(() -> service.recoverLegacyPending(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recoverLegacyPending(101)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(
                promotions,
                promotionProcessor,
                attempts,
                actions,
                actionProcessor,
                storage,
                storageProcessor,
                results,
                receipts);
    }

    @Test
    @DisplayName("자동 등록이 끝나면 후속 액션을 성공으로 확정한다")
    void marksActionSucceededAfterAutoRegistration() {
        ActionFixture fixture = new ActionFixture();

        assertThat(fixture.service().recoverLegacyPending(10)).isZero();

        verify(fixture.registrar).tryRegister(any(), any(), any());
        assertThat(fixture.event.getStatus()).isEqualTo(ContractOcrLegacyActionStatus.SUCCEEDED);
        assertThat(fixture.event.getAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("자동 등록의 런타임 실패는 backoff 재시도로 남긴다")
    void retriesActionWhenAutoRegistrationThrowsRuntimeException() {
        ActionFixture fixture = new ActionFixture();
        willThrow(new IllegalStateException("temporary failure"))
                .given(fixture.registrar)
                .tryRegister(any(), any(), any());

        fixture.service().recoverLegacyPending(10);

        assertThat(fixture.event.getStatus()).isEqualTo(ContractOcrLegacyActionStatus.FAILED);
        assertThat(fixture.event.getAttempts()).isEqualTo(1);
        assertThat(fixture.event.getLastErrorCode()).isEqualTo("IllegalStateException");
        assertThat(fixture.event.getLastErrorMessage()).isEqualTo("temporary failure");
    }

    @Test
    @DisplayName("payload를 읽지 못하면 등록하지 않고 30초 backoff 실패로 남긴다")
    void malformedPayloadFailsBeforeRegistrationAndKeepsRetryBackoff() {
        ActionFixture fixture = new ActionFixture();
        ReflectionTestUtils.setField(fixture.event, "payloadJson", "{invalid");

        assertThat(fixture.service().recoverLegacyPending(10)).isZero();

        verifyNoInteractions(fixture.registrar);
        assertThat(fixture.event.getStatus()).isEqualTo(ContractOcrLegacyActionStatus.FAILED);
        assertThat(fixture.event.getAttempts()).isEqualTo(1);
        assertThat(fixture.event.getLastErrorCode()).isEqualTo("IllegalStateException");
        assertThat(fixture.event.getLastErrorMessage()).isEqualTo("계약서 action outbox payload를 읽을 수 없습니다.");
        assertThat(fixture.event.getCompletedAt()).isNull();
        assertThat(fixture.event.getAvailableAt())
                .isEqualTo(LocalDateTime.ofInstant(NOW.plusSeconds(30), ZoneOffset.UTC));
    }

    private ContractOcrRecoveryService service(
            ContractOcrLegacyActionRecorder actionRecorder, ContractOcrLegacyActionProcessor processor) {
        given(eligibility.hasPendingLegacyWork()).willReturn(true);
        return new ContractOcrRecoveryService(
                new ContractOcrRecoveryPolicy(),
                eligibility,
                promotions,
                promotionProcessor,
                attempts,
                actionRecorder,
                processor,
                storage,
                storageProcessor,
                results,
                receipts);
    }

    /** 실제 action recorder·processor·decoder를 프록시 없이 엮어 선점과 결과 기록을 검증한다. */
    private final class ActionFixture {

        private final JsonMapper mapper = JsonMapper.builder().build();
        private final ContractOcrLegacyActionOutboxRepository repository =
                mock(ContractOcrLegacyActionOutboxRepository.class);
        private final ContractOcrLegacyAutoRegistrar registrar = mock(ContractOcrLegacyAutoRegistrar.class);
        private final ContractOcrLegacyActionOutboxEvent event;
        private final ContractOcrLegacyActionRecorder recorder =
                new ContractOcrLegacyActionRecorder(repository, Clock.fixed(NOW, ZoneOffset.UTC));

        private ActionFixture() {
            UUID documentId = UUID.randomUUID();
            UUID attemptId = UUID.randomUUID();
            var draft = new ContractOcrArtifactReference("key", "version", "checksum");
            String payload =
                    mapper.writeValueAsString(new ContractOcrLegacyAutoRegistrationTask(documentId, attemptId, draft));
            event = ContractOcrLegacyActionOutboxEvent.autoRegister(
                    UUID.randomUUID(), documentId, attemptId, payload, NOW);
            given(repository.findReadyForUpdate(any(), any())).willReturn(List.of(event));
            given(repository.findByIdForUpdate(isNull())).willReturn(Optional.of(event));
        }

        private ContractOcrRecoveryService service() {
            var processor = new ContractOcrLegacyActionProcessor(
                    recorder, registrar, new ContractOcrLegacyActionPayloadDecoder(mapper));
            return ContractOcrRecoveryServiceTest.this.service(recorder, processor);
        }
    }
}
