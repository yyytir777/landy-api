package com.landy.batch.global.infra.batch.launch;

import static com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher.JOB_VERSION_PARAMETER;
import static com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher.TARGET_DATE_PARAMETER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameter;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.launch.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.launch.JobInstanceAlreadyCompleteException;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.core.task.TaskRejectedException;

@ExtendWith(MockitoExtension.class)
@DisplayName("날짜 기반 Batch 시작")
class DateBasedBatchJobLauncherTest {

    private static final String JOB_NAME = "dailyNotificationJob";
    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 8, 31);

    /**
     * 배포 사이에 값이 유지돼야 하는 lock 키다.
     *
     * <p>롤링 배포 중에는 구·신 인스턴스가 함께 떠 있다. 키를 바꾸면 둘이 서로 다른 키를 잡아 같은 날짜 Job이 두 번
     * 시작될 수 있어, 이 테스트가 값 자체를 고정한다.
     */
    private static final Map<String, Long> PINNED_LOCK_KEYS = Map.of(
            "dailyNotificationJob", 0x4C414E4459424154L,
            "dueAlimtalkJob", 0x414C494D54414C4BL,
            "dailyDispatchAuditJob", 0x4449535041554454L,
            "silentWakeupJob", 0x53494C454E54574BL,
            "refreshTokenHistoryCleanupJob", 0x5245465245534801L,
            "maintenanceRequestExpiryJob", 0x4D41494E54455850L,
            "maintenancePhotoCleanupJob", 0x4D41494E5450484FL);

    private final List<Long> acquiredLockKeys = new ArrayList<>();

    /** 잡은 키를 기록하고 그대로 실행한다. 실제 구현은 PostgreSQL advisory lock이다. */
    private final BatchLaunchLock launchLock = (lockKey, launch) -> {
        acquiredLockKeys.add(lockKey);
        launch.run();
    };

    @Mock
    private JobOperator jobOperator;

    @Mock
    private JobRepository jobRepository;

    @ParameterizedTest
    @CsvSource({
        "dailyNotificationJob, v4",
        "dueAlimtalkJob, v3",
        "dailyDispatchAuditJob, v1",
        "silentWakeupJob, v1",
        "refreshTokenHistoryCleanupJob, v1",
        "maintenanceRequestExpiryJob, v1",
        "maintenancePhotoCleanupJob, v1"
    })
    @DisplayName("targetDate는 식별 파라미터로, Job 정의 버전은 비식별 파라미터로 실어 시작한다")
    void startsWithIdentifyingTargetDateAndNonIdentifyingJobVersion(String jobName, String expectedVersion)
            throws Exception {
        given(jobOperator.start(any(Job.class), any(JobParameters.class))).willReturn(execution(BatchStatus.STARTING));

        launcher().launch(jobName, TARGET_DATE);

        ArgumentCaptor<JobParameters> captor = ArgumentCaptor.forClass(JobParameters.class);
        verify(jobOperator).start(any(Job.class), captor.capture());
        JobParameters parameters = captor.getValue();
        assertThat(parameters.getLocalDate(TARGET_DATE_PARAMETER)).isEqualTo(TARGET_DATE);
        assertThat(parameters.getParameter(TARGET_DATE_PARAMETER).identifying()).isTrue();
        JobParameter<?> jobVersion = parameters.getParameter(JOB_VERSION_PARAMETER);
        assertThat(jobVersion.value()).isEqualTo(expectedVersion);
        assertThat(jobVersion.identifying())
                .as("식별 파라미터가 되면 버전을 올린 배포 뒤 같은 날짜가 새 JobInstance로 한 번 더 돈다")
                .isFalse();
    }

    @Test
    @DisplayName("Job마다 고정된 전용 lock 키를 잡고 그 안에서 시작한다")
    void startsInsidePinnedLockKeyPerJob() throws Exception {
        given(jobOperator.start(any(Job.class), any(JobParameters.class))).willReturn(execution(BatchStatus.STARTING));
        DateBasedBatchJobLauncher launcher = launcher();

        PINNED_LOCK_KEYS.keySet().forEach(jobName -> launcher.launch(jobName, TARGET_DATE));

        assertThat(acquiredLockKeys).containsExactlyInAnyOrderElementsOf(PINNED_LOCK_KEYS.values());
    }

    @Test
    @DisplayName("실행 이력 없는 JobInstance를 먼저 정리하고 시작한다")
    void removesExecutionlessInstanceBeforeStarting() throws Exception {
        JobInstance orphan = new JobInstance(9L, JOB_NAME);
        given(jobRepository.getJobInstance(anyString(), any())).willReturn(orphan);
        given(jobRepository.getJobExecutions(orphan)).willReturn(List.of());
        given(jobOperator.start(any(Job.class), any(JobParameters.class))).willReturn(execution(BatchStatus.STARTING));

        launcher().launch(JOB_NAME, TARGET_DATE);

        InOrder order = inOrder(jobRepository, jobOperator);
        order.verify(jobRepository).deleteJobInstance(orphan);
        order.verify(jobOperator).start(any(Job.class), any(JobParameters.class));
    }

    @Test
    @DisplayName("이미 실행 중이거나 이미 완료된 날짜는 조용히 끝난다")
    void treatsAlreadyStartedInstanceAsIdempotentNoOp() throws Exception {
        given(jobOperator.start(any(Job.class), any(JobParameters.class)))
                .willThrow(new JobExecutionAlreadyRunningException("running"))
                .willThrow(new JobInstanceAlreadyCompleteException("complete"));
        DateBasedBatchJobLauncher launcher = launcher();

        assertThatCode(() -> launcher.launch(JOB_NAME, TARGET_DATE)).doesNotThrowAnyException();
        assertThatCode(() -> launcher.launch(JOB_NAME, TARGET_DATE)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("worker가 거절한 실행은 시작 실패로 올린다")
    void rejectsExecutionRefusedByExecutor() throws Exception {
        JobExecution rejected = execution(BatchStatus.FAILED);
        rejected.setExitStatus(ExitStatus.FAILED.addExitDescription(new TaskRejectedException("worker busy")));
        given(jobOperator.start(any(Job.class), any(JobParameters.class))).willReturn(rejected);

        assertThatThrownBy(() -> launcher().launch(JOB_NAME, TARGET_DATE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(JOB_NAME);
    }

    @Test
    @DisplayName("시작 직후 스스로 실패한 실행은 거절로 오분류하지 않는다")
    void doesNotMistakeFastFailedExecutionForRejection() throws Exception {
        given(jobOperator.start(any(Job.class), any(JobParameters.class))).willReturn(execution(BatchStatus.FAILED));

        assertThatCode(() -> launcher().launch(JOB_NAME, TARGET_DATE)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("날짜 기반으로 시작할 수 없는 Job 이름은 거부한다")
    void rejectsJobThatCannotBeLaunchedByDate() {
        DateBasedBatchJobLauncher launcher = launcher();

        assertThatThrownBy(() -> launcher.launch("someOtherJob", TARGET_DATE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(acquiredLockKeys).isEmpty();
    }

    private DateBasedBatchJobLauncher launcher() {
        return new DateBasedBatchJobLauncher(jobOperator, jobRepository, launchLock, jobs());
    }

    /** lock 키 표에 있는 Job이 모두 빈으로 떠 있는 상태를 흉내 낸다. */
    private List<Job> jobs() {
        return PINNED_LOCK_KEYS.keySet().stream()
                .map(DateBasedBatchJobLauncherTest::job)
                .toList();
    }

    private static Job job(String jobName) {
        Job job = mock(Job.class);
        given(job.getName()).willReturn(jobName);
        return job;
    }

    private JobExecution execution(BatchStatus status) {
        JobExecution execution = new JobExecution(7L, new JobInstance(3L, JOB_NAME), new JobParameters());
        execution.setStatus(status);
        return execution;
    }
}
