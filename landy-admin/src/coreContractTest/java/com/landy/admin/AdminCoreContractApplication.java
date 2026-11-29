package com.landy.admin;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

/**
 * 데이터 계약 suite 전용 실행 구성이다. 관리자·contract-ocr 빈과 사용자 경로(core) 빈을 한 컨텍스트에 함께 띄워 통합 실행처럼 같은
 * DB의 같은 행을 두 경로가 번갈아 쓰고 읽는 계약을 확인한다.
 *
 * <p>운영 관리자 진입점({@link AdminApplication})은 관리자·contract-ocr 패키지만 스캔하므로 core 빈을 함께 쓰는 구성을 이 suite가
 * 따로 둔다. 컴포넌트·엔티티·Repository 스캔 범위는 명시적으로 지정한 {@code com.landy}다. 통합 실행과 같게 관리자 단독 실행
 * 표시({@code landy.admin.standalone})는 두지 않는다.
 */
@SpringBootConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration
@AutoConfigurationPackage(basePackages = "com.landy")
@ComponentScan(
        basePackages = "com.landy",
        excludeFilters = {
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class),
            @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = AdminApplication.class)
        })
public class AdminCoreContractApplication {}
