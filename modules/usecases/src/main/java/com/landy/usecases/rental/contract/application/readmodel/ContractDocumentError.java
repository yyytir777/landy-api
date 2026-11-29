package com.landy.usecases.rental.contract.application.readmodel;

import com.landy.usecases.rental.contract.application.type.ExternalContractFailureType;

/**
 * document 분석 실패 유형과 재시도 가능 여부를 앱 응답에 전달하는 읽기 모델이다.
 */
public record ContractDocumentError(ExternalContractFailureType type, boolean retryable) {}
