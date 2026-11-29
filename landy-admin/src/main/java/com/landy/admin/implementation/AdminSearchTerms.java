package com.landy.admin.implementation;

import java.util.Locale;

/** 관리자 검색어를 SQL의 패턴 문법이 아닌 사용자가 입력한 문자로 해석한다. */
public final class AdminSearchTerms {

    private AdminSearchTerms() {}

    /** 공백 입력은 검색하지 않으며 !, %, _는 LIKE ESCAPE '!'로 문자 그대로 비교한다. */
    public static String textPattern(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.trim().toLowerCase(Locale.ROOT);
        return "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    /** 전화번호 모양인 입력의 구분자를 제거한다. 일반 이름·이메일 검색에서 숫자 일부를 전화번호로 오인하지 않는다. */
    public static String phonePattern(String value) {
        if (value == null || !value.trim().matches("[+0-9\\s()\\-]+")) return null;
        String digits = value.replaceAll("[^0-9]", "");
        return digits.isEmpty() ? null : "%" + digits + "%";
    }

    /** 숫자 검색어는 부분 ID가 아닌 양의 정수 ID로도 비교한다. Long 범위 밖 입력은 문자 검색만 한다. */
    public static Long exactId(String value) {
        if (value == null || !value.trim().matches("[0-9]+")) return null;
        try {
            long id = Long.parseLong(value.trim());
            return id > 0 ? id : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
