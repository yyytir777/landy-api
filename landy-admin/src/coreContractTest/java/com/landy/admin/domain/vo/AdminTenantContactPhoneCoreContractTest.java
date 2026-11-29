package com.landy.admin.domain.vo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.core.rental.tenant.domain.vo.TenantContactPhone;

class AdminTenantContactPhoneCoreContractTest {
    static Stream<String> supportedPhones() {
        Stream<String> regional = Arrays.stream(new String[] {
                    "02", "031", "032", "033", "041", "042", "043", "044", "051", "052", "053", "054", "055", "061",
                    "062", "063", "064"
                })
                .flatMap(area -> Stream.of(area + "-234-5678", area + "-2345-6789"));
        return Stream.concat(Stream.of("010-1234-5678"), regional);
    }

    @ParameterizedTest
    @MethodSource("supportedPhones")
    void adminAndOwnerWriteTheSameContactValue(String phone) {
        assertThat(new AdminTenantContactPhone(phone).value()).isEqualTo(new TenantContactPhone(phone).value());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {"0311234567", "010-123-4567", "03-234-5678", "034-234-5678", "070-1234-5678", "031-234-5678 "})
    void neitherModuleAcceptsUnsupportedContactFormats(String phone) {
        assertThat(TenantContactPhone.isValid(phone)).isFalse();
        assertThat(AdminTenantContactPhone.isValid(phone)).isFalse();
        assertThatThrownBy(() -> new AdminTenantContactPhone(phone))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.INVALID_REQUEST);
    }
}
