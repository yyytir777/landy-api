package com.landy.contractocr.implementation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyActionOutboxRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStorageOutboxRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;

/**
 * 세 outbox 선점의 방치 회수·재개 SQL이 재시도 가능 시각과 선점 기준을 UTC 벽시계로, 갱신 시각을 엔티티 감사와 같은 Clock 시각(KST)으로
 * 넘기는지 확인한다. 서울 시간대 Clock이라야 두 값이 갈라져 구분된다.
 */
class ContractOcrStaleRecoveryTimeTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Clock CLOCK = Clock.fixed(NOW, SEOUL);
    private static final LocalDateTime UTC_NOW = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
    private static final LocalDateTime AUDIT_NOW = LocalDateTime.ofInstant(NOW, SEOUL);
    private static final LocalDateTime STALE_BEFORE = UTC_NOW.minusMinutes(15);

    private final ContractOcrStorageOutboxRepository storageOutbox = mock(ContractOcrStorageOutboxRepository.class);

    @Test
    @DisplayName("이전 worker 실행의 보존 작업 방치 회수는 갱신 시각을 KST 감사 시각으로 쓴다")
    void attemptPromotionClaimWritesAuditTime() {
        given(storageOutbox.findReadyAttemptPromotionsForUpdate(any(), any())).willReturn(List.of());

        new ContractOcrLegacyPromotionRecorder(
                        storageOutbox,
                        mock(ContractOcrLegacyAttemptRepository.class),
                        mock(ContractOcrDocumentRepository.class),
                        mock(ContractOcrStoredDocumentRepository.class),
                        mock(ContractOcrLegacyStoredDocumentWriter.class),
                        mock(ContractOcrJobReconciler.class),
                        mock(ContractOcrLegacyActionAppender.class),
                        CLOCK)
                .claim(10);

        verify(storageOutbox).recoverStaleAttemptPromotions(AUDIT_NOW, UTC_NOW, STALE_BEFORE);
    }

    @Test
    @DisplayName("후속 등록 작업의 방치 회수는 갱신 시각을 KST 감사 시각으로 쓴다")
    void actionClaimWritesAuditTime() {
        ContractOcrLegacyActionOutboxRepository actionOutbox = mock(ContractOcrLegacyActionOutboxRepository.class);
        given(actionOutbox.findReadyForUpdate(any(), any())).willReturn(List.of());

        new ContractOcrLegacyActionRecorder(actionOutbox, CLOCK).claim(10);

        verify(actionOutbox).recoverStaleProcessing(AUDIT_NOW, UTC_NOW, STALE_BEFORE);
    }
}
