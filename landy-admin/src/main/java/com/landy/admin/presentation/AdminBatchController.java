package com.landy.admin.presentation;

import java.time.LocalDate;

import jakarta.validation.Valid;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminBatchService;
import com.landy.admin.application.dto.AdminBatchExecutionDetailResponse;
import com.landy.admin.application.dto.AdminBatchExecutionListResponse;
import com.landy.admin.application.dto.AdminBatchExecutionSearchCriteria;
import com.landy.admin.application.dto.AdminBatchJobNameListResponse;
import com.landy.admin.application.dto.AdminBatchScheduleListResponse;
import com.landy.admin.application.dto.AdminBatchScheduleSummary;
import com.landy.admin.presentation.dto.AdminUpdateBatchScheduleRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/batch")
public class AdminBatchController {

    private final AdminBatchService adminBatchService;

    @GetMapping("/executions")
    public ResponseEntity<AdminBatchExecutionListResponse> getExecutions(
            @RequestParam(required = false) String jobName,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String exitCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDateTo,
            @RequestParam(required = false) Long executionId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startedTo,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminBatchExecutionListResponse batchExecutionListResponse = adminBatchService.getExecutions(
                jobName,
                status,
                exitCode,
                targetDateFrom,
                targetDateTo,
                new AdminBatchExecutionSearchCriteria(executionId, startedFrom, startedTo),
                pageable);
        return ResponseEntity.ok(batchExecutionListResponse);
    }

    @GetMapping("/executions/{executionId}")
    public ResponseEntity<AdminBatchExecutionDetailResponse> getExecution(@PathVariable Long executionId) {
        AdminBatchExecutionDetailResponse batchExecutionDetailResponse = adminBatchService.getExecution(executionId);
        return ResponseEntity.ok(batchExecutionDetailResponse);
    }

    @GetMapping("/jobs")
    public ResponseEntity<AdminBatchJobNameListResponse> getJobNames() {
        AdminBatchJobNameListResponse batchJobNameListResponse = adminBatchService.getJobNames();
        return ResponseEntity.ok(batchJobNameListResponse);
    }

    @GetMapping("/schedules")
    public ResponseEntity<AdminBatchScheduleListResponse> getSchedules() {
        AdminBatchScheduleListResponse batchScheduleListResponse = adminBatchService.getSchedules();
        return ResponseEntity.ok(batchScheduleListResponse);
    }

    @PatchMapping("/schedules/{key}")
    public ResponseEntity<AdminBatchScheduleSummary> updateSchedule(
            @PathVariable String key, @RequestBody @Valid AdminUpdateBatchScheduleRequest request) {
        AdminBatchScheduleSummary batchScheduleSummary = adminBatchService.updateSchedule(key, request.toCommand());
        return ResponseEntity.ok(batchScheduleSummary);
    }
}
