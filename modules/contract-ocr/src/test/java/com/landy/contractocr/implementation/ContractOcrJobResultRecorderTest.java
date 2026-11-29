package com.landy.contractocr.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.contractocr.ContractOcrLegacyFixtures;
import com.landy.contractocr.application.ContractOcrResultNotificationPort;
import com.landy.contractocr.application.dto.ContractOcrJobResult;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.domain.event.ContractOcrResultReadyEvent;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;

@ExtendWith(MockitoExtension.class)
class ContractOcrJobResultRecorderTest {

    private static final Instant NOW = Instant.parse("2026-10-02T00:00:00Z");

    @Mock
    private ContractOcrJobRepository jobs;

    @Mock
    private ContractOcrDocumentRepository documents;

    @Mock
    private ContractOcrResultNotificationPort notifications;

    @Mock
    private ApplicationEventPublisher events;

    private ContractOcrJobResultRecorder recorder;
    private ContractOcrJobResultNotifier notifier;
    private UUID jobId;
    private ContractOcrJob job;

    @BeforeEach
    void setUp() {
        recorder = new ContractOcrJobResultRecorder(
                jobs, documents, notifications, Clock.fixed(NOW, ZoneOffset.UTC), events);
        notifier = new ContractOcrJobResultNotifier(jobs, recorder);
        jobId = UUID.randomUUID();
        job = ContractOcrLegacyFixtures.processingJob(jobId, 7L, 11L);
        job.markCompleted(NOW, NOW.plusSeconds(3600));
        given(jobs.findByJobPublicIdForUpdate(jobId)).willReturn(Optional.of(job));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    @DisplayName("단건·복수 무알림 반려는 완료 마커만 남겨 복구가 알림과 이벤트를 만들지 않는다")
    void allSilentResultsAreCompletedWithoutNotificationAndStaySilentOnRecovery(int count) {
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(IntStream.range(0, count)
                        .mapToObj(ignored -> rejected(false))
                        .toList());

        assertThat(recorder.recordIfSettled(jobId)).isNull();
        given(jobs.findSettledUnnotifiedJobIds(any())).willReturn(List.of(jobId));
        assertThat(notifier.reconcileUnnotified(10)).isZero();

        assertThat(job.getResultNotifiedAt()).isEqualTo(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        verifyNoInteractions(notifications, events);
        verify(documents, times(1)).findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId);
    }

    @Test
    @DisplayName("일반 단건 반려는 실패 건수와 문서 ID를 알림에 싣는다")
    void ordinaryRejectionStillNotifies() {
        ContractOcrDocument rejected = rejected(true);
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(rejected));

        assertThat(recorder.recordIfSettled(jobId)).isEqualTo(new ContractOcrJobResult(0, 1));

        verify(notifications)
                .enqueue(
                        7L,
                        jobId.toString(),
                        0,
                        1,
                        null,
                        rejected.getDocumentPublicId().toString());
        verify(events).publishEvent(any(ContractOcrResultReadyEvent.class));
        assertThat(job.getResultNotifiedAt()).isNotNull();
    }

