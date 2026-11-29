package com.landy.batch.global.infra.batch.persistence;

import java.time.LocalDateTime;

import javax.sql.DataSource;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 배포 게이트({@code batchactivity})가 보는 Batch 실행 상태를 메타데이터에서 읽는다. */
@Repository
public class BatchExecutionStatusRepository {

    private final JdbcClient jdbcClient;

    public BatchExecutionStatusRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    /**
     * 지금 돌고 있는 execution이 하나라도 있는지다. 인스턴스가 여럿이어도 메타데이터는 하나라 클러스터 전체를 본다.
     *
     * <p>{@code threshold}보다 오래 갱신이 없는 실행은 제외한다. JVM이 강제 종료돼 {@code STARTED}로 박힌 행은
     * 아무도 돌리고 있지 않은데 영원히 남기 때문이다. 어드민이 stale로 판정하는 기준과 같은 값을 쓴다.
     *
     * <p>Step이 오래 도는 동안에는 Job 행이 갱신되지 않으므로 Step의 최종 갱신 시각도 함께 본다. PostgreSQL
     * {@code greatest}는 NULL을 무시하므로 Step이 아직 없는 실행은 생성 시각으로 판정된다.
     */
    public boolean hasActiveExecutionSince(LocalDateTime threshold) {
        Boolean activeExecutionExists = jdbcClient
                .sql("""
                        select exists (
                            select 1
                            from batch_job_execution e
                            where e.status in ('STARTING', 'STARTED', 'STOPPING')
                              and greatest(
                                    e.create_time,
                                    e.last_updated,
                                    (select max(s.last_updated)
                                       from batch_step_execution s
                                      where s.job_execution_id = e.job_execution_id)
                                  ) >= :threshold
                        )
                        """)
                .param("threshold", threshold)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(activeExecutionExists);
    }
}
