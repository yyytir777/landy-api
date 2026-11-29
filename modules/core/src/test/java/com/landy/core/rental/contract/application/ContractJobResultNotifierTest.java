package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.ContractDocumentStateFixture;
import com.landy.core.rental.contract.application.dto.ContractJobResult;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.event.ContractResultReadyEvent;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.core.rental.contract.implementation.ContractJobResultNotifier;
import com.landy.core.rental.contract.implementation.ContractJobResultRecorder;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;

@ExtendWith(MockitoExtension.class)
class ContractJobResultNotifierTest {

    private static final Instant NOW = Instant.parse("2026-08-14T10:00:00Z");

    @Mock
    private ContractJobRepository jobRepository;

    @Mock
    private ContractDocumentRepository documentRepository;

    @Mock
    private ContractResultNotifications contractResultNotifications;

    @Mock
    private ApplicationEventPublisher applicationEventPublisher;

    private ContractJobResultNotifier notifier;
    private ContractJobResultRecorder recorder;
    private UUID jobId;
    private ContractJob job;

    @BeforeEach
    void setUp() {
        // 적재 트랜잭션은 ContractJobResultRecorder의 @Transactional이 소유한다.
        // 단위 테스트는 프록시 없이 실제 recorder를 엮어 적재 판정을 그대로 검증한다.
        recorder = new ContractJobResultRecorder(
                jobRepository,
                documentRepository,
                contractResultNotifications,
                Clock.fixed(NOW, ZoneOffset.UTC),
                applicationEventPublisher);
        notifier = new ContractJobResultNotifier(jobRepository, recorder);
        jobId = UUID.randomUUID();
        job = ContractJob.create(jobId, 7L, 11L, NOW, NOW.plusSeconds(3600));
    }

