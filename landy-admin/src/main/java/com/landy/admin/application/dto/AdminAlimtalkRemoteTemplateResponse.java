package com.landy.admin.application.dto;

import java.util.List;
import java.util.Objects;

import com.landy.admin.application.readmodel.AdminAlimtalkRemoteTemplate;
import com.landy.admin.domain.type.AdminAlimtalkType;

/**
 * 공급자에 등록된 승인 템플릿의 현재 내용이다. 요청 시점에 조회하므로 우리가 보관한 본문 사본과 다를 수 있다.
 *
 * <p>{@code storedBodyMatches}가 false면 임대인 미리보기 문구가 실제 발송과 다르다는 뜻이다.
 */
public record AdminAlimtalkRemoteTemplateResponse(
        AdminAlimtalkType type,
        String templateId,
        String name,
        String status,
        String content,
        List<String> variableNames,
        boolean storedBodyMatches,
        String emphasizeType,
        String emphasizeTitle,
        String emphasizeSubtitle,
        boolean storedTitleMatches) {

    public AdminAlimtalkRemoteTemplateResponse(
            AdminAlimtalkType type,
            String templateId,
            String name,
            String status,
            String content,
            List<String> variableNames,
            boolean storedBodyMatches) {
        this(type, templateId, name, status, content, variableNames, storedBodyMatches, null, null, null, true);
    }

    public static AdminAlimtalkRemoteTemplateResponse of(
            AdminAlimtalkType type, AdminAlimtalkRemoteTemplate template, String storedBody) {
        return of(type, template, storedBody, null);
    }

    public static AdminAlimtalkRemoteTemplateResponse of(
            AdminAlimtalkType type, AdminAlimtalkRemoteTemplate template, String storedBody, String storedTitle) {
        return new AdminAlimtalkRemoteTemplateResponse(
                type,
                template.templateId(),
                template.name(),
                template.status(),
                template.content(),
                template.variableNames(),
                template.content().equals(storedBody),
                template.emphasizeType(),
                template.emphasizeTitle(),
                template.emphasizeSubtitle(),
                Objects.equals(normalizeTitle(template.emphasizeTitle()), normalizeTitle(storedTitle)));
    }

    private static String normalizeTitle(String title) {
        return title == null || title.isBlank() ? null : title;
    }
}
