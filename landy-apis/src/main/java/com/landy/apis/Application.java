package com.landy.apis;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

@SpringBootApplication
@AutoConfigurationPackage(basePackages = "com.landy")
@ComponentScan(
        basePackages = "com.landy",
        excludeFilters = {
            // @ComponentScan을 직접 선언하면 @SpringBootApplication의 기본 스캔 설정이 대체된다.
            // 기본 제외 필터를 다시 적용해 Spring Boot의 테스트·자동 설정 스캔 규칙을 유지한다.
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class),
            // admin·batch는 라이브러리로 포함하되 독립 실행용 auto-configuration 진입점은 실행하지 않는다.
            @ComponentScan.Filter(
                    type = FilterType.REGEX,
                    pattern = "com\\.landy\\.(admin\\.AdminApplication|batch\\.BatchApplication)")
        })
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
