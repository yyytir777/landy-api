package com.landy.batch.global.infra.batch.launch;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toUnmodifiableMap;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.InvalidJobParametersException;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.launch.JobInstanceAlreadyCompleteException;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.launch.JobRestartException;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * 날짜를 식별 파라미터로 쓰는 Job의 시작·재시작 요청을 한 규약으로 처리한다.
 *
 * <p>호출자는 Job 이름만 안다. 파라미터 구성과 lock 키를 한곳이 소유하므로, Job이 파라미터 이름을 다르게 적거나
 * lock 키를 빠뜨려 복구 시점에만 드러나는 경로가 생기지 않는다.
 *
 * <p>중복 실행은 Spring Batch 메타데이터가 막는다. JobInstance 유니크 제약과 already-complete/already-running
 * 판정이다. 다만 그 판정과 execution 생성 사이는 원자적이지 않아, 두 JVM이 동시에 "실행 중 아님"을 읽으면 같은
 * 날짜가 두 번 시작될 수 있다. 그 구간만 advisory lock으로 직렬화한다.
 */
@Slf4j
@Component
public class DateBasedBatchJobLauncher {

    public static final String TARGET_DATE_PARAMETER = "targetDate";

    /**
     * 이 실행이 어느 Job 정의로 돌았는지다. <b>비식별 파라미터</b>라 JobInstance 식별에 들어가지 않는다.
     *
     * <p>식별에 넣으면 버전을 올린 배포 뒤 같은 날짜가 새 JobInstance가 돼 그날 Job이 한 번 더 돈다.
     * 알림·알림톡이 두 번 나간다는 뜻이다. 기록만 남겨 실행 이력에서 정의 세대를 읽을 수 있게 한다.
     */
    public static final String JOB_VERSION_PARAMETER = "jobVersion";

    /**
     * Job 이름별 시작 lock 키와 정의 버전이다. <b>두 값의 규칙이 서로 반대이므로 헷갈리지 않아야 한다.</b>
     *
     * <p><b>lock 키는 바꾸지 않는다.</b> 키를 Job마다 다르게 두는 이유는 무관한 Job의 시작까지 직렬화하지 않기
     * 위해서다. 롤링 배포 중에는 구·신 인스턴스가 함께 떠 있고, 둘이 서로 다른 키를 잡으면 같은 날짜 Job이 두 번
     * 시작될 수 있다.
     *
     * <p><b>버전은 Job 정의가 의미 있게 바뀔 때 올린다</b>: Step 추가·제거·순서 변경, 대상 선정이나 발송 조건
     * 같은 처리 규칙 변경, Reader/Writer 교체. 이름 정리나 리팩토링으로는 올리지 않는다. 올리는 것을 잊어도 실행은
     * 정상이며 이력의 라벨만 옛 값으로 남는다. → docs/BATCH.md
     *
     * <p>새 날짜 기반 Job은 여기에 한 줄을 더해야 한다. 없으면 시작 요청이 그 자리에서 실패한다.
     */
    private static final Map<String, BatchJobLaunchSpec> LAUNCH_SPECS = Map.of(
            "dailyNotificationJob", new BatchJobLaunchSpec(0x4C414E4459424154L, "v4"),
            "dueAlimtalkJob", new BatchJobLaunchSpec(0x414C494D54414C4BL, "v3"),
            "dailyDispatchAuditJob", new BatchJobLaunchSpec(0x4449535041554454L, "v1"),
            "silentWakeupJob", new BatchJobLaunchSpec(0x53494C454E54574BL, "v1"),
            "refreshTokenHistoryCleanupJob", new BatchJobLaunchSpec(0x5245465245534801L, "v1"),
            "maintenanceRequestExpiryJob", new BatchJobLaunchSpec(0x4D41494E54455850L, "v1"),
            "maintenancePhotoCleanupJob", new BatchJobLaunchSpec(0x4D41494E5450484FL, "v1"));

