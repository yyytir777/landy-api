package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminReleasePolicyListResponse(
        List<AdminReleasePolicySummary> releasePolicies, int page, int size, long totalElements) {

    public static AdminReleasePolicyListResponse from(Page<AdminReleasePolicySummary> result) {
        return new AdminReleasePolicyListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
