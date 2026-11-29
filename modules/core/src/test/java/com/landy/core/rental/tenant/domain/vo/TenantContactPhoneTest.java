package com.landy.core.rental.tenant.domain.vo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkPhone;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.dto.RentalInputConstraints;

class TenantContactPhoneTest {

    static Stream<String> regionalPhones() {
        return Arrays.stream(new String[] {
                    "02", "031", "032", "033", "041", "042", "043", "044", "051", "052", "053", "054", "055", "061",
                    "062", "063", "064"
                })
                .flatMap(area -> Stream.of(area + "-234-5678", area + "-2345-6789"));
    }

    @ParameterizedTest
    @MethodSource("regionalPhones")
    void acceptsRegionalNumbersWithoutChangingTheirRepresentation(String phone) {
        assertThat(new TenantContactPhone(phone).value()).isEqualTo(phone);
        assertThat(phone.matches(RentalInputConstraints.TENANT_PHONE_PATTERN)).isTrue();
        assertThat(AlimtalkPhone.isSendable(phone)).isFalse();
    }

    @Test
    void existingMobileNumbersRemainValidAndSendable() {
        String phone = "010-1234-5678";
        assertThat(new TenantContactPhone(phone).value()).isEqualTo(phone);
        assertThat(phone.matches(RentalInputConstraints.TENANT_PHONE_PATTERN)).isTrue();
        assertThat(AlimtalkPhone.isSendable(phone)).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                " ",
                "010-123-4567",
                "0311234567",
                "031-12-4567",
                "031-12345-6789",
                "031-123-456",
                "03-123-4567",
                "034-123-4567",
                "070-1234-5678",
                "123-4567",
                "+82-31-123-4567",
                "031-abc-4567",
                "031-１２３-４５６７",
                "031--123-4567",
                "031-123-4567 ",
                "031-123-4567\n"
            })
    void rejectsUnsupportedOrMalformedContactNumbers(String phone) {
        assertThat(TenantContactPhone.isValid(phone)).isFalse();
        if (phone != null)
            assertThat(phone.matches(RentalInputConstraints.TENANT_PHONE_PATTERN))
                    .isFalse();
        assertThatThrownBy(() -> new TenantContactPhone(phone))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    void entityWritesValidateContactsAndNullPatchPreservesThePhone() {
        Tenant tenant = TenantFixture.builder().phone("031-234-5678").build();
        tenant.update(null, "051-234-5678", null, null, null, null, null, null, false, null);
        assertThat(tenant.getPhone()).isEqualTo("051-234-5678");
        tenant.update(null, null, null, null, null, null, null, null, false, null);
        assertThat(tenant.getPhone()).isEqualTo("051-234-5678");
        String originalName = tenant.getName();
        assertThatThrownBy(() -> tenant.update("변경될 이름", "invalid", null, null, null, null, null, null, false, null))
                .isInstanceOf(BusinessException.class);
        assertThat(tenant.getPhone()).isEqualTo("051-234-5678");
        assertThat(tenant.getName()).isEqualTo(originalName);
        assertThatThrownBy(() -> TenantFixture.builder().phone("invalid").build())
                .isInstanceOf(BusinessException.class);
    }
}
