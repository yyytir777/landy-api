package com.landy.batch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

/** 공통 업무와 Batch Job을 HTTP 서버 없이 독립 실행한다. 실행 예약·Job 정책은 기존 batch 런타임이 소유한다. */
@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration
@AutoConfigurationPackage(basePackages = "com.landy")
@ComponentScan(
        basePackages = "com.landy",
        excludeFilters = {
            // @ComponentScan을 직접 선언하면 @SpringBootApplication의 기본 스캔 설정이 대체된다.
            // 기본 제외 필터를 다시 적용해 Spring Boot의 테스트·자동 설정 스캔 규칙을 유지한다.
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class),
            @ComponentScan.Filter(
                    type = FilterType.REGEX,
                    pattern = "com\\.landy\\.(apis\\.Application|admin\\.AdminApplication)")
        })
public class BatchApplication {

    public static void main(String[] args) {
        SpringApplication.run(BatchApplication.class, args);
    }
}
