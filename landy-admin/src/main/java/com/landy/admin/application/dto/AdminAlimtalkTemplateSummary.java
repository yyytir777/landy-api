package com.landy.admin.application.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.landy.admin.application.readmodel.AdminAlimtalkProviderSnapshot;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkType;

/** 운영자 설정과 공급자에서 동기화한 읽기 전용 승인 원본이다. body는 content의 호환 projection이다. */
public record AdminAlimtalkTemplateSummary(
        AdminAlimtalkType type,
        String pfId,
        String templateId,
        String body,
        Boolean enabled,
        boolean sendable,
        LocalDateTime updatedAt,
        String form,
        String content,
        String title,
        String subtitle,
        String extra,
        String ad,
        List<String> variableNames,
        String status,
        LocalDateTime syncedAt,
        String messageType,
        List<Map<String, Object>> buttons,
        List<Map<String, Object>> quickReplies,
        boolean syncRequired) {

    public AdminAlimtalkTemplateSummary(
            AdminAlimtalkType type,
            String pfId,
            String templateId,
            String body,
            Boolean enabled,
            boolean sendable,
            LocalDateTime updatedAt) {
        this(
                type,
                pfId,
                templateId,
                body,
                enabled,
                sendable,
                updatedAt,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                null,
                null,
                List.of(),
                List.of(),
                true);
    }

    public static AdminAlimtalkTemplateSummary from(
            AdminAlimtalkTemplate template, AdminAlimtalkProviderSnapshot snapshot) {
        return new AdminAlimtalkTemplateSummary(
                template.getType(),
                template.getPfId(),
                template.getTemplateId(),
                snapshot == null ? "" : snapshot.content(),
                template.getEnabled(),
                Boolean.TRUE.equals(template.getEnabled()) && snapshot != null && "APPROVED".equals(snapshot.status()),
                template.getUpdatedAt(),
                snapshot == null ? null : snapshot.emphasizeType(),
                snapshot == null ? null : snapshot.content(),
                snapshot == null ? null : snapshot.emphasizeTitle(),
                snapshot == null ? null : snapshot.emphasizeSubtitle(),
                snapshot == null ? null : snapshot.extra(),
                snapshot == null ? null : snapshot.ad(),
                snapshot == null ? List.of() : snapshot.variableNames(),
                snapshot == null ? null : snapshot.status(),
                template.getSyncedAt(),
                snapshot == null ? null : snapshot.messageType(),
                snapshot == null ? List.of() : snapshot.buttons(),
                snapshot == null ? List.of() : snapshot.quickReplies(),
                snapshot == null);
    }
}
