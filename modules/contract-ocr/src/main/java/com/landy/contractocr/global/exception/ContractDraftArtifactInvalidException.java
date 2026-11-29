package com.landy.contractocr.global.exception;

import lombok.Getter;

import com.landy.contractocr.domain.type.ContractOcrFailureType;

/**
 * 계약서 draft artifact가 schema나 업무 규칙을 만족하지 않을 때 실패 유형을 보존하는 예외다.
 *
 * <p>업무 거절({@link ContractOcrException})이 아니다. HTTP 경로에서는 처리기가 없어 내부 오류(500)가 되고, 자동 등록에서는
 * 거절로 분류하지 않고 재시도한다. storage·action outbox가 실패한 예외의 단순 클래스 이름과 메시지를 {@code last_error_code}와
 * 로그에 남기므로 사용자 경로(core)의 같은 실패와 클래스 이름·메시지(실패 유형 이름)를 똑같이 둔다.
 */
@Getter
public class ContractDraftArtifactInvalidException extends RuntimeException {

    private final ContractOcrFailureType failureType;

    public ContractDraftArtifactInvalidException(ContractOcrFailureType failureType) {
        super(failureType.name());
        this.failureType = failureType;
    }

    public ContractDraftArtifactInvalidException(ContractOcrFailureType failureType, Throwable cause) {
        super(failureType.name(), cause);
        this.failureType = failureType;
    }
}
