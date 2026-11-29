package com.landy.admin.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.landy.contractocr.global.exception.ContractOcrErrorCode;

/** problem type과 {@code Retry-After} 초 계산을 web의 공용 오류 변환과 같은 규칙으로 고정한다. */
class AdminProblemDetailsTest {

    @ParameterizedTest(name = "{0}ms -> {1}s")
    @CsvSource({"0, 1", "1, 1", "999, 1", "1000, 1", "1001, 2", "1500, 2", "7000, 7", "30000, 30"})
    void retryAfterIsRoundedUpToWholeSecondsWithAOneSecondMinimum(long millis, String expectedSeconds) {
        assertThat(AdminProblemDetails.retryAfterSeconds(Duration.ofMillis(millis)))
                .isEqualTo(expectedSeconds);
    }

    @Test
    void problemTypeIsTheLowerCaseHyphenatedConstantNameOfEitherOwner() {
        assertThat(AdminProblemDetails.problemTypeOf(AdminErrorCode.ADMIN_FORBIDDEN))
                .isEqualTo(URI.create("/problems/admin-forbidden"));
        assertThat(AdminProblemDetails.problemTypeOf(
                        ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED))
                .isEqualTo(URI.create("/problems/contract-ocr-global-contract-capacity-exceeded"));
    }
}
