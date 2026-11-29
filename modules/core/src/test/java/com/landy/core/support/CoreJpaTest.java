package com.landy.core.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;

/** 공통 런타임 설정에 의존하지 않고 core의 실제 JPA 저장·트랜잭션을 검증한다. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        classes = CoreJpaTestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.datasource.generate-unique-name=true",
            "spring.datasource.hikari.data-source-properties.MODE=PostgreSQL",
            "spring.datasource.hikari.data-source-properties.DATABASE_TO_LOWER=TRUE",
            "spring.datasource.hikari.data-source-properties.DEFAULT_NULL_ORDERING=HIGH",
            "spring.datasource.hikari.data-source-properties.NON_KEYWORDS=VALUE",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.flyway.enabled=false"
        })
public @interface CoreJpaTest {}
