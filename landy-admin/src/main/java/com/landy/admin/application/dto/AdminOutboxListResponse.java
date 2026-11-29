package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminOutboxListResponse(List<AdminOutboxSummary> outboxes, int page, int size, long totalElements) {

    public static AdminOutboxListResponse from(Page<AdminOutboxSummary> result) {
        return new AdminOutboxListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
