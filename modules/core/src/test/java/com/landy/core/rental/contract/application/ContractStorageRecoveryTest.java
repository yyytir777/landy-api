package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.ObjectMapper;

import com.landy.core.rental.contract.application.dto.ContractArtifactPromotionTask;
import com.landy.core.rental.contract.application.dto.ContractPrefixPurgeTask;
import com.landy.core.rental.contract.domain.entity.ContractStorageOutboxEvent;
import com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus;
import com.landy.core.rental.contract.implementation.ContractIdempotencyExecutor;
import com.landy.core.rental.contract.implementation.ContractJobResultNotifier;
import com.landy.core.rental.contract.implementation.ContractRecoveryPolicy;
import com.landy.core.rental.contract.implementation.ContractStorageOutboxRecorder;
import com.landy.core.rental.contract.implementation.ContractStorageProcessor;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractStorageOutboxRepository;
import com.landy.core.rental.contract.infra.persistence.ContractStoredDocumentRepository;
import com.landy.core.rental.contract.infra.s3.ContractArtifactRetentionTagger;
import com.landy.core.rental.contract.infra.s3.ContractStoredDocumentPurger;

class ContractStorageRecoveryTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContractStorageOutboxRepository outbox = mock(ContractStorageOutboxRepository.class);
    private final ContractDocumentRepository documents = mock(ContractDocumentRepository.class);
    private final ContractStoredDocumentRepository stored = mock(ContractStoredDocumentRepository.class);
    private final ContractStorageOutboxRecorder recorder =
            new ContractStorageOutboxRecorder(outbox, documents, stored, clock);

    @Test
    @DisplayName("외부 삭제 실패도 시도 수에 포함하고 outbox는 재시도 가능한 실패 상태에 남긴다")
    void failedPurgeIsAttemptedAndRecoverable() {
        ObjectMapper mapper = new ObjectMapper();
        UUID documentId = UUID.randomUUID();
        var event = ContractStorageOutboxEvent.purge(
                documentId, mapper.writeValueAsString(new ContractPrefixPurgeTask(documentId, "prefix")), NOW);
        ReflectionTestUtils.setField(event, "contractStorageOutboxId", 21L);
        given(outbox.findReadyForUpdate(any(), any())).willReturn(List.of(event));
        given(outbox.findByIdForUpdate(21L)).willReturn(Optional.of(event));
        var purger = mock(ContractStoredDocumentPurger.class);
        doThrow(new IllegalStateException("storage unavailable")).when(purger).purge("prefix");
        ContractRecoveryService recovery = new ContractRecoveryService(
                new ContractRecoveryPolicy(),
                recorder,
                new ContractStorageProcessor(mock(ContractArtifactRetentionTagger.class), purger, recorder, mapper),
                mock(ContractJobResultNotifier.class),
                mock(ContractIdempotencyExecutor.class));

        assertThat(recovery.recoverPending(100)).isEqualTo(1);
        assertThat(event.getStatus()).isEqualTo(ContractStorageOutboxStatus.FAILED);
        assertThat(event.getAttempts()).isEqualTo(1);
        assertThat(event.availableAtInstant()).isAfter(NOW);
        assertThat(event.isDeleted()).isFalse();
        verifyNoInteractions(documents, stored);
    }

    @Test
    @DisplayName("방치 회수·재개는 재시도 가능 시각을 UTC로, 갱신 시각을 엔티티 감사와 같은 Clock 시각(KST)으로 쓴다")
    void claimWritesUpdatedAtInTheAuditClockZone() {
        ZoneId seoul = ZoneId.of("Asia/Seoul");
        ContractStorageOutboxRecorder seoulRecorder =
                new ContractStorageOutboxRecorder(outbox, documents, stored, Clock.fixed(NOW, seoul));
        given(outbox.findReadyForUpdate(any(), any())).willReturn(List.of());

        seoulRecorder.claim(10);

        LocalDateTime utcNow = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
        LocalDateTime auditNow = LocalDateTime.ofInstant(NOW, seoul);
        verify(outbox).recoverStaleProcessing(auditNow, utcNow, utcNow.minusMinutes(15));
        verify(outbox).reopenManualPromotionsLeftStoring(utcNow, auditNow);
    }

    @Test
    @DisplayName("거절·탈퇴로 취소한 보존 작업은 늦은 완료나 실패가 상태를 되돌리지 않는다")
    void cancelledPromotionCannotRestoreDocument() {
        UUID documentId = UUID.randomUUID();
        var event = ContractStorageOutboxEvent.promoteSources(UUID.randomUUID(), documentId, "{}", NOW);
        event.claim(NOW);
        event.markDeleted(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        given(outbox.findByIdForUpdate(21L)).willReturn(Optional.of(event));

        assertThatThrownBy(() -> recorder.completePromotion(
                        21L, new ContractArtifactPromotionTask(documentId, null, 0, List.of())))
                .isInstanceOf(IllegalStateException.class);
        recorder.recordFailure(21L, "ignored", "late callback", Duration.ofSeconds(30));

        assertThat(event.getStatus()).isEqualTo(ContractStorageOutboxStatus.PROCESSING);
        assertThat(event.getAttempts()).isZero();
        assertThat(event.isDeleted()).isTrue();
        verifyNoInteractions(documents, stored);
    }
}
