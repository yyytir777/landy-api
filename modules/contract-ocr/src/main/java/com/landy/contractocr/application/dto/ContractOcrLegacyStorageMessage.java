package com.landy.contractocr.application.dto;

/**
 * 선점한 이전 attempt 보존 작업 한 건의 스냅샷이다.
 *
 * <p>S3 작업이 선점 트랜잭션 밖에서 이어지므로 엔티티를 들고 나가지 않고 필요한 값만 복사한다.
 */
public record ContractOcrLegacyStorageMessage(Long id, String payload, int previousAttempts) {}
