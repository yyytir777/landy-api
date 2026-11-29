package com.landy.contractocr.application.dto;

import com.landy.contractocr.domain.type.ContractOcrLegacyActionType;

/**
 * 선점한 이전 후속 액션 한 건의 스냅샷이다.
 *
 * <p>선점 트랜잭션이 끝난 뒤 실제 작업이 이어지므로 엔티티를 들고 나가지 않고 필요한 값만 복사한다.
 * 결과를 기록할 때 {@code id}로 행을 다시 잠근다.
 */
public record ContractOcrLegacyActionMessage(
        Long id, ContractOcrLegacyActionType type, String payload, int previousAttempts) {}
