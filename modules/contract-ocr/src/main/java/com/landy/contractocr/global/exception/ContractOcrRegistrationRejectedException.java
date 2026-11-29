package com.landy.contractocr.global.exception;

import lombok.Getter;

/**
 * 이전 자동 등록에서 임차인 등록 포트가 업무 규칙으로 등록을 거절했다는 신호다. 거절 사유는 등록을 거절한 오류 코드의 상수
 * 이름이며 운영 경고에 그대로 실린다.
 *
 * <p>사용자 경로가 업무 오류로 거절하던 모든 경우(임차인·건물·납부 검증, 요청 형식, 등록 상태·멱등 충돌, 초안 값, 문서 없음 등)를
 * 등록 포트 구현이 이 예외나 {@link ContractOcrException}으로 알린다. 저장소 장애처럼 다시 시도하면 성공할 수 있는 실패는
 * 이 예외로 바꾸지 않고 그대로 던져 action outbox가 재시도하게 한다.
 */
@Getter
public class ContractOcrRegistrationRejectedException extends RuntimeException {

    private final String reason;

    public ContractOcrRegistrationRejectedException(String reason, Throwable cause) {
        super(reason, cause);
        this.reason = reason;
    }
}
