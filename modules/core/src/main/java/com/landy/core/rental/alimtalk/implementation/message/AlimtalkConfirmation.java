package com.landy.core.rental.alimtalk.implementation.message;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.landy.core.rental.alimtalk.application.message.AlimtalkInvoiceInstallment;
import com.landy.core.rental.alimtalk.application.message.AlimtalkMessage;

/** 미리보기의 확정 값이 제출 직전에도 같은지 비교한다. 인증 토큰이나 발송 권한을 대신하지 않는다. */
public final class AlimtalkConfirmation {

    private AlimtalkConfirmation() {}

    /** 수신자·템플릿·본문·실제 변수와 회차별 금액을 길이 구분된 정규 표현으로 해시한다. 개인정보를 저장하지 않는다. */
    public static String token(AlimtalkMessage message) {
        StringBuilder canonical = new StringBuilder();
        append(canonical, "whole-outstanding-v1");
        append(canonical, message.type());
        append(canonical, message.tenantId());
        append(canonical, message.billingMonth());
        append(canonical, message.amount());
        append(canonical, message.daysOverdue());
        append(canonical, message.phone());
        append(canonical, message.pfId());
        append(canonical, message.templateId());
        append(canonical, message.body());
        append(canonical, message.variables().size());
        for (Map.Entry<String, String> variable : new TreeMap<>(message.variables()).entrySet()) {
            append(canonical, variable.getKey());
            append(canonical, variable.getValue());
        }
        append(canonical, message.coveredInstallments().size());
        for (AlimtalkInvoiceInstallment installment : message.coveredInstallments()) {
            append(canonical, installment.billingMonth());
            append(canonical, installment.dueDate());
            append(canonical, installment.chargeAmount());
            append(canonical, installment.paidAmount());
            append(canonical, installment.remainingAmount());
        }
        // 제목·승인 메타데이터가 없는 기존 메시지 형식의 토큰 표현을 유지한다.
        if (message.title() != null) {
            append(canonical, "title-v1");
            append(canonical, message.title());
        }
        if (message.presentation() != null || !message.templateOptions().isEmpty()) {
            append(canonical, "approved-metadata-v1");
            if (message.presentation() != null) {
                append(canonical, message.presentation().messageType());
                append(canonical, message.presentation().emphasizeType());
                append(canonical, message.presentation().subtitle());
                append(canonical, message.presentation().extra());
                append(canonical, message.presentation().ad());
            }
            appendJson(canonical, message.templateOptions());
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", exception);
        }
    }

    /** 구분 문자가 본문에 포함돼도 서로 다른 입력이 같은 정규 문자열이 되지 않게 길이를 먼저 기록한다. */
    private static void append(StringBuilder canonical, Object value) {
        String text = value == null ? "" : value.toString();
        canonical.append(text.length()).append(':').append(text);
    }

    private static void appendJson(StringBuilder canonical, Object value) {
        if (value instanceof Map<?, ?> fields) {
            append(canonical, "object");
            append(canonical, fields.size());
            Map<String, Object> sorted = new TreeMap<>();
            fields.forEach((key, item) -> sorted.put((String) key, item));
            sorted.forEach((key, item) -> {
                append(canonical, key);
                appendJson(canonical, item);
            });
        } else if (value instanceof List<?> values) {
            append(canonical, "array");
            append(canonical, values.size());
            values.forEach(item -> appendJson(canonical, item));
        } else {
            append(canonical, value == null ? "null" : value.getClass().getSimpleName());
            append(canonical, value);
        }
    }
}
