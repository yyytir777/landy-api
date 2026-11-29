package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.core.rental.contract.domain.entity.ContractIdempotencyReceipt;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.core.rental.contract.domain.type.ContractSourceStatus;
import com.landy.core.rental.contract.implementation.ContractIdGenerator;
import com.landy.core.rental.contract.implementation.ContractIdempotencyExecutor;
import com.landy.core.rental.contract.implementation.ContractIdempotencyReceiptStore;
import com.landy.core.rental.contract.implementation.ContractJobAppender;
import com.landy.core.rental.contract.implementation.ContractJobCreationProcessor;
import com.landy.core.rental.contract.implementation.ContractJobReader;
import com.landy.core.rental.contract.implementation.ContractMetrics;
import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.core.rental.contract.implementation.ContractRequestValidator;
import com.landy.core.rental.contract.implementation.ContractSourceVersionValidator;
import com.landy.core.rental.contract.implementation.ContractSubmissionWriter;
import com.landy.core.rental.contract.implementation.ContractUploadCompletionReader;
import com.landy.core.rental.contract.implementation.ContractUploadLinkIssuer;
import com.landy.core.rental.contract.implementation.ContractWorkflowMapper;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractIdempotencyReceiptRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;
import com.landy.core.rental.contract.infra.persistence.ContractSourceRepository;
import com.landy.core.rental.contract.infra.s3.ContractPutUploadDescriptorIssuer;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractJobCreationResult;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;

