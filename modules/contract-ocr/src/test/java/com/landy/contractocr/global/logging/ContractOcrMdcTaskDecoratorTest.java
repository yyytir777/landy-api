package com.landy.contractocr.global.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** contract-ocr 비동기 리스너도 호출 요청의 traceId·userId를 이어받고, 실행이 끝나면 작업 스레드 문맥을 복원한다. */
class ContractOcrMdcTaskDecoratorTest {

    private static final String TRACE_ID = "traceId";
    private static final String USER_ID = "userId";

    private final ContractOcrMdcTaskDecorator decorator = new ContractOcrMdcTaskDecorator();

    @AfterEach
    void clearContext() {
        MDC.clear();
    }

    @Test
    void propagatesCallerContextAndRestoresWorkerContext() {
        MDC.setContextMap(Map.of(TRACE_ID, "request-1", USER_ID, "42"));
        AtomicReference<Map<String, String>> captured = new AtomicReference<>();
        Runnable decorated = decorator.decorate(() -> captured.set(MDC.getCopyOfContextMap()));

        MDC.setContextMap(Map.of(TRACE_ID, "worker-before", "libraryKey", "preserved"));
        decorated.run();

        assertThat(captured.get())
                .containsEntry(TRACE_ID, "request-1")
                .containsEntry(USER_ID, "42")
                .doesNotContainKey("libraryKey");
        assertThat(MDC.getCopyOfContextMap())
                .containsEntry(TRACE_ID, "worker-before")
                .containsEntry("libraryKey", "preserved")
                .doesNotContainKey(USER_ID);
    }

    @Test
    void clearsStaleWorkerContextWhileCallerHasNoContextThenRestoresIt() {
        MDC.clear();
        AtomicReference<Map<String, String>> captured = new AtomicReference<>();
        Runnable decorated = decorator.decorate(() -> captured.set(MDC.getCopyOfContextMap()));

        MDC.put(TRACE_ID, "stale-worker");
        decorated.run();

        assertThat(captured.get()).isNull();
        assertThat(MDC.get(TRACE_ID)).isEqualTo("stale-worker");
    }

    @Test
    void leavesNoContextWhenNeitherCallerNorWorkerHasOne() {
        MDC.clear();
        AtomicReference<Map<String, String>> captured = new AtomicReference<>();
        Runnable decorated = decorator.decorate(() -> captured.set(MDC.getCopyOfContextMap()));

        decorated.run();

        assertThat(captured.get()).isNull();
        assertThat(MDC.getCopyOfContextMap()).isNull();
    }

    @Test
    void restoresWorkerContextWhenTaskFails() {
        MDC.put(TRACE_ID, "request-2");
        Runnable decorated = decorator.decorate(() -> {
            throw new IllegalStateException("failure");
        });

        MDC.put(TRACE_ID, "worker-before");

        assertThatThrownBy(decorated::run).isInstanceOf(IllegalStateException.class);
        assertThat(MDC.get(TRACE_ID)).isEqualTo("worker-before");
    }
}
