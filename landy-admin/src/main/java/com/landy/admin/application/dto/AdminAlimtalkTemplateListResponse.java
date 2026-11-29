package com.landy.admin.application.dto;

import java.util.List;

public record AdminAlimtalkTemplateListResponse(List<AdminAlimtalkTemplateSummary> templates) {

    public static AdminAlimtalkTemplateListResponse from(List<AdminAlimtalkTemplateSummary> templates) {
        return new AdminAlimtalkTemplateListResponse(List.copyOf(templates));
    }
}
