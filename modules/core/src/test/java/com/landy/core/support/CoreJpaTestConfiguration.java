package com.landy.core.support;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import com.landy.core.global.config.ClockConfig;
import com.landy.core.global.config.JpaConfig;

/** 외부 클라이언트·HTTP·Batch 조립 없이 core 엔티티와 저장소만 등록한다. */
@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration
@EntityScan("com.landy")
@EnableJpaRepositories("com.landy")
@Import({ClockConfig.class, JpaConfig.class})
public class CoreJpaTestConfiguration {

    @Bean
    ObjectMapper objectMapper() {
        return JsonMapper.builder().build();
    }
}
