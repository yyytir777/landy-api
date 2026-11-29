package com.landy.contractocr.global.config;

import org.springframework.boot.task.SimpleAsyncTaskExecutorCustomizer;
import org.springframework.boot.task.ThreadPoolTaskExecutorCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

import com.landy.contractocr.global.logging.ContractOcrMdcTaskDecorator;

/**
 * contract-ocr {@code @Async} 리스너의 실행 설정이다. Boot 기본 executor를 그대로 쓰고 MDC만 호출 스레드에서 이어받게 한다.
 *
 * <p>core 설정 없이도 비동기 리스너가 동작하도록 {@code @EnableAsync}를 스스로 선언한다. 같은 JVM에 core 설정이 있으면 두 선언과
 * customizer가 함께 적용되며, 두 데코레이터의 동작은 같다. virtual thread 사용 여부에 따라 실제 executor 타입이 달라지므로 두
 * customizer를 모두 등록한다.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
public class ContractOcrAsyncConfig {

    @Bean
    ThreadPoolTaskExecutorCustomizer contractOcrMdcThreadPoolTaskExecutorCustomizer() {
        return executor -> executor.setTaskDecorator(new ContractOcrMdcTaskDecorator());
    }

    @Bean
    SimpleAsyncTaskExecutorCustomizer contractOcrMdcSimpleAsyncTaskExecutorCustomizer() {
        return executor -> executor.setTaskDecorator(new ContractOcrMdcTaskDecorator());
    }
}
