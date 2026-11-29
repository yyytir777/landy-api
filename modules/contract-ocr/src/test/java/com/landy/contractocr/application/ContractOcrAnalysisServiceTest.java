package com.landy.contractocr.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.implementation.ContractOcrAnalysisAvailability;
import com.landy.contractocr.implementation.ContractOcrAnalysisManager;
import com.landy.contractocr.implementation.ContractOcrAnalysisProperties;
import com.landy.contractocr.implementation.ContractOcrCallbackProperties;

class ContractOcrAnalysisServiceTest {

    private final ContractOcrAnalysisManager contractOcrAnalysisManager = mock(ContractOcrAnalysisManager.class);
    private final ContractOcrCallbackProperties callbackProperties = mock(ContractOcrCallbackProperties.class);

    @Test
    void 비활성화된_관리자요청은_이력이나_Lambda를_만들지_않는다() {
        var service = service(false);
        assertThatThrownBy(() -> service.requestAnalysis(1L, UUID.randomUUID()))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_ANALYSIS_DISABLED);
        verifyNoInteractions(contractOcrAnalysisManager);
    }

    @Test
    void 활성화되어도_콜백_비밀키가_없으면_유료요청을_등록하지_않는다() {
        var service = service(true);
        when(callbackProperties.getSecret()).thenReturn(" ");
        assertThatThrownBy(() -> service.requestAnalysis(1L, UUID.randomUUID()))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_ANALYSIS_DISABLED);
        verifyNoInteractions(contractOcrAnalysisManager);
    }

    private ContractOcrAnalysisService service(boolean enabled) {
        when(callbackProperties.getSecret()).thenReturn("test-only-secret");
        return new ContractOcrAnalysisService(
                contractOcrAnalysisManager,
                new ContractOcrAnalysisAvailability(
                        new ContractOcrAnalysisProperties(enabled, Duration.ofMinutes(5)), callbackProperties));
    }
}
