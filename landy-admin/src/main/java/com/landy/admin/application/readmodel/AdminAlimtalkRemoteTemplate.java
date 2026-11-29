package com.landy.admin.application.readmodel;

import java.util.List;
import java.util.Map;

/** 공급자가 가진 원본이다. 운영자 조회·동기화·테스트 발송만 이 값을 요청 시점에 가져온다. */
public record AdminAlimtalkRemoteTemplate(
        String templateId,
        String name,
        String content,
        List<String> variableNames,
        String status,
        String emphasizeType,
        String emphasizeTitle,
        String emphasizeSubtitle,
        String pfId,
        String messageType,
        String extra,
        String ad,
        List<Map<String, Object>> buttons,
        List<Map<String, Object>> quickReplies,
        String providerUpdatedAt) {

    public AdminAlimtalkRemoteTemplate {
        buttons =
                buttons == null ? List.of() : buttons.stream().map(Map::copyOf).toList();
        quickReplies = quickReplies == null
                ? List.of()
                : quickReplies.stream().map(Map::copyOf).toList();
        variableNames = new AdminAlimtalkProviderSnapshot(
                        1,
                        pfId,
                        templateId,
                        status,
                        messageType,
                        emphasizeType,
                        content,
                        emphasizeTitle,
                        emphasizeSubtitle,
                        extra,
                        ad,
                        buttons,
                        quickReplies,
                        variableNames,
                        providerUpdatedAt)
                .variableNames();
    }

    public AdminAlimtalkRemoteTemplate(
            String templateId, String name, String content, List<String> variableNames, String status) {
        this(
                templateId,
                name,
                content,
                variableNames,
                status,
                "NONE",
                null,
                null,
                null,
                "BA",
                null,
                null,
                List.of(),
                List.of(),
                null);
    }

    public AdminAlimtalkRemoteTemplate(
            String templateId,
            String name,
            String content,
            List<String> variableNames,
            String status,
            String emphasizeType,
            String emphasizeTitle,
            String emphasizeSubtitle) {
        this(
                templateId,
                name,
                content,
                variableNames,
                status,
                emphasizeType,
                emphasizeTitle,
                emphasizeSubtitle,
                null,
                "BA",
                null,
                null,
                List.of(),
                List.of(),
                null);
    }

    public AdminAlimtalkProviderSnapshot snapshot() {
        return new AdminAlimtalkProviderSnapshot(
                1,
                pfId,
                templateId,
                status,
                messageType,
                emphasizeType,
                content,
                emphasizeTitle,
                emphasizeSubtitle,
                extra,
                ad,
                buttons,
                quickReplies,
                variableNames,
                providerUpdatedAt);
    }
}