    @Test
    @DisplayName("일반 등록·반려 묶음은 성공과 실패를 그대로 집계한다")
    void ordinaryMixedResultStillNotifies() {
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registered(), rejected(true)));

        assertThat(recorder.recordIfSettled(jobId)).isEqualTo(new ContractOcrJobResult(1, 1));

        verify(notifications).enqueue(7L, jobId.toString(), 1, 1, 42L, null);
    }

    @Test
    @DisplayName("등록과 무알림 반려는 등록만 집계하고 알림 대상 단건의 ID를 유지한다")
    void silentRejectionDoesNotHideRegistration() {
        ContractOcrDocument registered = registered();
        ContractOcrLegacyFixtures.set(registered, "resultNotificationSuppressed", true);
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registered, rejected(false)));

        assertThat(recorder.recordIfSettled(jobId)).isEqualTo(new ContractOcrJobResult(1, 0));

        verify(notifications)
                .enqueue(
                        7L,
                        jobId.toString(),
                        1,
                        0,
                        42L,
                        registered.getDocumentPublicId().toString());
        verify(events).publishEvent(any(ContractOcrResultReadyEvent.class));
    }

    @Test
    @DisplayName("일반 반려와 무알림 반려는 알림 대상 반려만 집계하고 그 문서 ID를 유지한다")
    void silentRejectionDoesNotHideOrdinaryFailure() {
        ContractOcrDocument rejected = rejected(true);
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(rejected, rejected(false)));

        assertThat(recorder.recordIfSettled(jobId)).isEqualTo(new ContractOcrJobResult(0, 1));

        verify(notifications)
                .enqueue(
                        7L,
                        jobId.toString(),
                        0,
                        1,
                        null,
                        rejected.getDocumentPublicId().toString());
    }

    @Test
    @DisplayName("등록·일반 반려·무알림 반려는 알림 대상 성공과 실패만 집계한다")
    void mixedResultCountsOnlyNotifyingDocuments() {
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(registered(), rejected(true), rejected(false)));

        assertThat(recorder.recordIfSettled(jobId)).isEqualTo(new ContractOcrJobResult(1, 1));

        verify(notifications).enqueue(7L, jobId.toString(), 1, 1, 42L, null);
    }

    @Test
    @DisplayName("무알림 반려가 있어도 전체 문서의 미결정을 먼저 확인하고 완료 마커를 남기지 않는다")
    void pendingDecisionIsCheckedBeforeSuppression() {
        ContractOcrDocument pending = pending();
        ContractOcrLegacyFixtures.set(pending, "resultNotificationSuppressed", true);
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(rejected(false), pending));

        assertThat(recorder.recordIfSettled(jobId)).isNull();

        assertThat(job.getResultNotifiedAt()).isNull();
        verifyNoInteractions(notifications, events);
    }

    @Test
    @DisplayName("직접 입력 반려는 문서별 문구를 보존하고 나머지 결과만 묶어 알린다")
    void customRejectionsAreSeparateFromTheOrdinaryAggregate() {
        ContractOcrDocument custom = pending();
        custom.rejectManually("UNREADABLE", true, "계약서 아래쪽을 다시 촬영해 주세요.");
        ContractOcrDocument second = pending();
        second.rejectManually("EXPIRED", true, "현재 계약서를 올려 주세요.");
        ContractOcrDocument silent = rejected(false);
        ContractOcrLegacyFixtures.set(silent, "rejectionNotificationMessage", "보내지 않을 문구");
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(custom, registered(), rejected(true), second, silent));

        assertThat(recorder.recordIfSettled(jobId)).isEqualTo(new ContractOcrJobResult(1, 3));
        assertThat(recorder.recordIfSettled(jobId)).isNull();

        verify(notifications).enqueue(7L, jobId.toString(), 1, 1, 42L, null);
        verify(notifications)
                .enqueueRejection(
                        7L, jobId.toString(), custom.getDocumentPublicId().toString(), "계약서 아래쪽을 다시 촬영해 주세요.");
        verify(notifications)
                .enqueueRejection(
                        7L, jobId.toString(), second.getDocumentPublicId().toString(), "현재 계약서를 올려 주세요.");
        verifyNoMoreInteractions(notifications);
        verify(events).publishEvent(any(ContractOcrResultReadyEvent.class));
    }

    @Test
    @DisplayName("직접 입력 반려만 있으면 복구도 기본 요약을 중복 적재하지 않는다")
    void customOnlyRecoveryDoesNotAlsoEnqueueADefaultSummary() {
        ContractOcrDocument custom = pending();
        custom.rejectManually("UNREADABLE", true, "서명 부분을 확인해 주세요.");
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(custom));
        given(jobs.findSettledUnnotifiedJobIds(any())).willReturn(List.of(jobId));

        assertThat(notifier.reconcileUnnotified(10)).isEqualTo(1);
        assertThat(notifier.reconcileUnnotified(10)).isZero();

        verify(notifications)
                .enqueueRejection(
                        7L, jobId.toString(), custom.getDocumentPublicId().toString(), "서명 부분을 확인해 주세요.");
        verifyNoMoreInteractions(notifications);
        assertThat(job.getResultNotifiedAt()).isNotNull();
    }

    @Test
    @DisplayName("복구는 무알림 묶음의 완료와 일반 묶음의 적재를 구분해 알림 적재 수만 반환한다")
    void recoveryCountsOnlyEnqueuedResults() {
        UUID ordinaryJobId = UUID.randomUUID();
        ContractOcrJob ordinaryJob = ContractOcrLegacyFixtures.processingJob(ordinaryJobId, 7L, 11L);
        ordinaryJob.markCompleted(NOW, NOW.plusSeconds(3600));
        given(jobs.findSettledUnnotifiedJobIds(any())).willReturn(List.of(jobId, ordinaryJobId));
        given(jobs.findByJobPublicIdForUpdate(ordinaryJobId)).willReturn(Optional.of(ordinaryJob));
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId))
                .willReturn(List.of(rejected(false)));
        given(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(ordinaryJobId))
                .willReturn(List.of(registered()));

        assertThat(notifier.reconcileUnnotified(10)).isEqualTo(1);

        assertThat(job.getResultNotifiedAt()).isNotNull();
        assertThat(ordinaryJob.getResultNotifiedAt()).isNotNull();
        verify(events, times(1)).publishEvent(any(ContractOcrResultReadyEvent.class));
    }

    private ContractOcrDocument pending() {
        return ContractOcrLegacyFixtures.reviewRequiredDocument(UUID.randomUUID(), jobId, 7L, 11L);
    }

    private ContractOcrDocument registered() {
        ContractOcrDocument document = pending();
        document.markRegistered(42L);
        return document;
    }

    private ContractOcrDocument rejected(boolean notifyUser) {
        ContractOcrDocument document = pending();
        document.rejectManually("DUPLICATE", notifyUser);
        return document;
    }
}
