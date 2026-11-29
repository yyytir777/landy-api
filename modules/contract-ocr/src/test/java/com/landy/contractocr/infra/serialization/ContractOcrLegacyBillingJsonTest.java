package com.landy.contractocr.infra.serialization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import com.landy.contractocr.implementation.ContractOcrRequestHasher;

class ContractOcrLegacyBillingJsonTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Test
    void oldDraftIsDecodedWithoutRewritingTheStoredBytes() {
        byte[] original = "{\"values\":{\"rentBillingCycle\":\"YEARLY\",\"name\":\"YEARLY\"},\"warnings\":[]}"
                .getBytes(StandardCharsets.UTF_8);
        byte[] canonical = ContractOcrLegacyBillingJson.canonicalDraft(objectMapper, original);
        assertThat(new String(canonical, StandardCharsets.UTF_8))
                .contains("\"rentBillingCycle\":\"ONE_TIME\"")
                .contains("\"name\":\"YEARLY\"");
        assertThat(new String(original, StandardCharsets.UTF_8)).contains("\"rentBillingCycle\":\"YEARLY\"");
    }

    @Test
    void legacyDecoderDoesNotHideTrailingJsonTokensFromTheStrictArtifactReader() {
        byte[] invalid = "{\"values\":{\"rentBillingCycle\":\"YEARLY\"}} {}".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> ContractOcrLegacyBillingJson.canonicalDraft(objectMapper, invalid))
                .isInstanceOf(tools.jackson.core.JacksonException.class);
    }

    @Test
    void canonicalAndLegacyRequestsKeepTheSameReceiptHashButOtherChangesDoNot() {
        ContractOcrRequestHasher hasher = new ContractOcrRequestHasher(objectMapper);
        Map<String, Object> canonicalValues = new LinkedHashMap<>();
        canonicalValues.put("name", "ONE_TIME");
        canonicalValues.put("rentBillingCycle", "ONE_TIME");
        canonicalValues.put("rentPrice", 8000000L);
        Map<String, Object> legacyValues = new LinkedHashMap<>(canonicalValues);
        legacyValues.put("rentBillingCycle", "YEARLY");
        Map<String, Object> changedValues = new LinkedHashMap<>(canonicalValues);
        changedValues.put("rentPrice", 8000001L);
        assertThat(hasher.hashPayload(Map.of("values", canonicalValues)))
                .isEqualTo(hasher.hashPayload(Map.of("values", legacyValues)))
                .isNotEqualTo(hasher.hashPayload(Map.of("values", changedValues)));
        assertThat(ContractOcrLegacyBillingJson.stableHashJson(objectMapper, Map.of("values", canonicalValues)))
                .contains("\"name\":\"ONE_TIME\"");
    }
}
