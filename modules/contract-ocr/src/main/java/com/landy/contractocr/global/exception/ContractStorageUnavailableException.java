package com.landy.contractocr.global.exception;

import java.time.Duration;

/**
 * S3 등 계약서 저장소가 일시적으로 실패했을 때 retry-after와 함께 전달하는 예외다.
 *
 * <p>storage·action outbox가 실패한 예외의 단순 클래스 이름과 메시지를 {@code last_error_code}와 로그에 남기므로, 사용자
 * 경로(core)의 같은 실패와 클래스 이름·메시지를 똑같이 둔다. 바꾸면 운영 조회·경보의 저장값이 갈라진다.
 */
public class ContractStorageUnavailableException extends ContractOcrRetryableException {

    public ContractStorageUnavailableException(Duration retryAfter, Throwable cause) {
        super(ContractOcrErrorCode.CONTRACT_OCR_STORAGE_UNAVAILABLE, "계약서 저장소를 일시적으로 사용할 수 없습니다.", retryAfter, cause);
    }
}
