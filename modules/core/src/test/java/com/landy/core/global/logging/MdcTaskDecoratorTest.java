package com.landy.core.global.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class MdcTaskDecoratorTest {

    private final MdcTaskDecorator decorator = new MdcTaskDecorator();

    @AfterEach
    void clearContext() {
        MDC.clear();
    }

    @Test
    void propagatesCallerContextAndRestoresWorkerContext() {
        MDC.setContextMap(Map.of(LogContext.TRACE_ID, "request-1", LogContext.USER_ID, "42"));
        AtomicReference<Map<String, String>> captured = new AtomicReference<>();
        Runnable decorated = decorator.decorate(() -> captured.set(MDC.getCopyOfContextMap()));

        MDC.setContextMap(Map.of(LogContext.TRACE_ID, "worker-before", "libraryKey", "preserved"));
        decorated.run();

        assertThat(captured.get())
                .containsEntry(LogContext.TRACE_ID, "request-1")
                .containsEntry(LogContext.USER_ID, "42")
                .doesNotContainKey("libraryKey");
        assertThat(MDC.getCopyOfContextMap())
                .containsEntry(LogContext.TRACE_ID, "worker-before")
                .containsEntry("libraryKey", "preserved")
                .doesNotContainKey(LogContext.USER_ID);
    }

    @Test
    void clearsStaleWorkerContextWhileCallerHasNoContextThenRestoresIt() {
        MDC.clear();
        AtomicReference<Map<String, String>> captured = new AtomicReference<>();
        Runnable decorated = decorator.decorate(() -> captured.set(MDC.getCopyOfContextMap()));

        MDC.put(LogContext.TRACE_ID, "stale-worker");
        decorated.run();

        assertThat(captured.get()).isNull();
        assertThat(MDC.get(LogContext.TRACE_ID)).isEqualTo("stale-worker");
    }

    @Test
    void restoresWorkerContextWhenTaskFails() {
        MDC.put(LogContext.TRACE_ID, "request-2");
        Runnable decorated = decorator.decorate(() -> {
            throw new IllegalStateException("failure");
        });

        MDC.put(LogContext.TRACE_ID, "worker-before");

        assertThatThrownBy(decorated::run).isInstanceOf(IllegalStateException.class);
        assertThat(MDC.get(LogContext.TRACE_ID)).isEqualTo("worker-before");
    }
}
