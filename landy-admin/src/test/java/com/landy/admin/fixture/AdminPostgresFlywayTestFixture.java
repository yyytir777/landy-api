package com.landy.admin.fixture;

import java.util.Map;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;

/** 관리자 PostgreSQL 테스트가 운영과 같은 Flyway 마이그레이션으로 스키마를 만든다. */
public final class AdminPostgresFlywayTestFixture {

    /** PostgreSQL 18.6 / PostGIS 3.6.4의 공식 amd64 manifest를 고정한다. */
    public static final String POSTGIS_IMAGE =
            "postgis/postgis:18-3.6-alpine@sha256:2ab991c532f501a92f184f76cd60219a4736607260efb0e6a96ff28f7b3a5228";

    private static final String TRANSACTIONAL_LOCK = "flyway.postgresql.transactional.lock";

    private AdminPostgresFlywayTestFixture() {}

    /**
     * CREATE INDEX CONCURRENTLY 마이그레이션이 schema-history 트랜잭션의 자체 잠금을 기다리지 않게 한다. 운영 설정
     * ({@code spring.flyway.postgresql.transactional-lock: false})과 같은 값이다.
     */
    public static FluentConfiguration configure() {
        return Flyway.configure().configuration(Map.of(TRANSACTIONAL_LOCK, "false"));
    }
}
