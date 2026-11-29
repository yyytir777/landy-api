package com.landy.contractocr.global.exception;

import java.time.Duration;

import lombok.Getter;

/**
 * 접수 포화나 저장소 장애처럼 잠시 뒤 같은 요청을 다시 보내면 성공할 수 있는 실패다. 응답은 오류 코드의 상태와 기본 메시지에
 * {@code Retry-After}를 붙인다.
 *
 * <p>업무 거절({@link ContractOcrException})과 다른 타입 계층에 둔다. 자동 등록처럼 업무 거절만 잡아 운영 알림을 보내고
 * 종결하는 경로가 이 실패를 거절로 분류하면 재시도 없이 문서가 검수 대기에 남기 때문이다. 메시지는 응답 detail로 쓰지 않는다.
 */
@Getter
public class ContractOcrRetryableException extends RuntimeException {

    private final ContractOcrErrorCode errorCode;
    private final Duration retryAfter;

    /** 접수 포화처럼 원인이 없는 실패다. 메시지는 로그 검색용 코드 이름이다. */
    public ContractOcrRetryableException(ContractOcrErrorCode errorCode, Duration retryAfter) {
        this(errorCode, errorCode.name(), retryAfter, null);
    }

    /** 외부 연동 실패를 감싸는 하위 예외가 로그·outbox 기록용 메시지와 원인을 정한다. */
    protected ContractOcrRetryableException(
            ContractOcrErrorCode errorCode, String message, Duration retryAfter, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        this.retryAfter = retryAfter;
    }
}
