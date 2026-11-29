package com.landy.admin.application.readmodel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 자격 증명 없이 보관하는 공급자 승인 원본이다. JSON 키는 사용자 경로의 독립 매핑과 같은 저장 계약이다. */
public record AdminAlimtalkProviderSnapshot(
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

    private static final Pattern VARIABLE = Pattern.compile("#\\{[^}]+}");

    public AdminAlimtalkProviderSnapshot {
        buttons = copyActions(buttons);
        quickReplies = copyActions(quickReplies);
        Set<String> names = new LinkedHashSet<>(variableNames == null ? List.of() : variableNames);
        for (String text : new String[] {content, emphasizeTitle, emphasizeSubtitle, extra, ad})
            addVariables(names, text);
        for (Map<String, Object> action : buttons)
            action.values().forEach(value -> addVariables(names, value instanceof String text ? text : null));
        for (Map<String, Object> action : quickReplies)
            action.values().forEach(value -> addVariables(names, value instanceof String text ? text : null));
        variableNames = List.copyOf(names);
    }

    public boolean matches(String configuredPfId, String configuredTemplateId) {
        return schemaVersion == 1
                && Objects.equals(pfId, configuredPfId)
                && Objects.equals(templateId, configuredTemplateId);
    }

    public boolean supported() {
        return pfId != null
                && !pfId.isBlank()
                && templateId != null
                && !templateId.isBlank()
                && ("NONE".equals(emphasizeType) || "TEXT".equals(emphasizeType))
                && Set.of("BA", "EX", "AD", "MI").contains(messageType == null ? "" : messageType)
                && content != null
                && !content.isBlank()
                && (!"NONE".equals(emphasizeType)
                        || ((emphasizeTitle == null || emphasizeTitle.isBlank())
                                && (emphasizeSubtitle == null || emphasizeSubtitle.isBlank())))
                && (!"TEXT".equals(emphasizeType)
                        || (emphasizeTitle != null
                                && !emphasizeTitle.isBlank()
                                && emphasizeSubtitle != null
                                && !emphasizeSubtitle.isBlank()))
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

    public String renderedTitle(Map<String, String> variables) {
        return "TEXT".equals(emphasizeType) ? render(emphasizeTitle, variables) : null;
    }

    public String renderedContent(Map<String, String> variables) {
        return render(content, variables);
    }

    public Map<String, Object> templateOptions(Map<String, String> variables) {
        Map<String, Object> options = new LinkedHashMap<>();
        if (!buttons.isEmpty()) options.put("buttons", renderActions(buttons, variables));
        if (!quickReplies.isEmpty()) options.put("quickReplies", renderActions(quickReplies, variables));
        return Map.copyOf(options);
    }

    private static List<Map<String, Object>> copyActions(List<Map<String, Object>> actions) {
        return actions == null ? List.of() : actions.stream().map(Map::copyOf).toList();
    }

    private static void addVariables(Set<String> variables, String text) {
        if (text == null) return;
        Matcher matcher = VARIABLE.matcher(text);
        while (matcher.find()) variables.add(matcher.group());
    }

    private static String render(String template, Map<String, String> variables) {
        if (template == null) return null;
        Matcher matcher = VARIABLE.matcher(template);
        StringBuilder rendered = new StringBuilder();
        while (matcher.find())
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(variables.get(matcher.group())));
        matcher.appendTail(rendered);
        return rendered.toString();
    }

    private static List<Map<String, Object>> renderActions(
            List<Map<String, Object>> actions, Map<String, String> variables) {
        List<Map<String, Object>> renderedActions = new ArrayList<>();
        for (Map<String, Object> action : actions) {
            Map<String, Object> rendered = new LinkedHashMap<>();
            action.forEach(
                    (key, value) -> rendered.put(key, value instanceof String text ? render(text, variables) : value));
            renderedActions.add(Map.copyOf(rendered));
        }
        return List.copyOf(renderedActions);
    }
}
