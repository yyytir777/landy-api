package com.landy.core.rental.alimtalk.application.message;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import com.landy.core.rental.alimtalk.application.send.AlimtalkDispatch;
import com.landy.core.rental.alimtalk.application.send.AlimtalkTemplateOptions;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;

/**
 * 발송 직전에 확정된 알림톡 한 건이다.
 *
 * <p>미리보기·미납 즉시 발송·납부일 배치가 모두 같은 팩토리에서 이 값을 받는다. {@code body}는 승인 템플릿 사본을
 * {@code variables}로 치환한 결과이며 공급자에게 보내지 않는다. 실제 문구는 카카오가 승인 템플릿으로 렌더링한다.
 */
public record AlimtalkMessage(
        AlimtalkType type,
        Long tenantId,
        YearMonth billingMonth,
        long amount,
        Integer daysOverdue,
        /** 하이픈을 제거한 수신 번호다. */
        String phone,
        String pfId,
        String templateId,
        Map<String, String> variables,
        String body,
        List<AlimtalkInvoiceInstallment> coveredInstallments,
        /** 동일한 공급자 변수로 치환한 강조 제목이며 기본형은 null이다. */
        String title,
        Map<String, Object> templateOptions,
        AlimtalkTemplatePresentation presentation) {

    public AlimtalkMessage {
        variables = Map.copyOf(variables);
        coveredInstallments = List.copyOf(coveredInstallments);
        templateOptions = AlimtalkTemplateOptions.copyOf(templateOptions);
    }

    public AlimtalkMessage(
            AlimtalkType type,
            Long tenantId,
            YearMonth billingMonth,
            long amount,
            Integer daysOverdue,
            String phone,
            String pfId,
            String templateId,
            Map<String, String> variables,
            String body,
            List<AlimtalkInvoiceInstallment> coveredInstallments,
            String title) {
        this(
                type,
                tenantId,
                billingMonth,
                amount,
                daysOverdue,
                phone,
                pfId,
                templateId,
                variables,
                body,
                coveredInstallments,
                title,
                Map.of(),
                null);
    }

    public AlimtalkMessage(
            AlimtalkType type,
            Long tenantId,
            YearMonth billingMonth,
            long amount,
            Integer daysOverdue,
            String phone,
            String pfId,
            String templateId,
            Map<String, String> variables,
            String body,
            List<AlimtalkInvoiceInstallment> coveredInstallments) {
        this(
                type,
                tenantId,
                billingMonth,
                amount,
                daysOverdue,
                phone,
                pfId,
                templateId,
                variables,
                body,
                coveredInstallments,
                null);
    }

    /** 납부일 안내와 기존 호출자는 전체 미납 회차 목록 없이 같은 발송 값을 구성한다. */
    public AlimtalkMessage(
            AlimtalkType type,
            Long tenantId,
            YearMonth billingMonth,
            long amount,
            Integer daysOverdue,
            String phone,
            String pfId,
            String templateId,
            Map<String, String> variables,
            String body) {
        this(
                type,
                tenantId,
                billingMonth,
                amount,
                daysOverdue,
                phone,
                pfId,
                templateId,
                variables,
                body,
                List.of(),
                null);
    }

    /** 기존 앱의 한 본문 문자열에도 승인된 강조·부가 문구와 액션 이름·목적지를 보여 준다. */
    public String previewBody() {
        String shown = title == null || title.isBlank() || body.contains(title) ? body : title + "\n" + body;
        if (presentation != null) {
            if (hasText(presentation.subtitle())) {
                shown = presentation.subtitle() + "\n\n" + shown;
            }
            shown = appendSection(shown, presentation.extra());
            shown = appendSection(shown, presentation.ad());
        }
        shown = appendActions(shown, "buttons", "buttonName", "버튼");
        return appendActions(shown, "quickReplies", "name", "바로연결");
    }

    private static String appendSection(String shown, String section) {
        return hasText(section) ? shown + "\n\n" + section : shown;
    }

    private String appendActions(String shown, String key, String nameKey, String label) {
        if (!(templateOptions.get(key) instanceof List<?> actions)) return shown;
        StringBuilder result = new StringBuilder(shown);
        for (Object action : actions) {
            if (!(action instanceof Map<?, ?> fields) || !(fields.get(nameKey) instanceof String name)) continue;
            result.append("\n\n").append(label).append(": ").append(name);
            List<String> destinations = List.of("linkMo", "linkPc", "linkAnd", "linkIos").stream()
                    .map(fields::get)
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .filter(AlimtalkMessage::hasText)
                    .distinct()
                    .toList();
            if (!destinations.isEmpty()) result.append(" → ").append(String.join(" / ", destinations));
        }
        return result.toString();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /** 게이트웨이가 필요로 하는 값만 추린다. */
    public AlimtalkDispatch toDispatch() {
        return new AlimtalkDispatch(phone, pfId, templateId, variables, title, templateOptions);
    }
}
