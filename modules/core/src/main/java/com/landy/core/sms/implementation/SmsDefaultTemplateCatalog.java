package com.landy.core.sms.implementation;

import java.util.List;

public final class SmsDefaultTemplateCatalog {

    private SmsDefaultTemplateCatalog() {}

    /**
     * 최초 사용자 목록에 복제할 기본 안내 문자 이름과 본문을 제공한다.
     */
    public static List<DefaultSmsTemplate> all() {
        return List.of(
                new DefaultSmsTemplate(
                        "정전 안내", "임차인 여러분, 안녕하세요. 건물 내 정전 작업이 예정되어 안내드립니다. " + "작업 시간 동안 전기 사용이 제한될 수 있어 양해 부탁드립니다."),
                new DefaultSmsTemplate(
                        "단수 안내", "임차인 여러분, 안녕하세요. 건물 내 단수 작업이 예정되어 안내드립니다. " + "작업 시간 동안 수도 사용이 제한될 수 있어 양해 부탁드립니다."),
                new DefaultSmsTemplate(
                        "시설 점검 안내", "임차인 여러분, 안녕하세요. 건물 시설 점검이 예정되어 안내드립니다. " + "점검 중에는 일부 시설 이용이 제한될 수 있습니다."));
    }

    public record DefaultSmsTemplate(String name, String body) {}
}