    private record BatchJobLaunchSpec(long lockKey, String version) {}

    private final JobOperator jobOperator;
    private final JobRepository jobRepository;
    private final BatchLaunchLock launchLock;
    private final Map<String, Job> jobsByName;

    public DateBasedBatchJobLauncher(
            JobOperator jobOperator, JobRepository jobRepository, BatchLaunchLock launchLock, List<Job> jobs) {
        this.jobOperator = jobOperator;
        this.jobRepository = jobRepository;
        this.launchLock = launchLock;
        this.jobsByName = jobs.stream().collect(toUnmodifiableMap(Job::getName, identity()));
    }

    public void launch(String jobName, LocalDate targetDate) {
        Objects.requireNonNull(targetDate, "targetDate는 필수입니다.");
        Job job = jobsByName.get(jobName);
        BatchJobLaunchSpec spec = LAUNCH_SPECS.get(jobName);
        if (job == null || spec == null) {
            throw new IllegalArgumentException("날짜 기반으로 시작할 수 있는 Batch Job이 아닙니다: job=" + jobName);
        }

        JobParameters parameters = new JobParametersBuilder()
                .addLocalDate(TARGET_DATE_PARAMETER, targetDate)
                .addString(JOB_VERSION_PARAMETER, spec.version(), false)
                .toJobParameters();
        launchLock.execute(spec.lockKey(), () -> startWhileLocked(job, parameters, targetDate));
    }

    private void startWhileLocked(Job job, JobParameters parameters, LocalDate targetDate) {
        String jobName = job.getName();
        try {
            removeExecutionlessInstance(job, parameters);
            JobExecution execution = jobOperator.start(job, parameters);
            if (isRejectedByExecutor(execution)) {
                throw new IllegalStateException(
                        "Batch 실행 요청이 거절됐습니다: job=" + jobName + ", status=" + execution.getStatus());
            }
            log.info(
                    "Batch 시작: job={}, date={}, executionId={}, status={}",
                    jobName,
                    targetDate,
                    execution.getId(),
                    execution.getStatus());
        } catch (JobExecutionAlreadyRunningException alreadyRunning) {
            log.info("Batch가 이미 실행 중입니다: job={}, date={}", jobName, targetDate);
        } catch (JobInstanceAlreadyCompleteException alreadyComplete) {
            log.debug("Batch가 이미 완료됐습니다: job={}, date={}", jobName, targetDate);
        } catch (JobRestartException | InvalidJobParametersException exception) {
            throw new IllegalStateException("Batch를 시작할 수 없습니다: job=" + jobName, exception);
        }
    }

    /**
     * executor 거절과 비동기 Job의 빠른 자체 실패를 구분한다. Job은 시작 직후 worker 스레드에서 실행되므로 여기서 status만 보면
     * 이미 FAILED로 끝난 정상 실행을 거절로 오분류한다. 거절은 launcher가 exit description에 {@link TaskRejectedException}을
     * 기록하는 동기 경로라서 그 흔적으로만 판별한다.
     */
    private boolean isRejectedByExecutor(JobExecution execution) {
        if (!execution.getStatus().isUnsuccessful()) {
            return false;
        }
        String exitDescription = execution.getExitStatus().getExitDescription();
        return exitDescription != null && exitDescription.contains(TaskRejectedException.class.getName());
    }

    /** Spring Batch 6에서 instance 생성 뒤 execution 생성 전에 종료된 시작 gap을 다음 launch가 회수한다. */
    private void removeExecutionlessInstance(Job job, JobParameters parameters) {
        JobInstance instance = jobRepository.getJobInstance(job.getName(), parameters);
        if (instance == null || !jobRepository.getJobExecutions(instance).isEmpty()) {
            return;
        }

        log.warn("실행 이력 없는 Batch JobInstance를 정리합니다: job={}, instanceId={}", job.getName(), instance.getId());
        jobRepository.deleteJobInstance(instance);
    }
}
