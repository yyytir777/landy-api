package com.landy.core.notification.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class PushContentTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Test
    void readsPayloadStoredBeforeImageUrlWasRemovedForRetryAndRollingDeploy() {
        String legacyPayload = """
                {"title":"새 알림이 2건 있어요","body":"납부일 1건 · 미납 1건을 확인해 주세요.",\
                "data":{"aggregated":"true"},"imageUrl":null}""";

        PushContent content = objectMapper.readValue(legacyPayload, PushContent.class);

        assertThat(content.title()).isEqualTo("새 알림이 2건 있어요");
        assertThat(content.body()).isEqualTo("납부일 1건 · 미납 1건을 확인해 주세요.");
        assertThat(content.data()).containsExactly(Map.entry("aggregated", "true"));
    }

    @Test
    void storesOnlyFieldsTheUserPathSends() {
        PushContent content = PushContent.builder()
                .title("제목")
                .body("본문")
                .data(Map.of("type", "DUE"))
                .build();

        String payload = objectMapper.writeValueAsString(content);

        assertThat(payload).doesNotContain("imageUrl");
        assertThat(objectMapper.readValue(payload, PushContent.class)).isEqualTo(content);
    }
}
