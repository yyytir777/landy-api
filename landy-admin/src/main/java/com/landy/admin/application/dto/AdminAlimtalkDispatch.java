package com.landy.admin.application.dto;

import java.util.Map;

/**
 * 관리자 테스트 발송이 공급자에게 실제로 넘기는 값만 담는다. 정규화한 수신 번호, 채널, 승인 템플릿, 변수 키·값이다.
 *
 * <p>변수 맵은 복사해 고정한다. 미리보기 렌더링과 실제 제출이 같은 맵을 써야 문구가 갈라지지 않는다.
 */
public record AdminAlimtalkDispatch(
        String phone,
        String pfId,
        String templateId,
        Map<String, String> variables,
        String title,
        Map<String, Object> templateOptions) {

    public AdminAlimtalkDispatch {
        variables = Map.copyOf(variables);
        templateOptions = templateOptions == null ? Map.of() : Map.copyOf(templateOptions);
    }

    public AdminAlimtalkDispatch(
            String phone, String pfId, String templateId, Map<String, String> variables, String title) {
        this(phone, pfId, templateId, variables, title, Map.of());
    }

    public AdminAlimtalkDispatch(String phone, String pfId, String templateId, Map<String, String> variables) {
        this(phone, pfId, templateId, variables, null, Map.of());
    }
}
