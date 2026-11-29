package com.landy.contractocr.global.logging;

import java.util.Map;

import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

/**
 * contract-ocr의 {@code @Async} 실행에 호출 스레드의 MDC(traceId·userId)를 넘긴다.
 *
 * <p>통합 실행에서는 core 데코레이터와 같은 executor customizer로 함께 적용되고 마지막에 적용된 것이 남는다. 그래서 동작은 core
 * {@code MdcTaskDecorator}와 같아야 한다: 실행 전의 작업 스레드 문맥을 보존했다가 복원해 풀 스레드 재사용 시 다음 실행과 섞이지 않게
 * 하고, 호출 스레드에서 바로 실행되더라도 기존 요청 문맥을 잃지 않는다.
 */
public class ContractOcrMdcTaskDecorator implements TaskDecorator {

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
