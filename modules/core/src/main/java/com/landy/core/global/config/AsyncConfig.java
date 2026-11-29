package com.landy.core.global.config;

import org.springframework.boot.task.SimpleAsyncTaskExecutorCustomizer;
import org.springframework.boot.task.ThreadPoolTaskExecutorCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

import com.landy.core.global.logging.MdcTaskDecorator;

/**
 * `@Async` 실행 설정. 기본 executor를 그대로 쓰되 MDC(traceId·userId)만 호출 스레드에서 이어받게 한다.
 * 이벤트 리스너의 실패 로그가 원인이 된 요청과 같은 traceId로 묶이지 않으면 추적이 끊기기 때문이다.
 * virtual thread 사용 여부에 따라 실제 executor 타입이 달라지므로 두 customizer를 모두 등록한다.
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    @Bean
    ThreadPoolTaskExecutorCustomizer mdcThreadPoolTaskExecutorCustomizer() {
        return executor -> executor.setTaskDecorator(new MdcTaskDecorator());
    }

    @Bean
    SimpleAsyncTaskExecutorCustomizer mdcSimpleAsyncTaskExecutorCustomizer() {
        return executor -> executor.setTaskDecorator(new MdcTaskDecorator());
    }
}
