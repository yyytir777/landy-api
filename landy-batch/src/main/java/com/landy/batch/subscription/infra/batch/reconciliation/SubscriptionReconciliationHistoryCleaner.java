package com.landy.batch.subscription.infra.batch.reconciliation;

import static com.landy.batch.subscription.infra.batch.reconciliation.SubscriptionReconciliationJobConfig.SUBSCRIPTION_RECONCILIATION_JOB_NAME;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

import javax.sql.DataSource;

import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/** 자주 실행하는 구독 Job의 30일 지난 종료 이력만 작은 묶음으로 제거한다. 업무 복구 상태는 별도 DB queue에 남는다. */
@Slf4j
@Component
public class SubscriptionReconciliationHistoryCleaner {

    private final JdbcClient jdbcClient;
    private final JobRepository jobRepository;

    public SubscriptionReconciliationHistoryCleaner(DataSource dataSource, JobRepository jobRepository) {
        this.jdbcClient = JdbcClient.create(dataSource);
        this.jobRepository = jobRepository;
    }

    public void clean(Instant now) {
        LocalDateTime cutoff = LocalDateTime.ofInstant(now.minus(30, ChronoUnit.DAYS), ZoneId.systemDefault());
        // 같은 Job 시작 advisory lock 안에서만 호출한다. 진행 중 실행과 최근 갱신된 실행은 항상 남긴다.
        try {
            jdbcClient
                    .sql("""
                            select instance.job_instance_id
                            from batch_job_instance instance
                            where instance.job_name = :jobName
                              and exists (
                                select 1 from batch_job_execution execution
                                where execution.job_instance_id = instance.job_instance_id
                              )
                              and not exists (
                                select 1 from batch_job_execution execution
                                where execution.job_instance_id = instance.job_instance_id
                                  and (execution.status not in ('COMPLETED', 'FAILED', 'STOPPED', 'ABANDONED')
                                    or execution.create_time >= :cutoff
                                    or execution.last_updated >= :cutoff)
                              )
                            order by instance.job_instance_id
                            limit 20
                            """)
                    .param("jobName", SUBSCRIPTION_RECONCILIATION_JOB_NAME)
                    .param("cutoff", cutoff)
                    .query(Long.class)
                    .list()
                    .forEach(this::delete);
        } catch (RuntimeException failure) {
            // 정리 실패가 현재 혜택 복구를 차단하지 않는다. 다음 trigger에서 같은 종료 이력을 다시 지운다.
            log.warn(
                    "구독 동기화 Batch의 오래된 실행 이력을 정리하지 못했습니다: type={}",
                    failure.getClass().getSimpleName());
        }
    }

    /**
     * 저장소가 읽어 version을 채운 instance로 지운다. 직접 만든 {@code JobInstance}는 version이 없어 JDBC 삭제의 낙관적 잠금
     * 조건에 걸리고, 그 트랜잭션은 먼저 지운 execution까지 되돌린다. 한 instance의 실패가 묶음의 나머지를 막지 않게 격리한다.
     */
    private void delete(Long instanceId) {
        try {
            JobInstance instance = jobRepository.getJobInstance(instanceId);
            if (instance != null) jobRepository.deleteJobInstance(instance);
        } catch (RuntimeException failure) {
            log.warn(
                    "구독 동기화 Batch 실행 이력을 지우지 못했습니다: instanceId={}, type={}",
                    instanceId,
                    failure.getClass().getSimpleName());
        }
    }
}
