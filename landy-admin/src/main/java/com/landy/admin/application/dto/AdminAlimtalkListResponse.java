package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminAlimtalkListResponse(List<AdminAlimtalkSummary> alimtalks, int page, int size, long totalElements) {

    public static AdminAlimtalkListResponse from(Page<AdminAlimtalkSummary> result) {
        return new AdminAlimtalkListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
