package com.landy.core.fixture;

import java.time.LocalDateTime;

import org.springframework.test.util.ReflectionTestUtils;

class FixtureReflectionSupport {

    private FixtureReflectionSupport() {}

    static void setField(Object target, String fieldName, Object value) {
        ReflectionTestUtils.setField(target, fieldName, value);
    }

    static void setBaseFields(
            Object target, LocalDateTime createdAt, LocalDateTime updatedAt, LocalDateTime deletedAt) {
        setField(target, "createdAt", createdAt);
        setField(target, "updatedAt", updatedAt);
        setField(target, "deletedAt", deletedAt);
    }
}
