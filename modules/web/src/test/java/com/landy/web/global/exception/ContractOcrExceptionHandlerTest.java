package com.landy.web.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractAdmissionExceededException;
import com.landy.usecases.rental.contract.application.ContractStorageUnavailableException;

class ContractOcrExceptionHandlerTest {

    private final ContractOcrExceptionHandler handler = new ContractOcrExceptionHandler();

    @Test
    void admissionExceeded에RetryAfter를반환한다() {
        ResponseEntity<ProblemDetail> response = handler.handleAdmissionExceeded(new ContractAdmissionExceededException(
                ErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED, Duration.ofMillis(1_500)));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
        assertThat(response.getBody()).isNotNull().satisfies(problem -> {
            assertThat(problem.getStatus()).isEqualTo(429);
            assertThat(problem.getType())
                    .isEqualTo(URI.create("/problems/contract-ocr-global-contract-capacity-exceeded"));
            assertThat(problem.getTitle()).isEqualTo("Too Many Requests");
            assertThat(problem.getDetail()).isEqualTo("계약서 분석 대기 용량이 가득 찼습니다.");
        });
    }

    @Test
    void storageUnavailable에RetryAfter를반환한다() {
        ResponseEntity<ProblemDetail> response = handler.handleStorageUnavailable(
                new ContractStorageUnavailableException(Duration.ofSeconds(7), new RuntimeException("s3")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("7");
        assertThat(response.getBody()).isNotNull().satisfies(problem -> {
            assertThat(problem.getStatus()).isEqualTo(503);
            assertThat(problem.getType()).isEqualTo(URI.create("/problems/contract-ocr-storage-unavailable"));
            assertThat(problem.getTitle()).isEqualTo("Service Unavailable");
            assertThat(problem.getDetail()).isEqualTo("계약서 분석 저장소를 일시적으로 사용할 수 없습니다.");
        });
    }
}
