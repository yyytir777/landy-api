package com.landy.admin.global.config;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 관리자 업무와 관리자 엔티티 감사 시각이 쓰는 한국 시간대 Clock이다.
 *
 * <p>통합 실행에서는 core {@code clock} 빈과 한 컨텍스트에 함께 있으므로 기본 후보에서 빼 타입으로 주입받는 core 코드와
 * Boot 자동 구성에 영향을 주지 않는다. 관리자 코드는 {@code @Qualifier(ADMIN_CLOCK)}로만 주입받는다.
 */
@Configuration(proxyBeanMethods = false)
public class AdminClockConfig {

    public static final String ADMIN_CLOCK = "adminClock";

    @Bean(name = ADMIN_CLOCK, defaultCandidate = false)
    Clock adminClock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }
}
