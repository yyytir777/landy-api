package com.landy.admin.application;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminBatchExecutionDetailResponse;
import com.landy.admin.application.dto.AdminBatchExecutionListResponse;
import com.landy.admin.application.dto.AdminBatchExecutionSearchCriteria;
import com.landy.admin.application.dto.AdminBatchExecutionSummary;
import com.landy.admin.application.dto.AdminBatchJobNameListResponse;
import com.landy.admin.application.dto.AdminBatchScheduleListResponse;
import com.landy.admin.application.dto.AdminBatchScheduleSummary;
import com.landy.admin.application.dto.AdminUpdateBatchScheduleCommand;
import com.landy.admin.implementation.AdminBatchExecutionReader;
import com.landy.admin.implementation.AdminBatchScheduleManager;

/** 어드민 Batch 이력 조회·예약 변경을 각 업무 단계로 조립한다. */
@Service
@RequiredArgsConstructor
public class AdminBatchService {

    private final AdminBatchExecutionReader adminBatchExecutionReader;
    private final AdminBatchScheduleManager adminBatchScheduleManager;

    /** 운영 필터에 맞는 배치 이력과 장기 실행 경고를 페이지 응답으로 제공한다. */
    public AdminBatchExecutionListResponse getExecutions(
            String jobName,
            String status,
            String exitCode,
            LocalDate targetDateFrom,
            LocalDate targetDateTo,
            Pageable pageable) {
        Page<AdminBatchExecutionSummary> executions =
                adminBatchExecutionReader.readPage(jobName, status, exitCode, targetDateFrom, targetDateTo, pageable);
        return AdminBatchExecutionListResponse.from(executions);
    }

    /** 실패 원인을 추적할 수 있도록 실행 요약과 하위 Step 처리 이력을 함께 제공한다. */
    public AdminBatchExecutionDetailResponse getExecution(long executionId) {
        return adminBatchExecutionReader.readDetail(executionId);
    }

    /** 아직 실행 이력이 없는 작업도 운영자가 선택할 수 있도록 등록된 Job 이름을 제공한다. */
    public AdminBatchJobNameListResponse getJobNames() {
        List<String> jobNames = adminBatchExecutionReader.registeredJobNames();
        return AdminBatchJobNameListResponse.from(jobNames);
    }

    /** 운영자가 예약을 점검할 수 있도록 저장된 실행 설정과 다음 실행 시각을 함께 제공한다. */
    @Transactional(readOnly = true)
    public AdminBatchScheduleListResponse getSchedules() {
        List<AdminBatchScheduleSummary> schedules = adminBatchScheduleManager.readSchedules();
        return AdminBatchScheduleListResponse.from(schedules);
    }

    /** 예약 변경을 커밋한다. 배치 프로세스는 이후 DB 동기화에서 새 설정을 반영한다. */
    @Transactional
    public AdminBatchScheduleSummary updateSchedule(String key, AdminUpdateBatchScheduleCommand command) {
        return adminBatchScheduleManager.change(key, command);
    }

    public AdminBatchExecutionListResponse getExecutions(
            String jobName,
            String status,
            String exitCode,
            LocalDate targetDateFrom,
            LocalDate targetDateTo,
            AdminBatchExecutionSearchCriteria search,
            Pageable pageable) {
        if (search.isEmpty()) return getExecutions(jobName, status, exitCode, targetDateFrom, targetDateTo, pageable);
        Page<AdminBatchExecutionSummary> executions = adminBatchExecutionReader.readPage(
                jobName, status, exitCode, targetDateFrom, targetDateTo, search, pageable);
        return AdminBatchExecutionListResponse.from(executions);
    }
}
