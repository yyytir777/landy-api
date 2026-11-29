package com.landy.core.rental.alimtalk;

import java.time.LocalDateTime;

import com.landy.core.rental.alimtalk.domain.entity.AlimtalkTemplate;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkTemplateRepository;

/** 승인 동기화를 마친 명시적 테스트 스냅샷을 H2에 준비한다. 실제 기존 body를 이관하는 경로가 아니다. */
public final class AlimtalkTemplateFixture {

    public static final String DUE_BODY = "#{세대정보}, 오늘은 #{청구항목} 납부일입니다. 납부하실 금액은 #{납부액}원입니다.";
    public static final String OVERDUE_BODY = "#{세대정보}, #{청구항목} #{납부액}원이 미납 상태입니다. (#{경과일}일 경과)";

    private AlimtalkTemplateFixture() {}

    /** 두 종류를 모두 발송 가능한 상태로 만든다. */
    public static void seedSendable(AlimtalkTemplateRepository repository) {
        repository.deleteAll();
        repository.save(AlimtalkTemplate.of(
                AlimtalkType.DUE,
                "pf-test",
                "due-template",
                DUE_BODY,
                true,
                approvedBasicSnapshot("due-template", DUE_BODY),
                LocalDateTime.of(2026, 9, 1, 0, 0)));
        repository.save(AlimtalkTemplate.of(
                AlimtalkType.OVERDUE,
                "pf-test",
                "overdue-template",
                OVERDUE_BODY,
                true,
                approvedBasicSnapshot("overdue-template", OVERDUE_BODY),
                LocalDateTime.of(2026, 9, 1, 0, 0)));
    }

    public static String approvedBasicSnapshot(String templateId, String content) {
        return """
                {"schemaVersion":1,"pfId":"pf-test","templateId":%s,"status":"APPROVED",
                 "messageType":"BA","emphasizeType":"NONE","content":%s,
                 "emphasizeTitle":null,"emphasizeSubtitle":null,"extra":null,"ad":null,
                 "buttons":[],"quickReplies":[],"variableNames":[],"providerUpdatedAt":null}
                """.formatted(jsonString(templateId), jsonString(content));
    }

    public static String approvedTextSnapshot(String templateId, String content, String title, String subtitle) {
        return approvedBasicSnapshot(templateId, content)
                .replace("\"emphasizeType\":\"NONE\"", "\"emphasizeType\":\"TEXT\"")
                .replace("\"emphasizeTitle\":null", "\"emphasizeTitle\":" + jsonString(title))
                .replace("\"emphasizeSubtitle\":null", "\"emphasizeSubtitle\":" + jsonString(subtitle));
    }

    private static String jsonString(String value) {
        return "\""
                + value.replace("\\", "\\\\")
                        .replace("\"", "\\\"")
                        .replace("\n", "\\n")
                        .replace("\r", "\\r")
                        .replace("\t", "\\t")
                + "\"";
    }
}
