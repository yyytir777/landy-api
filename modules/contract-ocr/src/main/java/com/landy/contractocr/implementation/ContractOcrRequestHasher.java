package com.landy.contractocr.implementation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.infra.serialization.ContractOcrLegacyBillingJson;

/**
 * 멱등 키와 요청 payload를 비교할 SHA-256 해시로 바꾼다.
 *
 * <p>사용자 앱 요청과 같은 영수증 행을 비교하므로 형식을 사용자 경로(core)와 같게 둔다: UTF-8 바이트의 SHA-256을 소문자
 * 16진수로 쓰고, payload는 Boot 매퍼가 직렬화한 JSON 문자열을 해시한다. 키가 없으면 빈 문자열을 해시한다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrRequestHasher {

    private final ObjectMapper objectMapper;

    /** 멱등 키 원문을 저장하지 않도록 해시로 바꾸며 누락 키는 빈 문자열과 같은 값으로 취급한다. */
    public String hashIdempotencyKey(String idempotencyKey) {
        return sha256(idempotencyKey == null ? "" : idempotencyKey);
    }

    /** 직렬화한 요청 내용으로 비교 해시를 만들어 같은 키의 다른 요청을 구별한다. */
    public String hashPayload(Object payload) {
        try {
            String serializedPayload = ContractOcrLegacyBillingJson.stableHashJson(objectMapper, payload);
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
