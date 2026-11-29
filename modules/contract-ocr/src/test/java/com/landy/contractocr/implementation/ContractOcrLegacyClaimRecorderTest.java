package com.landy.contractocr.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.contractocr.ContractOcrLegacyFixtures;
import com.landy.contractocr.application.dto.ContractOcrClaimDecision;
import com.landy.contractocr.application.dto.ContractOcrClaimResponse;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;

/** 이전 worker claim이 자체 쓰기 트랜잭션을 열고 현재 실행만 선점하는지 확인한다. */
class ContractOcrLegacyClaimRecorderTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");

    private final BoundaryTransactionManager transactionManager = new BoundaryTransactionManager();
    private final ContractOcrLegacyAttemptRepository attemptRepository = mock(ContractOcrLegacyAttemptRepository.class);
    private final ContractOcrDocumentRepository documentRepository = mock(ContractOcrDocumentRepository.class);
    private final ContractOcrLegacyClaimRecorder claimRecorder = transactional(new ContractOcrLegacyClaimRecorder(
            attemptRepository, documentRepository, Clock.fixed(NOW, ZoneOffset.UTC)));

    @Test
    void claimOwnsAWriteTransactionAndRollsBackOnMissingAttempt() {
        UUID attemptId = UUID.randomUUID();
        when(attemptRepository.findByAttemptPublicIdForUpdate(attemptId)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                    .isFalse();
            return Optional.empty();
        });

        assertThatThrownBy(() -> claimRecorder.claim(attemptId, "invocation"))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);

        assertThat(transactionManager.rollbacks).isOne();
        assertThat(transactionManager.commits).isZero();
    }

    @Test
    void currentAttemptIsClaimedAndStaleAttemptStops() {
        UUID documentId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        ContractOcrLegacyAttempt attempt =
                ContractOcrLegacyFixtures.queuedAttempt(attemptId, documentId, jobId, 7L, NOW.plusSeconds(300));
        ContractOcrDocument document = ContractOcrLegacyFixtures.queuedDocument(documentId, jobId, 7L, 11L, attemptId);
        when(attemptRepository.findByAttemptPublicIdForUpdate(attemptId)).thenReturn(Optional.of(attempt));
        when(documentRepository.findByDocumentPublicIdForUpdate(documentId)).thenReturn(Optional.of(document));

        ContractOcrClaimResponse first = claimRecorder.claim(attemptId, "first");
        ContractOcrClaimResponse other = claimRecorder.claim(attemptId, "second");

        assertThat(first.decision()).isEqualTo(ContractOcrClaimDecision.PROCEED);
        assertThat(first.deadlineAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(other).isEqualTo(new ContractOcrClaimResponse(ContractOcrClaimDecision.STOP, null));
        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.PROCESSING);

        UUID staleAttemptId = UUID.randomUUID();
        ContractOcrLegacyAttempt stale =
                ContractOcrLegacyFixtures.queuedAttempt(staleAttemptId, documentId, jobId, 7L, NOW.plusSeconds(300));
        when(attemptRepository.findByAttemptPublicIdForUpdate(staleAttemptId)).thenReturn(Optional.of(stale));
        assertThat(claimRecorder.claim(staleAttemptId, "third").decision()).isEqualTo(ContractOcrClaimDecision.STOP);
        assertThat(stale.getInvocationId()).isNull();
    }

    private <T> T transactional(T target) {
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(
                new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        @SuppressWarnings("unchecked")
        T proxy = (T) proxyFactory.getProxy();
        return proxy;
    }

    private static final class BoundaryTransactionManager extends AbstractPlatformTransactionManager {

        private int commits;
        private int rollbacks;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {}

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rollbacks++;
        }
    }
}
