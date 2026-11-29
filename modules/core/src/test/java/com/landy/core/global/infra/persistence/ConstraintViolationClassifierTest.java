package com.landy.core.global.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class ConstraintViolationClassifierTest {

    private final ConstraintViolationClassifier classifier = new ConstraintViolationClassifier();

    @Test
    void matchesHibernateConstraintNameAcrossCauseChain() {
        var hibernateException = new org.hibernate.exception.ConstraintViolationException(
                "duplicate", new SQLException("duplicate"), "ux_rooms_property_name_active");
        var springException = new DataIntegrityViolationException("write failed", hibernateException);

        assertThat(classifier.matches(springException, "UX_ROOMS_PROPERTY_NAME_ACTIVE"))
                .isTrue();
    }

    @Test
    void fallsBackToDriverMessageWhenConstraintMetadataIsUnavailable() {
        var exception = new DataIntegrityViolationException(
                "write failed", new SQLException("violates constraint ex_tenants_room_contract_overlap"));

        assertThat(classifier.matches(exception, "ex_tenants_room_contract_overlap"))
                .isTrue();
        assertThat(classifier.matches(exception, "another_constraint")).isFalse();
    }
}
