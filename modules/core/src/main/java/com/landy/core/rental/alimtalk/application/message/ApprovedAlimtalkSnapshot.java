package com.landy.core.rental.alimtalk.application.message;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.util.StringUtils;

import com.landy.core.rental.alimtalk.application.send.AlimtalkTemplateOptions;

/** 관리자와 공유하는 schemaVersion 1 저장 형식이다. 사용자 경로는 승인 사본만 읽는다. */
public record ApprovedAlimtalkSnapshot(
        int schemaVersion,
        String pfId,
        String templateId,
        String status,
        String messageType,
        String emphasizeType,
        String content,
        String emphasizeTitle,
        String emphasizeSubtitle,
        String extra,
        String ad,
        List<Map<String, Object>> buttons,
        List<Map<String, Object>> quickReplies,
        List<String> variableNames,
        String providerUpdatedAt) {

    public ApprovedAlimtalkSnapshot {
        buttons = copyActions(buttons);
        quickReplies = copyActions(quickReplies);
        variableNames = variableNames == null ? List.of() : List.copyOf(variableNames);
    }

    private static List<Map<String, Object>> copyActions(List<Map<String, Object>> actions) {
        return actions == null
                ? List.of()
                : actions.stream().map(AlimtalkTemplateOptions::copyOf).toList();
    }

    public boolean isSendableFor(String configuredPfId, String configuredTemplateId) {
        return schemaVersion == 1
                && StringUtils.hasText(pfId)
                && StringUtils.hasText(templateId)
                && Objects.equals(pfId, configuredPfId)
                && Objects.equals(templateId, configuredTemplateId)
                && "APPROVED".equals(status)
                && messageType != null
                && Set.of("BA", "EX", "AD", "MI").contains(messageType)
                && StringUtils.hasText(content)
                && ("NONE".equals(emphasizeType)
                                && !StringUtils.hasText(emphasizeTitle)
                                && !StringUtils.hasText(emphasizeSubtitle)
                        || "TEXT".equals(emphasizeType)
                                && StringUtils.hasText(emphasizeTitle)
                                && StringUtils.hasText(emphasizeSubtitle))
                && variableNames.stream().allMatch(name -> name.matches("#\\{[^}]+}"))
                && validActions(buttons, "buttonName", "buttonType")
                && validActions(quickReplies, "name", "linkType");
    }

    private static boolean validActions(List<Map<String, Object>> actions, String nameKey, String typeKey) {
        return actions.stream()
                .allMatch(action -> action.get(nameKey) instanceof String name
                        && !name.isBlank()
                        && action.get(typeKey) instanceof String type
                        && !type.isBlank());
    }

    public Map<String, Object> templateOptions() {
        Map<String, Object> options = new LinkedHashMap<>();
        if (!buttons.isEmpty()) options.put("buttons", buttons);
        if (!quickReplies.isEmpty()) options.put("quickReplies", quickReplies);
        return AlimtalkTemplateOptions.copyOf(options);
    }

    public AlimtalkTemplateView toView() {
        return new AlimtalkTemplateView(
                pfId, templateId, content, "TEXT".equals(emphasizeType) ? emphasizeTitle : null, this);
    }
}
