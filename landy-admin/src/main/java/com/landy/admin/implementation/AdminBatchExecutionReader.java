package com.landy.admin.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import com.landy.admin.application.dto.AdminBatchExecutionDetailResponse;
import com.landy.admin.application.dto.AdminBatchExecutionSearchCriteria;
import com.landy.admin.application.dto.AdminBatchExecutionSummary;
import com.landy.admin.application.dto.AdminBatchStepExecutionSummary;
import com.landy.admin.application.readmodel.AdminBatchExecutionRow;
import com.landy.admin.domain.type.AdminBatchScheduleKey;
import com.landy.admin.domain.type.AdminBatchStepKind;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminBatchExecutionQueryRepository;

/** Batch 이력·등록 작업을 읽고 실행 상태와 장기 실행 경고를 제공한다. 실행기가 없는 관리자 프로세스도 DB 이력을 조회할 수 있다. */
@Component
public class AdminBatchExecutionReader {

    private static final Sort EXECUTION_SORT = Sort.by(Sort.Direction.DESC, "executionId");
    private static final Set<String> SORT_FIELDS = Set.of("executionId", "createTime", "startTime", "endTime");
    private static final List<String> RUNNING_STATUSES = List.of("STARTING", "STARTED");

    private final AdminBatchExecutionQueryRepository executionRepository;
    private final Clock clock;
    private final Duration runningWarningAge;

    public AdminBatchExecutionReader(
            AdminBatchExecutionQueryRepository executionRepository,
            @Qualifier(AdminClockConfig.ADMIN_CLOCK) Clock clock,
            @Value("${batch.operations.running-warning-age:10m}") Duration runningWarningAge) {
        this.executionRepository = executionRepository;
        this.clock = clock;
        this.runningWarningAge = runningWarningAge;
    }

    /** 실행 이력을 최대 100건씩 읽고 현재 시각 기준 장기 실행 경고를 덧붙인다. */
    public Page<AdminBatchExecutionSummary> readPage(
            String jobName,
            String status,
            String exitCode,
            LocalDate targetDateFrom,
            LocalDate targetDateTo,
            Pageable pageable) {
        Pageable sortedPage = AdminPageSort.normalize(pageable, EXECUTION_SORT, SORT_FIELDS);
        int size = sortedPage.getPageSize();
        int page = sortedPage.getPageNumber();
        List<AdminBatchExecutionSummary> executions = executionRepository
                .findPage(
                        jobName,
                        status,
                        exitCode,
                        targetDateFrom,
                        targetDateTo,
                        page * size,
                        size,
                        sortedPage.getSort())
                .stream()
                .map(this::toSummary)
                .toList();
        long total = executionRepository.count(jobName, status, exitCode, targetDateFrom, targetDateTo);
        return new PageImpl<>(executions, sortedPage, total);
    }

    /** 지정 실행의 요약과 관리자 Step 처리 형태 목록을 결합한다. 현재 정의에 없는 과거 Step은 UNKNOWN으로 표시한다. */
    public AdminBatchExecutionDetailResponse readDetail(long executionId) {
        AdminBatchExecutionRow execution = require(executionId);
        AdminBatchExecutionSummary summary = toSummary(execution);
        List<AdminBatchStepExecutionSummary> steps = executionRepository.findSteps(executionId).stream()
                .map(row -> AdminBatchStepExecutionSummary.of(row, AdminBatchStepKind.of(row.stepName())))
                .toList();
        return AdminBatchExecutionDetailResponse.of(summary, steps);
    }

    /** 한 번도 실행되지 않은 Job도 관리자 예약 정의에서 필터에 포함한다. 실행기 빈과 DB 이력은 조회하지 않는다. */
    public List<String> registeredJobNames() {
        return Arrays.stream(AdminBatchScheduleKey.values())
                .map(AdminBatchScheduleKey::getJobName)
                .distinct()
                .sorted()
                .toList();
    }

    /** 운영자가 지정한 실행 ID를 확보하며 이력이 없으면 배치 실행 없음 오류로 처리한다. */
    private AdminBatchExecutionRow require(long executionId) {
        return executionRepository
                .findById(executionId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.BATCH_EXECUTION_NOT_FOUND));
    }

    /** 저장된 실행 이력에 장기 실행 여부를 계산해 요약으로 제공한다. */
    private AdminBatchExecutionSummary toSummary(AdminBatchExecutionRow execution) {
        boolean running = RUNNING_STATUSES.contains(execution.status());
        boolean stale = running && isStale(execution);
        return AdminBatchExecutionSummary.of(execution, stale);
    }

    /** Batch가 JVM 기본 시간대로 기록하므로 같은 시간대에서 비교한다. */
    private boolean isStale(AdminBatchExecutionRow execution) {
        LocalDateTime reference = execution.lastUpdated() != null ? execution.lastUpdated() : execution.createTime();
        if (reference == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneId.systemDefault()));
        return Duration.between(reference, now).compareTo(runningWarningAge) >= 0;
    }

    public Page<AdminBatchExecutionSummary> readPage(
            String jobName,
            String status,
            String exitCode,
            LocalDate targetDateFrom,
            LocalDate targetDateTo,
            AdminBatchExecutionSearchCriteria search,
            Pageable pageable) {
        AdminSearchDates.validate(search.startedFrom(), search.startedTo());
        LocalDateTime startedStart = AdminSearchDates.start(search.startedFrom());
        LocalDateTime startedEnd = AdminSearchDates.endExclusive(search.startedTo());
        Pageable sortedPage = AdminPageSort.normalize(pageable, EXECUTION_SORT, SORT_FIELDS);
        int size = sortedPage.getPageSize();
        int page = sortedPage.getPageNumber();
        List<AdminBatchExecutionSummary> executions = executionRepository
                .findPage(
                        jobName,
                        status,
                        exitCode,
                        targetDateFrom,
                        targetDateTo,
                        search.executionId(),
                        startedStart,
                        startedEnd,
                        page * size,
                        size,
                        sortedPage.getSort())
                .stream()
                .map(this::toSummary)
                .toList();
        long total = executionRepository.count(
                jobName,
                status,
                exitCode,
                targetDateFrom,
                targetDateTo,
                search.executionId(),
                startedStart,
                startedEnd);
        return new PageImpl<>(executions, sortedPage, total);
    }
}
