package com.landy.admin.global.exception;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.landy.admin.global.config.AdminStandalone;

/**
 * 관리자 단독 실행에서 관리자 handler 밖의 예외를 사용자 API와 같은 ProblemDetail로 바꾼다.
 *
 * <p>handler를 찾지 못한 404·405처럼 handler 타입이 없는 예외에는 범위를 지정한 {@link AdminExceptionHandler}가 적용되지 않는다.
 * 통합 실행에서는 사용자 API의 공용 처리기가 같은 바이트로 처리하므로 이 처리기는 단독 실행에서만 등록하고, 범위 없이 가장 뒤에
 * 정렬한다.
 */
@Order(Ordered.LOWEST_PRECEDENCE)
@RestControllerAdvice
@ConditionalOnProperty(name = AdminStandalone.PROPERTY, havingValue = "true")
public class AdminFallbackExceptionHandler extends AdminRequestExceptionHandling {

    public AdminFallbackExceptionHandler(
            @Value("${landy.logging.include-rejected-values:false}") boolean includeRejectedValues) {
        super(includeRejectedValues);
    }
}
