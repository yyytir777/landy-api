package com.landy.core.global.logging;

import org.slf4j.MDC;

/**
 * 로그 한 줄에 자동으로 따라붙는 실행 문맥(MDC)의 공통 키와 사용자 문맥을 기록한다.
 * HTTP 진입점은 web에서 같은 traceId·userId 키를 MDC에 직접 기록해 업무 구현에 의존하지 않고,
 * 배치 실행 문맥(job trace)은 landy-batch가 같은 traceId 키로 건다.
 * 값은 로그 메시지 본문이 아니라 `logback-spring.xml`의 CONSOLE·FILE 패턴으로 출력되므로,
 * 각 로그 호출부는 traceId·userId를 메시지에 직접 넣지 않는다.
 */
public final class LogContext {

    /** 요청(또는 배치 실행) 하나를 식별한다. 인터셉터 로그와 예외 로그를 잇는 유일한 수단이다. */
    public static final String TRACE_ID = "traceId";

    /** 인증이 끝난 뒤에만 채워진다. 인증 실패 요청에는 없다. */
    public static final String USER_ID = "userId";

    private LogContext() {}

    /** 인증 성공 시점(인터셉터·argument resolver·refresh JWT 검증 직후)에 호출한다. */
    public static void putUserId(Long userId) {
        if (userId != null) {
            MDC.put(USER_ID, userId.toString());
        }
    }
}
