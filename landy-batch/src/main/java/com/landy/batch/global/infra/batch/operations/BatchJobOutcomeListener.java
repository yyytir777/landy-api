package com.landy.batch.global.infra.batch.operations;

import java.util.Locale;
import java.util.stream.Collectors;

import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 비동기 Job의 최종 성공·실패를 공통 metric과 구조화 로그로 남긴다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class BatchJobOutcomeListener implements JobExecutionListener {

    private static final String ABNORMAL_TERMINATION_MESSAGE =
            "Batch 실행 비정상 종료: job={}, executionId={}, status={}, exitStatus={}, steps={}";

    private final MeterRegistry meterRegistry;

    @Override
    public void afterJob(JobExecution jobExecution) {
        String jobName = jobExecution.getJobInstance().getJobName();
        String result = jobExecution.getStatus().name().toLowerCase(Locale.ROOT);
        meterRegistry
                .counter("batch.job.execution", "job", jobName, "result", result)
                .increment();

        if (jobExecution.getStatus() == BatchStatus.COMPLETED) {
            log.info(
                    "Batch 실행 완료: job={}, executionId={}, status={}",
                    jobName,
                    jobExecution.getId(),
                    jobExecution.getStatus());
            return;
        }

        Throwable failure =
                jobExecution.getAllFailureExceptions().stream().findFirst().orElse(null);
        // flow.fail()은 Job exit description에 Step의 부분 실패 건수를 이어주지 않는다.
        // 사용자별 오류와 발송 오류가 어디서 몇 건 발생했는지 운영 알림에서도 확인할 수 있게 남긴다.
        String stepOutcomes = jobExecution.getStepExecutions().stream()
                .map(step -> step.getStepName() + "[" + step.getExitStatus() + "]")
                .collect(Collectors.joining(", "));
        // prod Sentry는 error부터 이벤트로 올린다(application-prod.yml의 minimum-event-level).
        // FAILED는 사람이 봐야 하는 사건이라 error로 올리고, 배포 중단 등으로 남는 STOPPED는
        // 다음 trigger가 이어받으므로 warn에 둔다. failure가 null이면 마지막 인자는 무시된다.
        if (jobExecution.getStatus() == BatchStatus.FAILED) {
            log.error(
                    ABNORMAL_TERMINATION_MESSAGE,
                    jobName,
                    jobExecution.getId(),
                    jobExecution.getStatus(),
                    jobExecution.getExitStatus(),
                    stepOutcomes,
                    failure);
            return;
        }
        log.warn(
                ABNORMAL_TERMINATION_MESSAGE,
                jobName,
                jobExecution.getId(),
                jobExecution.getStatus(),
                jobExecution.getExitStatus(),
                stepOutcomes,
                failure);
    }
}
