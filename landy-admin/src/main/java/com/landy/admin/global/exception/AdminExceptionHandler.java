package com.landy.admin.global.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractOcrRetryableException;

/**
 * landy-admin이 제공하는 관리자 API와 계약서 OCR 내부 경로의 모든 예외를 사용자 API와 같은 ProblemDetail로 바꾼다.
 *
 * <p>관리자 전용 오류와 계약서 OCR 오류에 더해 요청 형식 오류·DB 일시 충돌·처리되지 않은 예외({@link AdminRequestExceptionHandling})도
 * 여기서 처리한다. 관리자 handler의 예외가 다른 실행 모듈의 처리기에 기대지 않도록 모든 advice보다 먼저 정렬하고 catch-all을 둔다.
 * Spring은 같은 advice 안에서 가장 가까운 예외 타입의 메서드를 고르므로 catch-all이 구체 예외를 가로채지 않는다.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = {"com.landy.admin.presentation", "com.landy.admin.contractocr.presentation"})
public class AdminExceptionHandler extends AdminRequestExceptionHandling {

    private static final Logger log = LoggerFactory.getLogger(AdminExceptionHandler.class);

    public AdminExceptionHandler(
            @Value("${landy.logging.include-rejected-values:false}") boolean includeRejectedValues) {
        super(includeRejectedValues);
    }

    @ExceptionHandler(AdminException.class)
    public ProblemDetail handleAdminException(AdminException e) {
        AdminErrorCode errorCode = e.getErrorCode();
        logFailure(errorCode, AdminErrorCodeHttpMapper.statusOf(errorCode), e);
        return AdminErrorCodeHttpMapper.toProblemDetail(errorCode, e.getMessage());
    }

    @ExceptionHandler(ContractOcrException.class)
    public ProblemDetail handleContractOcrException(ContractOcrException e) {
        ContractOcrErrorCode errorCode = e.getErrorCode();
        logFailure(errorCode, AdminErrorCodeHttpMapper.statusOf(errorCode), e);
        return AdminErrorCodeHttpMapper.toProblemDetail(errorCode, e.getMessage());
    }

    /**
     * web의 {@code ContractOcrExceptionHandler}가 접수 포화·저장소 장애를 변환하던 것과 같은 응답을 만든다. detail은 예외
     * 메시지가 아니라 오류 코드의 기본 메시지다. 접수 포화는 접수 판정에서 이미 기록하므로 남기지 않고, 저장소 장애만 원인 타입을
     * 스택 없이 error로 남긴다.
     */
    @ExceptionHandler(ContractOcrRetryableException.class)
    public ResponseEntity<ProblemDetail> handleContractOcrRetryableException(ContractOcrRetryableException e) {
        ContractOcrErrorCode errorCode = e.getErrorCode();
        if (errorCode == ContractOcrErrorCode.CONTRACT_OCR_STORAGE_UNAVAILABLE) {
            Throwable cause = e.getCause();
            log.error(
                    "[ContractOcrStorageUnavailable] S3 request failed: causeType={}",
                    cause == null ? "unknown" : cause.getClass().getSimpleName());
        }
        ProblemDetail problemDetail = AdminErrorCodeHttpMapper.toProblemDetail(errorCode, errorCode.getMessage());
        return ResponseEntity.status(AdminErrorCodeHttpMapper.statusOf(errorCode))
                .header(HttpHeaders.RETRY_AFTER, AdminProblemDetails.retryAfterSeconds(e.getRetryAfter()))
                .body(problemDetail);
    }

    /**
     * 공용 처리기와 같은 레벨 정책·문구를 쓴다. 클라이언트가 고칠 4xx는 info, 서버·외부 연동 실패인 5xx만 error로 남겨
     * SentryAppender가 전송한다. 로그 검색이 끊기지 않도록 기존 태그를 그대로 유지한다.
     */
    private static void logFailure(Enum<?> errorCode, HttpStatus status, RuntimeException e) {
        if (status.is5xxServerError()) {
            log.error("[BusinessException] : code={}, message={}", errorCode, e.getMessage(), e);
            return;
        }
        log.info("[BusinessException] : code={}, message={}", errorCode, e.getMessage());
    }
}
