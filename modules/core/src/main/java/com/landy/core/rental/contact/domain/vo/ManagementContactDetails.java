package com.landy.core.rental.contact.domain.vo;

import java.util.regex.Pattern;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 개인 관리 연락처의 정규화된 텍스트와 전화번호다. SMS 수신 가능 여부를 뜻하지 않는다. */
public record ManagementContactDetails(String name, String phone, String serviceLabel, String memo) {

    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9]{3,15}$");

    public ManagementContactDetails {
        name = requiredText(name, 100);
        phone = normalizePhone(phone);
        serviceLabel = optionalText(serviceLabel, 40);
        memo = optionalText(memo, 1000);
    }

    public static ManagementContactDetails of(String name, String phone, String serviceLabel, String memo) {
        return new ManagementContactDetails(name, phone, serviceLabel, memo);
    }

    private static String requiredText(String value, int maxLength) {
        String normalized = optionalText(value, maxLength);
        if (normalized == null) throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        return normalized;
    }

    private static String optionalText(String value, int maxLength) {
        if (value == null) return null;
        String normalized = value.strip();
        if (normalized.isEmpty()) return null;
        if (normalized.codePointCount(0, normalized.length()) > maxLength || normalized.indexOf('\0') >= 0) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
        return normalized;
    }

    private static String normalizePhone(String value) {
        if (value == null) throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        String normalized = value.replaceAll("[\\s()\\-]", "");
        if (!PHONE.matcher(normalized).matches()) throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        return normalized;
    }
}
