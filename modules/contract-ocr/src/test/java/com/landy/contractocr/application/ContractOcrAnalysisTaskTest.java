package com.landy.contractocr.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 저장된 분석 요청이 필수 원본 값을 기본값으로 복원하지 않고 기존 worker JSON 형식을 그대로 유지하는지 확인한다. */
class ContractOcrAnalysisTaskTest {

    private static final String STORED_TASK = "{\"schemaVersion\":\"1\",\"attemptId\":\"analysis-1\","
            + "\"jobId\":\"job-1\",\"documentId\":\"document-1\",\"userId\":7,\"propertyId\":11,"
            + "\"sources\":[{\"sourceId\":\"source-1\",\"sourceIndex\":0,\"objectKey\":\"source/original\","
            + "\"objectVersionId\":\"version-1\",\"checksumSha256\":\"checksum\","
            + "\"contentType\":\"application/pdf\",\"contentLength\":1024}]}";

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void storedTaskKeepsThePreviousSourceFormatAndExplicitZeroIndex() {
        ContractOcrAnalysisTask task = mapper.readValue(STORED_TASK, ContractOcrAnalysisTask.class);

        assertThat(task.sources().getFirst().sourceIndex()).isZero();
        assertThat(task.sources().getFirst().contentLength()).isEqualTo(1024);
        assertThat(mapper.writeValueAsString(task)).isEqualTo(STORED_TASK);
    }

    @ParameterizedTest
    @ValueSource(strings = {"sourceIndex", "contentLength"})
    void missingAndNullSourcePrimitivesAreRejectedBeforeDispatch(String field) {
        ObjectNode task = (ObjectNode) mapper.readTree(STORED_TASK);
        ObjectNode source = (ObjectNode) task.path("sources").get(0);
        source.remove(field);
        String missingPayload = mapper.writeValueAsString(task);

        assertThatThrownBy(() -> mapper.readValue(missingPayload, ContractOcrAnalysisTask.class))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining(field);

        source.putNull(field);
        String nullPayload = mapper.writeValueAsString(task);
        assertThatThrownBy(() -> mapper.readValue(nullPayload, ContractOcrAnalysisTask.class))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining(field);
    }
}
