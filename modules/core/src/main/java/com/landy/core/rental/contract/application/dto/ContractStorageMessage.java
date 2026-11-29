package com.landy.core.rental.contract.application.dto;

import com.landy.core.rental.contract.domain.type.ContractStorageOperationType;

/**
 * 선점한 storage outbox 한 건의 스냅샷이다.
 *
 * <p>S3 작업이 선점 트랜잭션 밖에서 이어지므로 엔티티를 들고 나가지 않고 필요한 값만 복사한다.
 */
public record ContractStorageMessage(
        Long id, ContractStorageOperationType type, String payload, int previousAttempts) {}
