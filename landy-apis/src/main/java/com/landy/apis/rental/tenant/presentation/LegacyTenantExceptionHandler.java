package com.landy.apis.rental.tenant.presentation;

import java.net.URI;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.web.global.exception.GlobalExceptionHandler;

/** @deprecated 기존 tenants 경로의 시작일 불변 오류 어휘만 유지한다. */
@Deprecated(forRemoval = true)
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = TenantController.class)
public class LegacyTenantExceptionHandler {

    private final GlobalExceptionHandler globalExceptionHandler;

    public LegacyTenantExceptionHandler(GlobalExceptionHandler globalExceptionHandler) {
        this.globalExceptionHandler = globalExceptionHandler;
    }

    /** 업무 불변식은 공유하고 구 앱이 구분하던 problem type과 메시지를 보존한다. */
    @ExceptionHandler(BusinessException.class)
    public ProblemDetail handleBusinessException(BusinessException exception) {
        ProblemDetail problem = globalExceptionHandler.handleBusinessException(exception);
        if (exception.getErrorCode() == ErrorCode.TENANT_ONE_TIME_START_DATE_IMMUTABLE) {
            problem.setType(URI.create("/problems/tenant-yearly-start-date-immutable"));
            problem.setDetail("연 단위 청구 계약의 시작일은 수정할 수 없습니다.");
        }
        return problem;
    }
}
