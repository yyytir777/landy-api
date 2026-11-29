package com.landy.apis.rental.tenant.presentation.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

import com.landy.apis.auth.presentation.dto.PhoneVerificationRequest;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;

class CreateTenantRequestTest {

    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void depositAmountIsRequired() {
        CreateTenantRequest request = requestWithDeposit(null);

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("depositAmount");
    }

    @Test
    void negativeRentPriceIsInvalid() {
        CreateTenantRequest request = requestWithRentPrice(-1L);

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("rentPrice");
    }

    @Test
    void alphanumericRoomNumberIsValid() {
        CreateTenantRequest request = new CreateTenantRequest(
                "홍길동", "A-101", "010-1234-5678", 500_000L, 0L, 5, LocalDate.of(2026, 7, 1), null, true, null);

        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void blankRoomNumberIsInvalid() {
        CreateTenantRequest request = new CreateTenantRequest(
                "홍길동", "   ", "010-1234-5678", 500_000L, 0L, 5, LocalDate.of(2026, 7, 1), null, true, null);

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("roomInputValid");
    }

    @Test
    void contactPhoneExpansionDoesNotChangeAccountPhoneVerification() {
        PhoneVerificationRequest regional =
                new PhoneVerificationRequest(ExternalOAuthProvider.GOOGLE, "provider-token", "031-234-5678", null);
        PhoneVerificationRequest mobile =
                new PhoneVerificationRequest(ExternalOAuthProvider.GOOGLE, "provider-token", "010-1234-5678", null);
        assertThat(validator.validate(regional))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("phone");
        assertThat(validator.validate(mobile)).isEmpty();
    }

    private CreateTenantRequest requestWithRentPrice(Long rentPrice) {
        return new CreateTenantRequest(
                "홍길동", "101", "010-1234-5678", rentPrice, 0L, 5, LocalDate.of(2026, 7, 1), null, true, null);
    }

    private CreateTenantRequest requestWithDeposit(Long depositAmount) {
        return new CreateTenantRequest(
                "홍길동", "101", "010-1234-5678", 500_000L, depositAmount, 5, LocalDate.of(2026, 7, 1), null, true, null);
    }
}
