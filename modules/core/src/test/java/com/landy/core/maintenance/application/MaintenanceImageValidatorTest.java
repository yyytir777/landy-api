package com.landy.core.maintenance.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.landy.core.maintenance.implementation.MaintenanceImageValidator;
import com.landy.usecases.global.exception.BusinessException;

class MaintenanceImageValidatorTest {

    MaintenanceImageValidator validator = new MaintenanceImageValidator();

    @Test
    void acceptsSupportedTypesAtSizeBoundaries() {
        for (String contentType : new String[] {"image/png", "image/jpeg", "image/webp"}) {
            validator.validateIntent(contentType, 1L);
            validator.validateIntent(contentType, 10485760L);
        }
    }

    @Test
    void intentRequiresAllowedTypeAndPositiveBoundedLength() {
        assertThatThrownBy(() -> validator.validateIntent("image/png", 10485761L))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> validator.validateIntent("image/png", null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> validator.validateIntent("image/png", 0L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> validator.validateIntent("image/png", -1L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> validator.validateIntent(null, 9L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> validator.validateIntent("application/pdf", 9L))
                .isInstanceOf(BusinessException.class);
    }
}
