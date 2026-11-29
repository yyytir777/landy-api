package com.landy.core.rental.tenant.domain.vo;

import java.util.regex.Pattern;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 임차인 계약의 연락처다. 010 휴대전화와 국내 지역번호와 3·4자리 국번, 4자리 가입자번호를 하이픈 형식으로 보관한다.
 * 가입 전화 인증이나 메시지 발송 자격을 뜻하지 않는다. 기존 행의 조회를 막지 않도록 쓰기에서만 검증한다.
 */
public record TenantContactPhone(String value) {

    public static final String REGEX = "^(?:010-[0-9]{4}|(?:02|0(?:3[1-3]|4[1-4]|5[1-5]|6[1-4]))-[0-9]{3,4})-[0-9]{4}$";
    private static final Pattern VALID_PHONE = Pattern.compile(REGEX);

    public TenantContactPhone {
        if (!isValid(value)) {
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        }
    }

    public static boolean isValid(String value) {
        return value != null && VALID_PHONE.matcher(value).matches();
    }
}
