package com.landy.contractocr.global.config;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * contract-ocr 업무와 contract-ocr 엔티티 감사 시각이 쓰는 한국 시간대 Clock이다.
 *
 * <p>통합 실행과 관리자 실행에서는 core·관리자 Clock 빈과 한 컨텍스트에 함께 있으므로 기본 후보에서 빼 타입으로 주입받는 코드와
 * Boot 자동 구성에 영향을 주지 않는다. contract-ocr 코드는 {@code @Qualifier(CONTRACT_OCR_CLOCK)}로만 주입받는다.
 */
@Configuration(proxyBeanMethods = false)
public class ContractOcrClockConfig {

    public static final String CONTRACT_OCR_CLOCK = "contractOcrClock";

    @Bean(name = CONTRACT_OCR_CLOCK, defaultCandidate = false)
    Clock contractOcrClock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }
}
