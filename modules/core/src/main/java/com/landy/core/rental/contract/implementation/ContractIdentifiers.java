package com.landy.core.rental.contract.implementation;

import java.util.UUID;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 계약서 진입점의 UUID 문자열을 해석하고 기존 잘못된 식별자 오류 계약을 유지한다. */
public final class ContractIdentifiers {

    private ContractIdentifiers() {}

    /** 공개 UUID 문자열을 업무 식별자로 해석하며 형식 오류는 공통 요청 오류로 유지한다. */
    public static UUID parse(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        }
    }
}
