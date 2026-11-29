package com.landy.admin.domain.vo;

import java.util.regex.Pattern;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** 관리자 계약 연락처. 사용자 경로와 같은 형식을 쓰되 관리자 모듈이 규칙과 오류를 소유한다. */
public record AdminTenantContactPhone(String value) {

    public static final String REGEX = "^(?:010-[0-9]{4}|(?:02|0(?:3[1-3]|4[1-4]|5[1-5]|6[1-4]))-[0-9]{3,4})-[0-9]{4}$";
    private static final Pattern VALID_PHONE = Pattern.compile(REGEX);

    public AdminTenantContactPhone {
        if (!isValid(value)) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        }
    }

    public static boolean isValid(String value) {
        return value != null && VALID_PHONE.matcher(value).matches();
    }
}
