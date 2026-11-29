package com.landy.core.rental.contract.implementation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.core.rental.contract.infra.serialization.LegacyContractBillingFormat;

/**
 * idempotency key와 요청 payload를 안정적으로 비교하기 위해 SHA-256 hash로 변환한다.
 */
@Component
@RequiredArgsConstructor
public class ContractRequestHasher {

    private final ObjectMapper objectMapper;

    /** 멱등 키 원문을 저장하지 않도록 해시로 변환하며 누락 키는 빈 문자열과 같은 값으로 취급한다. */
    public String hashIdempotencyKey(String idempotencyKey) {
        return sha256(idempotencyKey == null ? "" : idempotencyKey);
    }

    /** 직렬화한 요청 내용으로 비교 해시를 만들어 동일 키의 다른 요청을 구별한다. */
    public String hashPayload(Object payload) {
        try {
            tools.jackson.databind.JsonNode tree = objectMapper.valueToTree(payload);
            tools.jackson.databind.JsonNode compatible = LegacyContractBillingFormat.hashRepresentation(tree);
            String serializedPayload = objectMapper.writeValueAsString(compatible);
            return sha256(serializedPayload);
        } catch (JacksonException exception) {
            throw new IllegalStateException("계약서 요청 payload를 직렬화할 수 없습니다.", exception);
        }
    }

    /** 문자열의 UTF-8 바이트를 SHA-256의 소문자 16진수로 표현해 영수증 비교 형식을 고정한다. */
    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                builder.append(String.format("%02x", b));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", exception);
        }
    }
}
