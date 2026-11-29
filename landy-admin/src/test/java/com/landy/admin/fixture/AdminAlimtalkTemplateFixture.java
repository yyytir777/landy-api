package com.landy.admin.fixture;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.application.readmodel.AdminAlimtalkProviderSnapshot;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkType;

/** 관리자는 알림톡 템플릿 행을 만들지 않으므로 생성 API가 없다. 단위 테스트용 행만 반사로 채운다. */
public final class AdminAlimtalkTemplateFixture {

    private AdminAlimtalkTemplateFixture() {}

    public static void snapshot(AdminAlimtalkTemplate template, AdminAlimtalkProviderSnapshot snapshot) {
        String encoded = JsonMapper.builder().build().writeValueAsString(snapshot);
        ReflectionTestUtils.setField(template, "providerSnapshot", encoded);
        ReflectionTestUtils.setField(template, "syncedAt", LocalDateTime.of(2026, 9, 1, 9, 0));
    }

    public static String snapshotJson(String pfId, String templateId, String body) {
        return JsonMapper.builder()
                .build()
                .writeValueAsString(new AdminAlimtalkProviderSnapshot(
                        1,
                        pfId,
                        templateId,
                        "APPROVED",
                        "BA",
                        "NONE",
                        body,
                        null,
                        null,
                        null,
                        null,
                        List.of(),
                        List.of(),
                        List.of(),
                        null));
    }

    public static AdminAlimtalkTemplate template(
            AdminAlimtalkType type, String pfId, String templateId, String body, boolean enabled) {
        AdminAlimtalkTemplate template = BeanUtils.instantiateClass(AdminAlimtalkTemplate.class);
        ReflectionTestUtils.setField(template, "type", type);
        ReflectionTestUtils.setField(template, "pfId", pfId);
        ReflectionTestUtils.setField(template, "templateId", templateId);
        ReflectionTestUtils.setField(template, "body", body);
        ReflectionTestUtils.setField(template, "enabled", enabled);
        snapshot(
                template,
                new AdminAlimtalkProviderSnapshot(
                        1,
                        pfId,
                        templateId,
                        "APPROVED",
                        "BA",
                        "NONE",
                        body,
                        null,
                        null,
                        null,
                        null,
                        List.of(),
                        List.of(),
                        List.of(),
                        null));
        return template;
    }
}
