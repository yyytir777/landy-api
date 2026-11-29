package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.sql.DataSource;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.landy.admin.application.readmodel.AdminBatchExecutionRow;
import com.landy.admin.application.readmodel.AdminBatchStepExecutionRow;
import com.landy.admin.implementation.AdminPageSort;

/**
 * Batch 메타데이터에서 실행 이력을 조회한다.
 *
 * <p>{@code JobRepository}는 JobInstance 단위 offset 페이징만 제공해 상태 필터나 실행 단위 정렬을 만들 수 없다. 어드민
 * 목록에는 두 가지가 모두 필요해 메타데이터 테이블을 직접 읽는다. 쓰기는 하지 않는다.
 */
@Repository
public class AdminBatchExecutionQueryRepository {

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "executionId",
            "e.job_execution_id",
            "createTime",
            "e.create_time",
            "startTime",
            "e.start_time",
            "endTime",
            "e.end_time");

    private static final String SELECT_EXECUTION = """
            select e.job_execution_id, i.job_name, i.job_instance_id, e.status, e.exit_code, e.exit_message,
                   e.create_time, e.start_time, e.end_time, e.last_updated,
                   (select p.parameter_value from batch_job_execution_params p
                     where p.job_execution_id = e.job_execution_id and p.parameter_name = 'targetDate') as target_date,
                   (select v.parameter_value from batch_job_execution_params v
                     where v.job_execution_id = e.job_execution_id and v.parameter_name = 'jobVersion') as job_version
            from batch_job_execution e
            join batch_job_instance i on i.job_instance_id = e.job_instance_id
            """;

    // targetDate는 파라미터 테이블에 ISO(yyyy-MM-dd) 문자열로 저장돼 사전순 비교가 날짜 비교와 같다.
    // PostgreSQL은 `? is null`만으로 파라미터 타입을 추론하지 못하므로 널 검사에 명시적 캐스트가 필요하다.
    private static final String FILTER_PREDICATE = """
            where (cast(:jobName as varchar) is null or i.job_name = :jobName)
              and (cast(:status as varchar) is null or e.status = :status)
              and (cast(:exitCode as varchar) is null or e.exit_code = :exitCode)
              and (cast(:targetDateFrom as varchar) is null or exists (
                    select 1 from batch_job_execution_params f
                     where f.job_execution_id = e.job_execution_id
                       and f.parameter_name = 'targetDate'
                       and f.parameter_value >= :targetDateFrom))
              and (cast(:targetDateTo as varchar) is null or exists (
                    select 1 from batch_job_execution_params t
                     where t.job_execution_id = e.job_execution_id
                       and t.parameter_name = 'targetDate'
                       and t.parameter_value <= :targetDateTo))
            """;

    private static final String SEARCH_PREDICATE = FILTER_PREDICATE + """
              and (cast(:executionId as bigint) is null or e.job_execution_id = :executionId)
              and (cast(:startedStart as timestamp) is null or e.start_time >= :startedStart)
              and (cast(:startedEnd as timestamp) is null or e.start_time < :startedEnd)
            """;

    private final JdbcClient jdbcClient;

    public AdminBatchExecutionQueryRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    public List<AdminBatchExecutionRow> findPage(
            String jobName,
            String status,
            String exitCode,
            LocalDate targetDateFrom,
            LocalDate targetDateTo,
            int offset,
            int limit) {
        return findPage(jobName, status, exitCode, targetDateFrom, targetDateTo, null, null, null, offset, limit);
    }

    public List<AdminBatchExecutionRow> findPage(
            String jobName,
            String status,
            String exitCode,
            LocalDate targetDateFrom,
            LocalDate targetDateTo,
            Long executionId,
            LocalDateTime startedStart,
            LocalDateTime startedEnd,
            int offset,
            int limit) {
        return findPage(
                jobName,
                status,
                exitCode,
                targetDateFrom,
                targetDateTo,
                executionId,
                startedStart,
                startedEnd,
                offset,
                limit,
                Sort.unsorted());
    }

    public List<AdminBatchExecutionRow> findPage(
            String jobName,
            String status,
            String exitCode,
            LocalDate targetDateFrom,
            LocalDate targetDateTo,
            int offset,
            int limit,
            Sort sort) {
        return findPage(jobName, status, exitCode, targetDateFrom, targetDateTo, null, null, null, offset, limit, sort);
    }

    public List<AdminBatchExecutionRow> findPage(
            String jobName,
            String status,
            String exitCode,
            LocalDate targetDateFrom,
            LocalDate targetDateTo,
            Long executionId,
            LocalDateTime startedStart,
            LocalDateTime startedEnd,
            int offset,
            int limit,
            Sort sort) {
        Pageable sortedPage = AdminPageSort.normalize(
                PageRequest.of(0, limit, sort), Sort.by(Sort.Direction.DESC, "executionId"), SORT_COLUMNS.keySet());
        return jdbcClient
                .sql(SELECT_EXECUTION + SEARCH_PREDICATE + " ORDER BY "
                        + AdminPageSort.orderBy(sortedPage, SORT_COLUMNS) + " LIMIT :limit OFFSET :offset")
                .param("jobName", jobName)
                .param("status", status)
                .param("exitCode", exitCode)
                .param("targetDateFrom", toIsoDate(targetDateFrom))
                .param("targetDateTo", toIsoDate(targetDateTo))
                .param("executionId", executionId)
                .param("startedStart", startedStart)
                .param("startedEnd", startedEnd)
                .param("limit", sortedPage.getPageSize())
                .param("offset", offset)
                .query(AdminBatchExecutionRow.class)
                .list();
    }

    public long count(
            String jobName, String status, String exitCode, LocalDate targetDateFrom, LocalDate targetDateTo) {
        return count(jobName, status, exitCode, targetDateFrom, targetDateTo, null, null, null);
    }

    public long count(
            String jobName,
            String status,
            String exitCode,
            LocalDate targetDateFrom,
            LocalDate targetDateTo,
            Long executionId,
            LocalDateTime startedStart,
            LocalDateTime startedEnd) {
        return jdbcClient
                .sql("""
                        select count(*) from batch_job_execution e
                        join batch_job_instance i on i.job_instance_id = e.job_instance_id
                        """ + SEARCH_PREDICATE)
                .param("jobName", jobName)
                .param("status", status)
                .param("exitCode", exitCode)
                .param("targetDateFrom", toIsoDate(targetDateFrom))
                .param("targetDateTo", toIsoDate(targetDateTo))
                .param("executionId", executionId)
                .param("startedStart", startedStart)
                .param("startedEnd", startedEnd)
                .query(Long.class)
                .single();
    }

    public Optional<AdminBatchExecutionRow> findById(long executionId) {
        return jdbcClient
                .sql(SELECT_EXECUTION + " where e.job_execution_id = :executionId")
                .param("executionId", executionId)
                .query(AdminBatchExecutionRow.class)
                .optional();
    }

    public List<AdminBatchStepExecutionRow> findSteps(long executionId) {
        return jdbcClient
                .sql("""
                        select step_execution_id, step_name, status, exit_code, exit_message,
                               read_count, write_count, commit_count, rollback_count, start_time, end_time
                        from batch_step_execution
                        where job_execution_id = :executionId
                        order by step_execution_id asc
                        """)
                .param("executionId", executionId)
                .query(AdminBatchStepExecutionRow.class)
                .list();
    }

    private static String toIsoDate(LocalDate date) {
        return date == null ? null : date.toString();
    }
}
