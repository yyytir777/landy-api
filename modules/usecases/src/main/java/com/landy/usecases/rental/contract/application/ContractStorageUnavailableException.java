package com.landy.usecases.rental.contract.application;

import java.time.Duration;

import lombok.Getter;

/**
 * S3 등 외부 저장소가 일시적으로 실패했을 때 retry-after를 포함해 전달하는 예외다.
 */
@Getter
public class ContractStorageUnavailableException extends RuntimeException {

    private final Duration retryAfter;

    public ContractStorageUnavailableException(Duration retryAfter, Throwable cause) {
        super("계약서 저장소를 일시적으로 사용할 수 없습니다.", cause);
        this.retryAfter = retryAfter;
    }
}
