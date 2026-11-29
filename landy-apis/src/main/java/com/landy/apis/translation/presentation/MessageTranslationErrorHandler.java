package com.landy.apis.translation.presentation;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.translation.application.TranslationRateLimitException;
import com.landy.web.global.exception.ErrorCodeHttpMapper;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = MessageTranslationController.class)
public class MessageTranslationErrorHandler {

    /** 개발 환경에서도 Jackson 파싱 예외에 들어 있는 세입자 메시지를 기록하지 않는다. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail malformedBody() {
        return ErrorCodeHttpMapper.toProblemDetail(
                ErrorCode.REQUEST_BODY_INVALID, ErrorCode.REQUEST_BODY_INVALID.getMessage());
    }

    @ExceptionHandler(TranslationRateLimitException.class)
    public ResponseEntity<ProblemDetail> rateLimited(TranslationRateLimitException exception) {
        ErrorCode code = ErrorCode.TRANSLATION_RATE_LIMITED;
        return ResponseEntity.status(ErrorCodeHttpMapper.statusOf(code))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(exception.getRetryAfterSeconds()))
                .body(ErrorCodeHttpMapper.toProblemDetail(code, code.getMessage()));
    }
}
