package com.landy.contractocr.infra.serialization;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * @deprecated 과거 보관 JSON과 등록 영수증의 어휘를 해석하는 저장 호환 경계다. 보관 자료와 영수증 수명이 끝날 때까지 유지한다.
 */
@Deprecated(forRemoval = false)
public final class ContractOcrLegacyBillingJson {

    private ContractOcrLegacyBillingJson() {}

    /** 원본 파일을 변경하지 않고 복호화한 JSON의 옛 청구 주기만 정규화한다. */
    public static byte[] canonicalDraft(ObjectMapper objectMapper, byte[] bytes) {
        JsonNode value = objectMapper
                .readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(bytes);
        replaceBillingCycle(value, "YEARLY", "ONE_TIME");
        return objectMapper.writeValueAsBytes(value);
    }

    /** 옛 영수증과 같은 요청이 같은 해시가 되도록 해시 전용 JSON 어휘를 고정한다. */
    public static String stableHashJson(ObjectMapper objectMapper, Object payload) {
        JsonNode value = objectMapper.valueToTree(payload);
        replaceBillingCycle(value, "ONE_TIME", "YEARLY");
        return objectMapper.writeValueAsString(value);
    }

    /** 지정한 청구 주기 토큰만 바꾸며 다른 필드와 배열 순서는 그대로 보존한다. */
    private static void replaceBillingCycle(JsonNode value, String from, String to) {
        if (value instanceof ObjectNode object
                && object.has("rentBillingCycle")
                && from.equals(object.path("rentBillingCycle").asString())) {
            object.put("rentBillingCycle", to);
        }
        if (value != null && value.isContainer()) {
            for (JsonNode child : value) {
                replaceBillingCycle(child, from, to);
            }
        }
    }
}
