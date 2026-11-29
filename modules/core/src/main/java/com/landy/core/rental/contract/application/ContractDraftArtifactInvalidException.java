package com.landy.core.rental.contract.application;

import lombok.Getter;

import com.landy.core.rental.contract.domain.type.ContractFailureType;

/**
 * worker가 생성한 draft artifact가 schema나 business rule을 만족하지 않을 때 실패 유형을 보존하는 예외다.
 */
@Getter
public class ContractDraftArtifactInvalidException extends RuntimeException {

    private final ContractFailureType failureType;

    public ContractDraftArtifactInvalidException(ContractFailureType failureType) {
        super(failureType.name());
        this.failureType = failureType;
    }

    public ContractDraftArtifactInvalidException(ContractFailureType failureType, Throwable cause) {
        super(failureType.name(), cause);
        this.failureType = failureType;
    }
}