    @Test
    @DisplayName("모든 document가 등록 완료면 성공 집계로 푸시하고 발송 마커를 남긴다")
    void notifiesAllRegistered() {
        completeJob();
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registeredDocument(41L, 0), registeredDocument(42L, 1)));

        boolean enqueued = reconcileOnly(jobId);

        assertThat(enqueued).isTrue();
        verify(contractResultNotifications).enqueueResult(7L, jobId.toString(), 2, 0, null, null);
        verify(applicationEventPublisher).publishEvent(any(ContractResultReadyEvent.class));
        assertThat(job.getResultNotifiedAt()).isNotNull();
    }

    @Test
    @DisplayName("회수가 적재한 job 수만 돌려주고 적재하지 않은 job은 이벤트를 발행하지 않는다")
    void reconcileCountsOnlyEnqueuedJobs() {
        completeJob();
        UUID silentJobId = UUID.randomUUID();
        ContractJob silentJob = ContractJob.create(silentJobId, 7L, 11L, NOW, NOW.plusSeconds(3600));
        silentJob.markCompleted(NOW, NOW.plusSeconds(3600));
        given(jobRepository.findSettledUnnotifiedJobIds(any())).willReturn(List.of(jobId, silentJobId));
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(jobRepository.findByJobPublicIdForUpdate(silentJobId)).willReturn(Optional.of(silentJob));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registeredDocument(42L, 0)));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(silentJobId))
                .willReturn(List.of(silentDocument(0)));

        int enqueued = notifier.reconcileUnnotified(10);

        assertThat(enqueued).isEqualTo(1);
        assertThat(silentJob.getResultNotifiedAt()).isNotNull();
        verify(applicationEventPublisher, times(1)).publishEvent(any(ContractResultReadyEvent.class));
        verify(contractResultNotifications, never()).dispatchReady(anyInt());
    }

    @Test
    @DisplayName("단건 성공이면 tenantId와 documentId를 payload에 싣는다")
    void notifiesSingleRegisteredWithIds() {
        completeJob();
        ContractDocument document = registeredDocument(42L, 0);
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(document));

        reconcileOnly(jobId);

        verify(contractResultNotifications)
                .enqueueResult(
                        7L,
                        jobId.toString(),
                        1,
                        0,
                        42L,
                        document.getDocumentPublicId().toString());
    }

    @Test
    @DisplayName("성공과 인식 불가가 섞이면 두 건수를 함께 집계한다")
    void notifiesMixedResult() {
        completeJob();
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registeredDocument(42L, 0), failedDocument(1)));

        reconcileOnly(jobId);

        verify(contractResultNotifications).enqueueResult(7L, jobId.toString(), 1, 1, 42L, null);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    @DisplayName("단건·복수 무알림 반려는 완료 마커만 남기고 재회수해도 알림과 이벤트를 만들지 않는다")
    void suppressesAllSilentResultsAndRecovery(int documentCount) {
        completeJob();
        List<ContractDocument> documents = java.util.stream.IntStream.range(0, documentCount)
                .mapToObj(this::silentDocument)
                .toList();
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(documents);

        assertThat(reconcileOnly(jobId)).isFalse();
        assertThat(notifier.reconcileUnnotified(10)).isZero();

        assertThat(job.getResultNotifiedAt()).isEqualTo(java.time.LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        verifyNoInteractions(contractResultNotifications, applicationEventPublisher);
        verify(documentRepository, times(1)).findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId);
    }

    @Test
    @DisplayName("등록과 무알림 반려가 섞이면 등록만 집계하고 남은 단건의 문서·임차인 ID를 싣는다")
    void excludesSilentRejectionFromRegisteredResult() {
        completeJob();
        ContractDocument registered = registeredDocument(42L, 0);
        // 억제 정책은 반려에만 적용한다. 잘못 남은 등록 문서의 값도 등록 결과를 숨기지 않는다.
        ReflectionTestUtils.setField(registered, "resultNotificationSuppressed", true);
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registered, silentDocument(1)));

        assertThat(reconcileOnly(jobId)).isTrue();

        verify(contractResultNotifications)
                .enqueueResult(
                        7L,
                        jobId.toString(),
                        1,
                        0,
                        42L,
                        registered.getDocumentPublicId().toString());
        verify(applicationEventPublisher).publishEvent(any(ContractResultReadyEvent.class));
    }

    @Test
    @DisplayName("일반 실패와 무알림 반려가 섞이면 일반 실패만 집계하고 그 문서 ID를 싣는다")
    void excludesSilentRejectionFromFailedResult() {
        completeJob();
        ContractDocument failure = failedDocument(0);
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(failure, silentDocument(1)));

        assertThat(reconcileOnly(jobId)).isTrue();

        verify(contractResultNotifications)
                .enqueueResult(
                        7L,
                        jobId.toString(),
                        0,
                        1,
                        null,
                        failure.getDocumentPublicId().toString());
    }

    @Test
    @DisplayName("등록·일반 실패·무알림 반려 묶음은 알림 대상의 성공과 실패만 집계한다")
    void excludesSilentRejectionFromMixedResult() {
        completeJob();
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registeredDocument(42L, 0), failedDocument(1), silentDocument(2)));

        assertThat(reconcileOnly(jobId)).isTrue();

        verify(contractResultNotifications).enqueueResult(7L, jobId.toString(), 1, 1, 42L, null);
    }

    @Test
    @DisplayName("사용자 결정으로 마지막 문서가 완료된 뒤 회수해도 저장된 반려 안내와 나머지 등록 결과를 각각 한 번만 적재한다")
    void recoveryKeepsStoredRejectionMessageAfterTheLastUserDecision() {
        completeJob();
        ContractDocument custom = failedDocument(0);
        ReflectionTestUtils.setField(custom, "rejectionNotificationMessage", "계약서 두 번째 장을 다시 올려 주세요.");
        ContractDocument pending = fallbackDocument(1);
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(custom, pending));

        assertThat(reconcileOnly(jobId)).isFalse();
        verifyNoInteractions(contractResultNotifications, applicationEventPublisher);
        pending.markRegistered(42L);
        assertThat(reconcileOnly(jobId)).isTrue();
        assertThat(reconcileOnly(jobId)).isFalse();

        verify(contractResultNotifications)
                .enqueueRejection(
                        7L, jobId.toString(), custom.getDocumentPublicId().toString(), "계약서 두 번째 장을 다시 올려 주세요.");
        verify(contractResultNotifications)
                .enqueueResult(
                        7L,
                        jobId.toString(),
                        1,
                        0,
                        42L,
                        pending.getDocumentPublicId().toString());
        verifyNoMoreInteractions(contractResultNotifications);
        verify(applicationEventPublisher, times(1)).publishEvent(any(ContractResultReadyEvent.class));
        assertThat(job.getResultNotifiedAt()).isNotNull();
    }

    @Test
    @DisplayName("복수 개별 반려 안내를 모두 보존하고 기본 묶음 알림은 중복 적재하지 않는다")
    void customOnlyResultsPreserveEveryMessageWithoutAnAggregateDuplicate() {
        completeJob();
        ContractDocument first = failedDocument(0);
        ContractDocument second = failedDocument(1);
        ReflectionTestUtils.setField(first, "rejectionNotificationMessage", "서명을 확인해 주세요.");
        ReflectionTestUtils.setField(second, "rejectionNotificationMessage", "임대료가 보이게 다시 찍어 주세요.");
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(first, second));

        assertThat(recorder.recordIfSettled(jobId)).isEqualTo(new ContractJobResult(0, 2));

        verify(contractResultNotifications)
                .enqueueRejection(
                        7L, jobId.toString(), first.getDocumentPublicId().toString(), "서명을 확인해 주세요.");
        verify(contractResultNotifications)
                .enqueueRejection(
                        7L, jobId.toString(), second.getDocumentPublicId().toString(), "임대료가 보이게 다시 찍어 주세요.");
        verifyNoMoreInteractions(contractResultNotifications);
    }

    @Test
    @DisplayName("개별·일반·무알림 반려가 섞여도 전체 통지 건수는 유지하고 나머지 문서만 묶음으로 안내한다")
    void mixedCustomResultsPreserveCountsAndExcludeSilentMessages() {
        completeJob();
        ContractDocument custom = failedDocument(0);
        ReflectionTestUtils.setField(custom, "rejectionNotificationMessage", "계약 기간을 확인해 주세요.");
        ContractDocument silent = silentDocument(1);
        ReflectionTestUtils.setField(silent, "rejectionNotificationMessage", "발송하면 안 되는 안내");
        ContractDocument registered = registeredDocument(42L, 2);
        ReflectionTestUtils.setField(registered, "rejectionNotificationMessage", "등록 문서에는 적용하지 않는 안내");
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(custom, silent, registered, failedDocument(3)));

        assertThat(recorder.recordIfSettled(jobId)).isEqualTo(new ContractJobResult(1, 2));

        verify(contractResultNotifications)
                .enqueueRejection(
                        7L, jobId.toString(), custom.getDocumentPublicId().toString(), "계약 기간을 확인해 주세요.");
        verify(contractResultNotifications).enqueueResult(7L, jobId.toString(), 1, 1, 42L, null);
        verifyNoMoreInteractions(contractResultNotifications);
    }

    @Test
    @DisplayName("무알림 반려와 미결정 문서가 섞이면 미결정 문서의 억제 값과 무관하게 전체 결정을 기다린다")
    void waitsForEveryDecisionBeforeApplyingSuppression() {
        completeJob();
        ContractDocument pending = fallbackDocument(1);
        ReflectionTestUtils.setField(pending, "resultNotificationSuppressed", true);
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(silentDocument(0), pending));

        assertThat(reconcileOnly(jobId)).isFalse();

        assertThat(job.getResultNotifiedAt()).isNull();
        verifyNoInteractions(contractResultNotifications, applicationEventPublisher);
    }

    @Test
    @DisplayName("재시도 대기 document가 하나라도 있으면 결과를 적재하지 않는다")
    void waitsForRetryableDocuments() {
        completeJob();
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registeredDocument(42L, 0), retryableDocument(1)));

        reconcileOnly(jobId);

        verifyNoInteractions(contractResultNotifications, applicationEventPublisher);
        assertThat(job.getResultNotifiedAt()).isNull();
    }

    @Test
    @DisplayName("일부가 등록돼도 REVIEW_REQUIRED 폴백이 남아 있으면 부분 결과를 적재하지 않는다")
    void waitsForFallbackDocumentsAfterPartialRegistration() {
        completeJob();
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
        given(documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registeredDocument(42L, 0), fallbackDocument(1)));

        reconcileOnly(jobId);

        verifyNoInteractions(contractResultNotifications, applicationEventPublisher);
        assertThat(job.getResultNotifiedAt()).isNull();
    }

    @Test
    @DisplayName("job이 아직 COMPLETED가 아니면 발송하지 않는다")
    void skipsWhenJobStillProcessing() {
        job.markProcessing(NOW, NOW.plusSeconds(3600));
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));

        reconcileOnly(jobId);

        verifyNoInteractions(contractResultNotifications, documentRepository, applicationEventPublisher);
    }

    @Test
    @DisplayName("이미 발송한 job은 다시 발송하지 않는다")
    void skipsWhenAlreadyNotified() {
        completeJob();
        job.markResultNotified(NOW);
        given(jobRepository.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));

        reconcileOnly(jobId);

        verifyNoInteractions(contractResultNotifications, documentRepository, applicationEventPublisher);
    }

    /** 회수가 이 job 하나만 찾았을 때 결과를 적재했는지 돌려준다. */
    private boolean reconcileOnly(UUID settledJobId) {
        given(jobRepository.findSettledUnnotifiedJobIds(any())).willReturn(List.of(settledJobId));
        return notifier.reconcileUnnotified(10) == 1;
    }

    private void completeJob() {
        job.markCompleted(NOW, NOW.plusSeconds(3600));
    }

    @SuppressWarnings("unchecked")
    private ContractDocument registeredDocument(Long tenantId, int index) {
        ContractDocument document = fallbackDocument(index);
        document.markRegistered(tenantId);
        return document;
    }

    /** REVIEW_REQUIRED + PENDING: 자동 등록이 거부되어 운영 폴백으로 남은 상태. */
    private ContractDocument fallbackDocument(int index) {
        ContractDocument document = ContractDocument.create(UUID.randomUUID(), jobId, 7L, 11L, index);
        return ContractDocumentStateFixture.reviewRequired(document, UUID.randomUUID(), 0);
    }

    private ContractDocument failedDocument(int index) {
        ContractDocument document = ContractDocument.create(UUID.randomUUID(), jobId, 7L, 11L, index);
        ContractDocumentStateFixture.failed(
                document, UUID.randomUUID(), ContractFailureType.SOURCE_INVALID, false, NOW);
        document.markDiscarded();
        return document;
    }

    private ContractDocument silentDocument(int index) {
        ContractDocument document = failedDocument(index);
        ReflectionTestUtils.setField(document, "resultNotificationSuppressed", true);
        return document;
    }

    private ContractDocument retryableDocument(int index) {
        ContractDocument document = ContractDocument.create(UUID.randomUUID(), jobId, 7L, 11L, index);
        return ContractDocumentStateFixture.failed(
                document, UUID.randomUUID(), ContractFailureType.WORKER_TIMEOUT, true, NOW.plusSeconds(60));
    }
}
