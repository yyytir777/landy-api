package com.landy.core.rental.contract.application;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.implementation.pdf.ContractPdfWriter;
import com.landy.usecases.rental.contract.application.ContractPdfUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractPdfRequest;

/** 계약서 생성 단계를 조립하며 DB 트랜잭션 없이 동기로 결과를 반환한다. */
@Service
@RequiredArgsConstructor
public class ContractPdfService implements ContractPdfUseCase {

    private final ContractPdfWriter contractPdfWriter;
    /** 입력 검증·표시 변환·렌더링을 implementation 작업으로 위임한다. */
    @Override
    public byte[] generateContractPdf(ContractPdfRequest request) {
        return contractPdfWriter.generate(request);
    }
}
