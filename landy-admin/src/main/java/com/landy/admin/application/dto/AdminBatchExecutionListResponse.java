package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminBatchExecutionListResponse(
        List<AdminBatchExecutionSummary> executions, int page, int size, long totalElements) {

    public static AdminBatchExecutionListResponse from(Page<AdminBatchExecutionSummary> result) {
        return new AdminBatchExecutionListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
