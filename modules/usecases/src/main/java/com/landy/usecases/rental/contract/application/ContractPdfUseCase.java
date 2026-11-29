package com.landy.usecases.rental.contract.application;

import com.landy.usecases.rental.contract.application.dto.ContractPdfRequest;

public interface ContractPdfUseCase {

    /** 입력값을 기입한 5페이지 PDF를 반환한다. DB 조회와 전자서명을 수행하지 않는다. */
    byte[] generateContractPdf(ContractPdfRequest request);
}
