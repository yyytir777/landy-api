package com.landy.core.rental.alimtalk.application.send;

import java.util.Map;

/**
 * 공급자에게 실제로 넘기는 값만 담는다.
 *
 * <p>게이트웨이는 귀속월·금액 같은 청구 맥락을 알 필요가 없다. 실제 발송과 어드민 테스트 발송이 같은 제출 경로를 쓰게
 * 하려면 그 맥락이 계약에 끼어 있으면 안 된다.
 */
public record AlimtalkDispatch(
        String phone,
        String pfId,
        String templateId,
        Map<String, String> variables,
        String title,
        Map<String, Object> templateOptions) {

    public AlimtalkDispatch {
        variables = Map.copyOf(variables);
        templateOptions = AlimtalkTemplateOptions.copyOf(templateOptions);
    }

    public AlimtalkDispatch(String phone, String pfId, String templateId, Map<String, String> variables, String title) {
        this(phone, pfId, templateId, variables, title, Map.of());
    }

    public AlimtalkDispatch(String phone, String pfId, String templateId, Map<String, String> variables) {
        this(phone, pfId, templateId, variables, null, Map.of());
    }
}
