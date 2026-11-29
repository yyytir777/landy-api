package com.landy.contractocr.global.exception;

import lombok.Getter;

/** 선택 OCR 전용 업무 실패다. 응답 변환은 landy-admin의 관리자 예외 처리기가 담당한다. */
@Getter
public class ContractOcrException extends RuntimeException {

    private final ContractOcrErrorCode errorCode;

    private ContractOcrException(ContractOcrErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public static ContractOcrException of(ContractOcrErrorCode errorCode) {
        return new ContractOcrException(errorCode);
    }
}
