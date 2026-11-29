package com.landy.admin;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.PropertySource;

import com.landy.admin.global.config.AdminStandalone;

/**
 * 관리자 모듈과 선택 분석 모듈(contract-ocr)만으로 독립 실행한다. API 조립에서는 이 진입점 설정을 스캔하지 않는다.
 *
 * <p>컴포넌트·엔티티·Repository 스캔을 {@code com.landy.admin}과 {@code com.landy.contractocr}로 제한한다. 실행 classpath에 있는
 * core는 Flyway SQL·공통 실행 설정·Logback 같은 실행 리소스만 제공하고, core 빈·엔티티는 이 프로세스에 만들어지지 않는다. 그래서
 * 관리자 코드가 JPQL·qualifier 같은 문자열로 core 엔티티나 빈에 기대면 기동 시점에 드러난다.
 *
 * <p>단독 실행 표시({@link AdminStandalone})는 이 진입점만 읽으므로 통합 실행에는 생기지 않는다. 단독 실행에서는 관리자 접근 로그와
 * fallback 오류 처리기가 모든 요청을 맡는다.
 */
@Configuration(proxyBeanMethods = false)
@PropertySource(AdminStandalone.PROPERTIES_RESOURCE)
@EnableAutoConfiguration
@AutoConfigurationPackage(basePackages = {AdminApplication.ADMIN_PACKAGE, AdminApplication.CONTRACT_OCR_PACKAGE})
@ComponentScan(
        basePackages = {AdminApplication.ADMIN_PACKAGE, AdminApplication.CONTRACT_OCR_PACKAGE},
        excludeFilters = {
            // @ComponentScan을 직접 선언하면 @SpringBootApplication의 기본 스캔 설정이 대체된다.
            // 기본 제외 필터를 다시 적용해 Spring Boot의 테스트·자동 설정 스캔 규칙을 유지한다.
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class)
        })
public class AdminApplication {

    /** 관리자 모듈 패키지다. */
    static final String ADMIN_PACKAGE = "com.landy.admin";

    /** 관리자 실행이 함께 포함하는 계약서·선택 분석 모듈의 패키지다. callback 진입점은 admin 아래에 둔다. */
    static final String CONTRACT_OCR_PACKAGE = "com.landy.contractocr";

    public static void main(String[] args) {
        SpringApplication.run(AdminApplication.class, args);
    }
}
