package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import com.landy.core.rental.contract.application.dto.ContractArtifactPromotionTask;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;

/** 보존 작업 payload가 이전 버전이 저장·해석하던 JSON과 같아 롤링 배포·롤백 중에도 서로 읽히는지 확인한다. */
class ContractArtifactPromotionTaskTest {

    private static final UUID DOCUMENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final ContractArtifactReference DRAFT = new ContractArtifactReference("k", "v", "c");

    // 운영 ObjectMapper와 같이 null 필드를 생략한다(spring.jackson.default-property-inclusion=non_null).
    private final JsonMapper mapper = JsonMapper.builder()
            .changeDefaultPropertyInclusion(
                    ignored -> JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL))
            .build();

    @Test
    @DisplayName("draft 보존 payload는 이전 버전과 같은 필드·순서로 기록한다")
    void draftPayloadKeepsThePreviousFormat() {
        String payload =
                mapper.writeValueAsString(new ContractArtifactPromotionTask(DOCUMENT_ID, DRAFT, 0, List.of(DRAFT)));

        assertThat(payload)
                .isEqualTo("{\"documentId\":\"" + DOCUMENT_ID + "\","
                        + "\"draft\":{\"key\":\"k\",\"versionId\":\"v\",\"checksumSha256\":\"c\"},"
                        + "\"warningCount\":0,\"completeAnalysis\":false,"
                        + "\"references\":[{\"key\":\"k\",\"versionId\":\"v\",\"checksumSha256\":\"c\"}]}");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("이전 버전의 원본 보존 payload는 draft가 없거나 null이어도 그대로 읽는다")
    void previousSourcePayloadIsReadable(boolean explicitNullDraft) {
        String previous = "{\"documentId\":\"" + DOCUMENT_ID + "\",\"warningCount\":0,\"completeAnalysis\":false,"
                + "\"references\":[{\"key\":\"k\",\"versionId\":\"v\",\"checksumSha256\":\"c\"}]}";
        String payload =
                explicitNullDraft ? previous.replace("\"warningCount\"", "\"draft\":null,\"warningCount\"") : previous;

        ContractArtifactPromotionTask task = mapper.readValue(payload, ContractArtifactPromotionTask.class);

        assertThat(task).isEqualTo(new ContractArtifactPromotionTask(DOCUMENT_ID, null, 0, List.of(DRAFT)));
        assertThat(mapper.writeValueAsString(task)).isEqualTo(previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\"warningCount\":null,"})
    @DisplayName("원본 보존 payload의 warningCount가 누락되거나 null이면 0으로 복원하지 않는다")
    void missingOrNullWarningCountIsRejected(String warningCount) {
        String payload = "{\"documentId\":\"" + DOCUMENT_ID + "\"," + warningCount + "\"completeAnalysis\":false,"
                + "\"references\":[{\"key\":\"k\",\"versionId\":\"v\",\"checksumSha256\":\"c\"}]}";

        assertThatThrownBy(() -> mapper.readValue(payload, ContractArtifactPromotionTask.class))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining("warningCount");
    }
}
