package com.landy.core.rental.contract.infra.serialization;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * @deprecated 과거 계약서 JSON과 멱등 해시의 YEARLY 어휘를 해석하는 저장 형식 경계다.
 * 보관 자료와 해시 규약을 별도 이관하기 전까지 유지한다.
 */
@Deprecated(forRemoval = false)
public final class LegacyContractBillingFormat {

    private LegacyContractBillingFormat() {}

    public static JsonNode readCanonical(JsonNode value) {
        return translate(value, "YEARLY", "ONE_TIME");
    }

    public static JsonNode hashRepresentation(JsonNode value) {
        return translate(value, "ONE_TIME", "YEARLY");
    }

    private static JsonNode translate(JsonNode value, String from, String to) {
        if (value instanceof ObjectNode object) {
            JsonNode cycle = object.get("rentBillingCycle");
            if (cycle != null && cycle.isString() && from.equals(cycle.asString())) {
                object.put("rentBillingCycle", to);
            }
        }
        if (value != null && value.isContainer()) {
            for (JsonNode child : value) {
                translate(child, from, to);
            }
        }
        return value;
    }
}
