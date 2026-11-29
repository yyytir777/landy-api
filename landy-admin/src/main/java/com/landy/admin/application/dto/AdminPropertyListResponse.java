package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminPropertyListResponse(List<AdminPropertySummary> properties, int page, int size, long totalElements) {

    public static AdminPropertyListResponse from(Page<AdminPropertySummary> result) {
        return new AdminPropertyListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
