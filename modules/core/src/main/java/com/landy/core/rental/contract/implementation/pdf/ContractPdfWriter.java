package com.landy.core.rental.contract.implementation.pdf;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.rental.contract.application.dto.ContractPdfRequest;

/** 입력의 적합성과 표시 형식을 확정한 뒤 PDF 생성 포트를 호출한다. */
@Component
@RequiredArgsConstructor
public class ContractPdfWriter {

    private final ContractPdfValidator contractPdfValidator;
    private final ContractPdfFieldMapper contractPdfFieldMapper;
    private final ContractPdfRenderer contractPdfRenderer;
    private final MeterRegistry meterRegistry;

    /** HTTP 다운로드에서 저장 값이 양식에 맞지 않으면 공용 요청 오류로 전달한다. */
    public byte[] generateForDownload(ContractPdfRequest request) {
        try {
            return generate(request);
        } catch (IllegalArgumentException e) {
            throw BusinessException.of(com.landy.usecases.global.exception.ErrorCode.INVALID_REQUEST);
        }
    }

    /** 출력 실패는 전파하며 부분 출력이나 빈 PDF를 성공으로 반환하지 않는다. */
    public byte[] generate(ContractPdfRequest request) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = "failure";
        try {
            contractPdfValidator.validate(request);
            byte[] result = contractPdfRenderer.render(request.templateVersion(), contractPdfFieldMapper.map(request));
            outcome = "success";
            return result;
        } finally {
            sample.stop(
                    Timer.builder("pdf.export.duration").tag("outcome", outcome).register(meterRegistry));
        }
    }
}
