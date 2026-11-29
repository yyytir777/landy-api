package com.landy.core.global.logging;

import java.util.Map;

import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

/**
 * `@Async` 실행에 호출 스레드의 MDC를 넘긴다.
 * 이벤트 리스너에서 난 실패 로그를 그 원인이 된 요청과 같은 traceId로 묶기 위한 것이다.
 * 풀 스레드는 재사용되므로 태스크 실행 전의 문맥을 복원해 다음 실행과 섞이지 않게 한다.
 * 동기 executor나 caller-runs 정책으로 호출 스레드에서 바로 실행되더라도 기존 요청 문맥을 잃지 않는다.
 */
public class MdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        Map<String, String> callerContext = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previousContext = MDC.getCopyOfContextMap();
            try {
                replaceContext(callerContext);
                runnable.run();
            } finally {
                replaceContext(previousContext);
            }
        };
    }

    private void replaceContext(Map<String, String> context) {
        if (context == null) {
            MDC.clear();
            return;
        }
        MDC.setContextMap(context);
    }
}
