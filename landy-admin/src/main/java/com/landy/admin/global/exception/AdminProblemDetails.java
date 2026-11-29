package com.landy.admin.global.exception;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * 관리자·계약서 OCR 오류를 사용자 API와 같은 RFC 9457 응답 형식으로 만든다.
 *
 * <p>problem type·title·detail 규칙과 {@code Retry-After} 초 계산은 web의 공용 오류 변환과 글자까지 같아야 한다. 같은 이름의
 * 오류가 사용자 API와 관리자 API에서 같은 응답으로 보여야 하기 때문이다. 공용 변환과의 일치는 web 오류 fixture와 대조하는
 * 테스트가 지킨다.
 */
public final class AdminProblemDetails {

    private static final String PROBLEM_BASE_URI = "/problems/";

    private AdminProblemDetails() {}

    /** 상수 이름을 소문자·하이픈으로 바꿔 problem type을 만든다. */
    public static URI problemTypeOf(Enum<?> errorCode) {
        return URI.create(
                PROBLEM_BASE_URI + errorCode.name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    /** title은 HTTP 표준 문구, detail은 호출자가 선택한 오류 메시지를 유지한다. */
    public static ProblemDetail toProblemDetail(HttpStatus status, Enum<?> errorCode, String detail) {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(status, detail);
        problemDetail.setType(problemTypeOf(errorCode));
        return problemDetail;
    }

    /** 1초 미만도 즉시 재시도하지 않도록 초 단위로 올림하고 최소 1초를 보장한다. */
    public static String retryAfterSeconds(Duration retryAfter) {
        long roundedUpSeconds = Math.max(1, Math.ceilDiv(retryAfter.toMillis(), 1_000));
        return Long.toString(roundedUpSeconds);
    }
}
