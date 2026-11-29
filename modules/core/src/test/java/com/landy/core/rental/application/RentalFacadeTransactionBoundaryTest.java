package com.landy.core.rental.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.YearMonth;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.core.rental.alimtalk.application.TenantAlimtalkService;
import com.landy.core.rental.alimtalk.implementation.DueAlimtalkSettingsUpdater;
import com.landy.core.rental.alimtalk.implementation.TenantAlimtalkManager;
import com.landy.core.rental.contract.application.ContractDocumentService;
import com.landy.core.rental.contract.application.ContractStoredDocumentService;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.implementation.ContractDocumentDecisionWriter;
import com.landy.core.rental.contract.implementation.ContractDocumentReader;
import com.landy.core.rental.contract.implementation.ContractDocumentRetryWriter;
import com.landy.core.rental.contract.implementation.ContractJobReconciler;
import com.landy.core.rental.contract.implementation.ContractJobResultRecorder;
import com.landy.core.rental.contract.implementation.ContractStoredDocumentDeletionWriter;
import com.landy.core.rental.contract.implementation.ContractStoredDocumentReader;
import com.landy.core.rental.contract.implementation.ContractStoredDraftReader;
import com.landy.core.rental.contract.implementation.ContractTenantRegistrationManager;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkCommand;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;

/** 응집된 facade로 합친 뒤에도 Spring 프록시가 쓰기·외부 작업의 기존 트랜잭션 경계를 유지하는지 확인한다. */
class RentalFacadeTransactionBoundaryTest {

    private final BoundaryTransactionManager transactionManager = new BoundaryTransactionManager();

    @Test
    void alimtalkSettingsAndMessageRequestsKeepWriteTransactions() {
        TenantAlimtalkManager alimtalkManager = mock(TenantAlimtalkManager.class);
        DueAlimtalkSettingsUpdater settingsUpdater = mock(DueAlimtalkSettingsUpdater.class);
        TenantDueAlimtalkCommand settingsCommand = new TenantDueAlimtalkCommand(false);
        SendOverdueAlimtalkCommand sendCommand = new SendOverdueAlimtalkCommand(YearMonth.of(2026, 9));
        when(settingsUpdater.updateDueAlimtalk(7L, 3L, settingsCommand)).thenAnswer(invocation -> {
            assertTransaction(false);
            return null;
        });
        when(settingsUpdater.updateAllDueAlimtalk(7L, settingsCommand)).thenAnswer(invocation -> {
            assertTransaction(false);
            return null;
        });
        when(alimtalkManager.sendOverdue(7L, 3L, sendCommand)).thenAnswer(invocation -> {
            assertTransaction(false);
            return null;
        });
        TenantAlimtalkService alimtalkService =
                transactional(new TenantAlimtalkService(alimtalkManager, settingsUpdater), TenantAlimtalkService.class);

        alimtalkService.updateDueAlimtalk(7L, 3L, settingsCommand);
        alimtalkService.updateAllDueAlimtalk(7L, settingsCommand);
        alimtalkService.sendOverdue(7L, 3L, sendCommand);

        assertThat(transactionManager.commits).isEqualTo(3);
    }

    @Test
    void storedDocumentDeletionKeepsItsWriteTransactionAndRollsBackOnEnqueueFailure() {
        ContractStoredDocumentReader documentReader = mock(ContractStoredDocumentReader.class);
        ContractStoredDocumentDeletionWriter deletionWriter = mock(ContractStoredDocumentDeletionWriter.class);
        ContractStoredDocument storedDocument = mock(ContractStoredDocument.class);
        UUID documentId = UUID.randomUUID();
        when(documentReader.lockForDeletion(7L, documentId)).thenAnswer(invocation -> {
            assertTransaction(false);
            return storedDocument;
        });
        IllegalStateException enqueueFailure = new IllegalStateException("outbox unavailable");
        doAnswer(invocation -> {
                    assertTransaction(false);
                    throw enqueueFailure;
                })
                .when(deletionWriter)
                .enqueueDeletion(storedDocument, documentId);
        ContractStoredDocumentService documentService = transactional(
                new ContractStoredDocumentService(
                        documentReader, mock(ContractStoredDraftReader.class), deletionWriter),
                ContractStoredDocumentService.class);

        assertThatThrownBy(() -> documentService.delete(7L, documentId)).isSameAs(enqueueFailure);

        assertThat(transactionManager.rollbacks).isOne();
        assertThat(transactionManager.commits).isZero();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
    }

    @Test
    void documentDiscardIsAtomicButRetryAndRegistrationKeepTheirOwnImplementationBoundaries() {
        ContractDocumentReader documentReader = mock(ContractDocumentReader.class);
        ContractDocumentDecisionWriter decisionWriter = mock(ContractDocumentDecisionWriter.class);
        ContractDocumentRetryWriter retryWriter = mock(ContractDocumentRetryWriter.class);
        ContractTenantRegistrationManager registrationManager = mock(ContractTenantRegistrationManager.class);
        ContractDocument contractDocument = mock(ContractDocument.class);
        UUID jobId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        when(contractDocument.getJobPublicId()).thenReturn(jobId);
        when(documentReader.lockOwned(7L, jobId.toString(), documentId)).thenAnswer(invocation -> {
            assertTransaction(false);
            return contractDocument;
        });
        doAnswer(invocation -> {
                    assertTransaction(false);
                    return null;
                })
                .when(decisionWriter)
                .enqueueDeletion(contractDocument, 7L, documentId);
        when(retryWriter.request(7L, jobId.toString(), documentId.toString(), "retry-key"))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return null;
                });
        ContractTenantRegistrationCommand registrationCommand = new ContractTenantRegistrationCommand(null, false);
        when(registrationManager.register(
                        7L, jobId.toString(), documentId.toString(), "registration-key", registrationCommand))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return null;
                });
        ContractDocumentService documentService = transactional(
                new ContractDocumentService(
                        documentReader,
                        decisionWriter,
                        mock(ContractJobReconciler.class),
                        mock(ContractJobResultRecorder.class),
                        retryWriter,
                        registrationManager,
                        mock(com.landy.core.rental.contract.implementation.ContractDraftInspection.class),
                        mock(com.landy.core.rental.contract.implementation.ContractDraftRevisionWriter.class)),
                ContractDocumentService.class);

        documentService.discard(7L, jobId.toString(), documentId.toString());
        documentService.retry(7L, jobId.toString(), documentId.toString(), "retry-key");
        documentService.register(7L, jobId.toString(), documentId.toString(), "registration-key", registrationCommand);

        assertThat(transactionManager.commits).isOne();
    }

    private void assertTransaction(boolean readOnly) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isTrue();
        assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                .isEqualTo(readOnly);
    }

    private <T> T transactional(T target, Class<T> type) {
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(
                new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        return type.cast(proxyFactory.getProxy());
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
