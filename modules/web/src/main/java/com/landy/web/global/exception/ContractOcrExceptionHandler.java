package com.landy.web.global.exception;

import java.time.Duration;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import lombok.extern.slf4j.Slf4j;

import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractAdmissionExceededException;
import com.landy.usecases.rental.contract.application.ContractStorageUnavailableException;

/**
 * 사용자 API 계약서 업로드의 저장소·접수 예외를 ProblemDetail과 Retry-After로 변환한다.
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class ContractOcrExceptionHandler {

    @ExceptionHandler(ContractAdmissionExceededException.class)
    public ResponseEntity<ProblemDetail> handleAdmissionExceeded(ContractAdmissionExceededException exception) {
        ErrorCode errorCode = exception.getErrorCode();
        ProblemDetail problemDetail = ErrorCodeHttpMapper.toProblemDetail(errorCode, errorCode.getMessage());
        return ResponseEntity.status(ErrorCodeHttpMapper.statusOf(errorCode))
                .header(HttpHeaders.RETRY_AFTER, retryAfterSeconds(exception.getRetryAfter()))
                .body(problemDetail);
    }

    @ExceptionHandler(ContractStorageUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleStorageUnavailable(ContractStorageUnavailableException exception) {
        ErrorCode errorCode = ErrorCode.CONTRACT_OCR_STORAGE_UNAVAILABLE;
        Throwable cause = exception.getCause();
        log.error(
                "[ContractOcrStorageUnavailable] S3 request failed: causeType={}",
                cause == null ? "unknown" : cause.getClass().getSimpleName());
        ProblemDetail problemDetail = ErrorCodeHttpMapper.toProblemDetail(errorCode, errorCode.getMessage());
        return ResponseEntity.status(ErrorCodeHttpMapper.statusOf(errorCode))
                .header(HttpHeaders.RETRY_AFTER, retryAfterSeconds(exception.getRetryAfter()))
                .body(problemDetail);
    }

    private static String retryAfterSeconds(Duration retryAfter) {
        long roundedUpSeconds = Math.max(1, Math.ceilDiv(retryAfter.toMillis(), 1_000));
        return Long.toString(roundedUpSeconds);
    }
}
