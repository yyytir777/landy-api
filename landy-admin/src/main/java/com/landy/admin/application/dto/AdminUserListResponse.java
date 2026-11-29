package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminUserListResponse(List<AdminUserSummary> users, int page, int size, long totalElements) {

    public static AdminUserListResponse from(Page<AdminUserSummary> result) {
        return new AdminUserListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
