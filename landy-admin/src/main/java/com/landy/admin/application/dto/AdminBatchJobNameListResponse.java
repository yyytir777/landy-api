package com.landy.admin.application.dto;

import java.util.List;

public record AdminBatchJobNameListResponse(List<String> jobNames) {

    public static AdminBatchJobNameListResponse from(List<String> jobNames) {
        return new AdminBatchJobNameListResponse(List.copyOf(jobNames));
    }
}
