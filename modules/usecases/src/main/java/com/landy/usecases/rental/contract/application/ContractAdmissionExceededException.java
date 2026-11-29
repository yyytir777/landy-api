package com.landy.usecases.rental.contract.application;

import java.time.Duration;

import lombok.Getter;

import com.landy.usecases.global.exception.ErrorCode;

/**
 * 계약서 분석 접수나 업로드 검증이 일시적으로 포화됐을 때 retry-after와 함께 전달하는 예외다.
 */
@Getter
public class ContractAdmissionExceededException extends RuntimeException {

    private final ErrorCode errorCode;
    private final Duration retryAfter;

    public ContractAdmissionExceededException(Duration retryAfter) {
        this(ErrorCode.CONTRACT_OCR_ACTIVE_JOB_LIMIT_EXCEEDED, retryAfter);
    }

    public ContractAdmissionExceededException(ErrorCode errorCode, Duration retryAfter) {
        super(errorCode.name());
        this.errorCode = errorCode;
        this.retryAfter = retryAfter;
    }
}