/** 생성·재생과 링크 갱신 모두 DB 트랜잭션을 마친 뒤 원래 순서와 메타데이터로 서명한다. */
class ContractUploadDescriptorBoundaryTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final UUID JOB_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SOURCE_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final ContractUploadDescriptor DESCRIPTOR = ContractUploadDescriptor.ofPut(
            URI.create("https://example.invalid/upload"), Map.of("if-none-match", "*"), NOW.plusSeconds(60));

    private final ContractJobRepository jobRepository = mock(ContractJobRepository.class);
    private final ContractDocumentRepository documentRepository = mock(ContractDocumentRepository.class);
    private final ContractSourceRepository sourceRepository = mock(ContractSourceRepository.class);
    private final ContractIdempotencyReceiptRepository receiptRepository =
            mock(ContractIdempotencyReceiptRepository.class);
    private final ContractWorkflowMapper workflowMapper = mock(ContractWorkflowMapper.class);
    private final ContractJobAppender jobAppender = mock(ContractJobAppender.class);
    private final ContractIdGenerator idGenerator = mock(ContractIdGenerator.class);
    private final ContractRequestHasher requestHasher = mock(ContractRequestHasher.class);
    private final ContractPutUploadDescriptorIssuer putDescriptorIssuer = mock(ContractPutUploadDescriptorIssuer.class);
    private final ContractSourceVerifier sourceVerifier = mock(ContractSourceVerifier.class);
    private final RecordingTransactionManager transactionManager = new RecordingTransactionManager();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private ContractJobService service;

    @BeforeEach
    void setUp() {
        ContractJobReader jobReader = transactional(
                new ContractJobReader(jobRepository, documentRepository, sourceRepository, workflowMapper, clock));
        ContractIdempotencyReceiptStore receiptStore = transactional(
                new ContractIdempotencyReceiptStore(receiptRepository, mock(ContractMetrics.class), clock));
        ContractIdempotencyExecutor executor = new ContractIdempotencyExecutor(requestHasher, receiptStore);
        ContractJobCreationProcessor creationProcessor = new ContractJobCreationProcessor(
                jobReader, jobAppender, idGenerator, requestHasher, executor, mock(ContractRequestValidator.class));
        service = transactional(new ContractJobService(
                jobReader,
                creationProcessor,
                requestHasher,
                executor,
                new ContractUploadLinkIssuer(putDescriptorIssuer, clock),
                mock(ContractSubmissionWriter.class),
                mock(ContractSourceVersionValidator.class),
                new ContractUploadCompletionReader(sourceVerifier)));
    }

    @Test
    void creationAndReplaySignEachSourceOnceAfterTheReceiptTransactionCommits() {
        ContractJobSnapshot job = snapshot();
        CreateContractJobCommand command = new CreateContractJobCommand(11L, List.of());
        AtomicReference<ContractIdempotencyReceipt> savedReceipt = new AtomicReference<>();
        when(idGenerator.generateUuid()).thenReturn(JOB_ID, UUID.randomUUID());
        when(requestHasher.hashPayload(command)).thenReturn("payload");
        when(requestHasher.hashIdempotencyKey("key")).thenReturn("key-hash");
        when(receiptRepository.findCurrentForUpdate("JOB_CREATE", 1L, "key-hash"))
                .thenAnswer(invocation -> Optional.ofNullable(savedReceipt.get()));
        when(receiptRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            ContractIdempotencyReceipt receipt = invocation.getArgument(0);
            savedReceipt.set(receipt);
            return receipt;
        });
        when(jobAppender.createJob(1L, command, JOB_ID)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            return job;
        });
        ownedJob(job);
        when(putDescriptorIssuer.issue(any(), any(), any(Long.class), any(), any()))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    assertThat(transactionManager.commits).isPositive();
                    return DESCRIPTOR;
                });

        ContractJobCreationResult created = service.createPutJob(1L, "key", command);
        ContractJobCreationResult replayed = service.createPutJob(1L, "key", command);
        assertThat(created.job()).isSameAs(job);
        assertThat(replayed.job()).isSameAs(job);
        assertThat(created.uploadDescriptors()).containsOnlyKeys(SOURCE_ID.toString(), "second-source");
        assertThat(replayed.uploadDescriptors()).isEqualTo(created.uploadDescriptors());
        verify(jobAppender).createJob(1L, command, JOB_ID);
        verify(receiptRepository).saveAndFlush(any());
        InOrder signing = inOrder(putDescriptorIssuer);
        signing.verify(putDescriptorIssuer)
                .issue("original", "image/jpeg", 10L, "first-checksum", NOW.plusSeconds(300));
        signing.verify(putDescriptorIssuer)
                .issue("second-original", "image/png", 20L, "second-checksum", NOW.plusSeconds(300));
        signing.verify(putDescriptorIssuer)
                .issue("original", "image/jpeg", 10L, "first-checksum", NOW.plusSeconds(300));
        signing.verify(putDescriptorIssuer)
                .issue("second-original", "image/png", 20L, "second-checksum", NOW.plusSeconds(300));
        signing.verifyNoMoreInteractions();
        assertThat(transactionManager.commits).isEqualTo(2);
    }

    @Test
    void creationReplayDoesNotIssuePutLinksForExpiredOrSubmittedJobs() {
        ContractJobSnapshot base = snapshot();
        ContractUploadLinkIssuer uploadLinkIssuer =
                new ContractUploadLinkIssuer(putDescriptorIssuer, Clock.fixed(NOW, ZoneOffset.UTC));
        for (ExternalContractJobStatus status : ExternalContractJobStatus.values()) {
            ContractJobSnapshot unavailable = new ContractJobSnapshot(
                    base.jobId(),
                    base.userId(),
                    base.propertyId(),
                    status,
                    base.documents(),
                    NOW,
                    NOW,
                    status == ExternalContractJobStatus.UPLOADING ? NOW : NOW.plusSeconds(300),
                    null,
                    null);

            ContractJobCreationResult replayed = uploadLinkIssuer.issuePutForCreation(unavailable);

            assertThat(replayed.job()).isSameAs(unavailable);
            assertThat(replayed.uploadDescriptors()).isEmpty();
        }
        verifyNoInteractions(putDescriptorIssuer);
    }

    @Test
    void putRefreshAndCompletionReleaseReadTransactionBeforeStorageAccess() {
        ContractJobSnapshot job = snapshot();
        ownedJob(job);
        ownedSource(job);
        ContractUploadDescriptor putDescriptor = ContractUploadDescriptor.ofPut(
                URI.create("https://example.invalid/original"), Map.of("if-none-match", "*"), NOW.plusSeconds(60));
        when(putDescriptorIssuer.issue("original", "image/jpeg", 10L, "first-checksum", NOW.plusSeconds(300)))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return putDescriptor;
                });
        when(sourceVerifier.verifyUploaded(job.documents().getFirst().sources().getFirst()))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return "verified-v1";
                });

        assertThat(service.refreshPutUploadDescriptor(1L, JOB_ID.toString(), SOURCE_ID.toString()))
                .isSameAs(putDescriptor);
        assertThat(service.completeUpload(1L, JOB_ID.toString(), SOURCE_ID.toString())
                        .versionId())
                .isEqualTo("verified-v1");
    }

    @Test
    void putRefreshAndCompletionRejectExpiredAndSubmittedJobsBeforeStorageAccess() {
        ContractJobSnapshot base = snapshot();
        for (ExternalContractJobStatus status :
                List.of(ExternalContractJobStatus.UPLOADING, ExternalContractJobStatus.PROCESSING)) {
            ContractJobSnapshot unavailable = new ContractJobSnapshot(
                    base.jobId(),
                    base.userId(),
                    base.propertyId(),
                    status,
                    base.documents(),
                    NOW,
                    NOW,
                    status == ExternalContractJobStatus.UPLOADING ? NOW : NOW.plusSeconds(300),
                    null,
                    null);
            ownedJob(unavailable);
            ownedSource(unavailable);
            assertThatThrownBy(() -> service.refreshPutUploadDescriptor(1L, JOB_ID.toString(), SOURCE_ID.toString()))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.CONTRACT_OCR_JOB_NOT_COMMITTABLE);
            assertThatThrownBy(() -> service.completeUpload(1L, JOB_ID.toString(), SOURCE_ID.toString()))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.CONTRACT_OCR_JOB_NOT_COMMITTABLE);
        }
        verifyNoInteractions(putDescriptorIssuer, sourceVerifier);
    }

    @Test
    void completionCannotInspectAnotherUsersJobOrAnotherJobsSource() {
        when(jobRepository.findByJobPublicIdAndUserIdAndDeletedAtIsNull(JOB_ID, 2L))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.completeUpload(2L, JOB_ID.toString(), SOURCE_ID.toString()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_JOB_NOT_FOUND);
        ownedJob(snapshot());
        ContractSource unrelated = mock(ContractSource.class);
        when(unrelated.getJobPublicId()).thenReturn(UUID.randomUUID());
        when(sourceRepository.findBySourcePublicIdAndUserIdAndDeletedAtIsNull(SOURCE_ID, 1L))
                .thenReturn(Optional.of(unrelated));
        assertThatThrownBy(() -> service.completeUpload(1L, JOB_ID.toString(), SOURCE_ID.toString()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_SOURCE_NOT_FOUND);
        verifyNoInteractions(sourceVerifier);
    }

    private void ownedSource(ContractJobSnapshot job) {
        ContractSource source = mock(ContractSource.class);
        when(source.getJobPublicId()).thenReturn(JOB_ID);
        when(source.getStatus()).thenReturn(ContractSourceStatus.AWAITING_UPLOAD);
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isTrue();
                    assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                            .isTrue();
                    return Optional.of(source);
                })
                .when(sourceRepository)
                .findBySourcePublicIdAndUserIdAndDeletedAtIsNull(SOURCE_ID, 1L);
        when(workflowMapper.toSource(source))
                .thenReturn(job.documents().getFirst().sources().getFirst());
    }

    private void ownedJob(ContractJobSnapshot snapshot) {
        ContractJob job = mock(ContractJob.class);
        when(jobRepository.findByJobPublicIdAndUserIdAndDeletedAtIsNull(JOB_ID, 1L))
                .thenReturn(Optional.of(job));
        when(workflowMapper.toJob(eq(job), any(), any())).thenReturn(snapshot);
    }

    private ContractJobSnapshot snapshot() {
        ContractSourceSnapshot first = new ContractSourceSnapshot(
                SOURCE_ID.toString(),
                0,
                ExternalContractSourceStatus.AWAITING_UPLOAD,
                "image/jpeg",
                10L,
                "first-checksum",
                "original",
                null);
        ContractSourceSnapshot second = new ContractSourceSnapshot(
                "second-source",
                1,
                ExternalContractSourceStatus.AWAITING_UPLOAD,
                "image/png",
                20L,
                "second-checksum",
                "second-original",
                null);
        ContractDocumentSnapshot document = new ContractDocumentSnapshot(
                "document", 0, null, null, null, null, null, null, List.of(first, second), NOW, NOW);
        return new ContractJobSnapshot(
                JOB_ID.toString(),
                1L,
                11L,
                ExternalContractJobStatus.UPLOADING,
                List.of(document),
                NOW,
                NOW,
                NOW.plusSeconds(300),
                null,
                null);
    }

    @SuppressWarnings("unchecked")
    private <T> T transactional(T target) {
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        TransactionInterceptor interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(transactionManager);
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        interceptor.afterPropertiesSet();
        proxy.addAdvice(interceptor);
        return (T) proxy.getProxy();
    }

    private static class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private int commits;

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
        protected void doRollback(DefaultTransactionStatus status) {}
    }
}
