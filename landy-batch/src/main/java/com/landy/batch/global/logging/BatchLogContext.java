package com.landy.batch.global.logging;

import java.util.UUID;

import org.slf4j.MDC;

import com.landy.core.global.logging.LogContext;

/**
 * 스케줄러처럼 HTTP 요청 밖에서 도는 배치 실행에 core {@link LogContext}와 같은 traceId 키로 문맥을 건다.
 * 요청 traceId와 구분되도록 job 이름을 접두어로 쓴다.
 */
public final class BatchLogContext {

    private BatchLogContext() {}

    public static void putJobTrace(String jobName, Object discriminator) {
        // 배치 스레드는 재사용되므로 이전 실행이 남긴 userId 등이 섞이지 않도록 비우고 시작한다.
        MDC.clear();
        MDC.put(LogContext.TRACE_ID, jobName + "-" + discriminator);
    }

    /** 실행마다 값이 달라야 하는(주기가 짧은) 배치용. 날짜처럼 반복되는 식별자로는 회차 구분이 안 된다. */
    public static void putJobTrace(String jobName) {
        String traceId = UUID.randomUUID().toString().substring(0, 8);
        putJobTrace(jobName, traceId);
    }

    /** 스레드가 풀로 반납되며 다음 실행에 문맥이 새는 것을 막는다. 반드시 finally에서 호출한다. */
    public static void clear() {
        MDC.clear();
    }
}
