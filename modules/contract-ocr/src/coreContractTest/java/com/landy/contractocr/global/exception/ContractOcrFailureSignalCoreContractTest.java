package com.landy.contractocr.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * contract-ocr 실패 신호가 사용자 경로(core·usecases)와 같은 저장값·응답값을 남기는지 대조한다.
 *
 * <p>storage·action outbox는 실패한 예외의 단순 클래스 이름과 메시지를 {@code last_error_code}·{@code last_error_message}에 저장하고,
 * 관리자·worker 응답의 problem type과 detail은 오류 상수 이름과 기본 메시지에서 나온다. 두 모듈이 같은 행·같은 경로를 다루므로
 * 이름이나 문구가 갈라지면 운영 조회와 클라이언트 계약이 바뀐다.
 */
class ContractOcrFailureSignalCoreContractTest {

    /** 사용자 경로에 없고 관리자 선택 분석·worker 산출물 검증에만 쓰는 contract-ocr 소유 코드다. */
    private static final Set<ContractOcrErrorCode> CONTRACT_OCR_OWNED = Set.of(
            ContractOcrErrorCode.CONTRACT_OCR_ARTIFACT_INVALID,
            ContractOcrErrorCode.CONTRACT_OCR_ANALYSIS_DISABLED,
            ContractOcrErrorCode.CONTRACT_OCR_ANALYSIS_NOT_ALLOWED);

    @Test
    void storageUnavailableStoresTheSameErrorCodeAndMessage() {
        RuntimeException cause = new RuntimeException("S3 down");
        ContractStorageUnavailableException contractOcr =
                new ContractStorageUnavailableException(Duration.ofSeconds(5), cause);
        com.landy.usecases.rental.contract.application.ContractStorageUnavailableException core =
                new com.landy.usecases.rental.contract.application.ContractStorageUnavailableException(
                        Duration.ofSeconds(5), cause);

        assertThat(contractOcr.getClass().getSimpleName())
                .isEqualTo(core.getClass().getSimpleName());
        assertThat(contractOcr.getMessage()).isEqualTo(core.getMessage());
        assertThat(contractOcr.getRetryAfter()).isEqualTo(core.getRetryAfter());
        assertThat(contractOcr.getCause()).isSameAs(core.getCause());
        assertThat(contractOcr).isNotInstanceOf(ContractOcrException.class);
    }

    @ParameterizedTest
    @EnumSource(ContractFailureType.class)
    void draftInvalidStoresTheSameErrorCodeAndMessage(ContractFailureType failureType) {
        ContractDraftArtifactInvalidException contractOcr =
                new ContractDraftArtifactInvalidException(ContractOcrFailureType.valueOf(failureType.name()));
        com.landy.core.rental.contract.application.ContractDraftArtifactInvalidException core =
                new com.landy.core.rental.contract.application.ContractDraftArtifactInvalidException(failureType);

        assertThat(contractOcr.getClass().getSimpleName())
                .isEqualTo(core.getClass().getSimpleName());
        assertThat(contractOcr.getMessage()).isEqualTo(core.getMessage());
        assertThat(contractOcr.getFailureType().name())
                .isEqualTo(core.getFailureType().name());
        assertThat(contractOcr).isNotInstanceOf(ContractOcrException.class);
    }

    @Test
    void sharedErrorCodesKeepTheUserPathNamesAndMessages() {
        for (ContractOcrErrorCode code : ContractOcrErrorCode.values()) {
            if (CONTRACT_OCR_OWNED.contains(code)) {
                assertThat(Arrays.stream(ErrorCode.values()).map(Enum::name))
                        .as("%s는 사용자 경로에 없는 contract-ocr 소유 코드다", code)
                        .doesNotContain(code.name());
                continue;
            }
            assertThat(ErrorCode.valueOf(code.name()).getMessage())
                    .as(code.name())
                    .isEqualTo(code.getMessage());
        }
    }

    @Test
    void retrySignalsAreNotBusinessRejections() {
        ContractOcrRetryableException admission = new ContractOcrRetryableException(
                ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED, Duration.ofSeconds(30));
        com.landy.usecases.rental.contract.application.ContractAdmissionExceededException core =
                new com.landy.usecases.rental.contract.application.ContractAdmissionExceededException(
                        ErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED, Duration.ofSeconds(30));

        assertThat(admission).isNotInstanceOf(ContractOcrException.class);
        assertThat(admission.getMessage()).isEqualTo(core.getMessage());
        assertThat(admission.getErrorCode().name())
                .isEqualTo(core.getErrorCode().name());
        assertThat(admission.getRetryAfter()).isEqualTo(core.getRetryAfter());
    }
}
