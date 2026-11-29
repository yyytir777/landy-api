package com.landy.core.fixture;

import java.util.Map;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;

public final class PostgresFlywayTestFixture {

    /** PostgreSQL 18.6 / PostGIS 3.6.4의 공식 amd64 manifest를 고정한다. */
    public static final String POSTGIS_IMAGE =
            "postgis/postgis:18-3.6-alpine@sha256:2ab991c532f501a92f184f76cd60219a4736607260efb0e6a96ff28f7b3a5228";

    private static final String TRANSACTIONAL_LOCK = "flyway.postgresql.transactional.lock";

    private PostgresFlywayTestFixture() {}

    /** CREATE INDEX CONCURRENTLY migration이 schema-history transaction의 자체 lock을 기다리지 않게 한다. */
    public static FluentConfiguration configure() {
        return Flyway.configure().configuration(Map.of(TRANSACTIONAL_LOCK, "false"));
    }
}
