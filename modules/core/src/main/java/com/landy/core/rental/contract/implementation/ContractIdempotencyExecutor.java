package com.landy.core.rental.contract.implementation;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.implementation.ContractIdempotencyReceiptStore.ConcurrentReceiptException;

/**
 * 계약서 공개 mutation의 receipt 선점과 동시 요청 replay를 공통 처리한다.
 *
 * <p>트랜잭션은 {@link ContractIdempotencyReceiptStore}가 소유한다. 여기서는 선점이 유니크 충돌로 실패했을 때
 * <b>그 트랜잭션이 롤백된 뒤</b> 새 트랜잭션으로 replay하는 순서만 맡는다.
 */
@Component
@RequiredArgsConstructor
public class ContractIdempotencyExecutor {

    private final ContractRequestHasher contractRequestHasher;
    private final ContractIdempotencyReceiptStore contractIdempotencyReceiptStore;

    /** 비용이 드는 외부 검증 전에 동일 요청의 기존 영수증을 확인해 현재 리소스를 재생한다. */
    public <T> Optional<T> replayIfPresent(
            String scope, Long userId, String idempotencyKey, String payloadHash, Function<UUID, T> replay) {
        String keyHash = contractRequestHasher.hashIdempotencyKey(idempotencyKey);
        return contractIdempotencyReceiptStore.replayIfPresent(scope, userId, keyHash, payloadHash, replay);
    }

    /** 요청 선점과 업무 실행을 묶고, 동시 선점 충돌은 실패 트랜잭션이 끝난 후 별도 조회로 재생한다. */
    public <T> T execute(
            String scope,
            Long userId,
            String idempotencyKey,
            String payloadHash,
            UUID resourceId,
            Supplier<T> action,
            Function<UUID, T> replay) {
        String keyHash = contractRequestHasher.hashIdempotencyKey(idempotencyKey);
        try {
            return contractIdempotencyReceiptStore.claimAndRun(
                    scope, userId, keyHash, payloadHash, resourceId, action, replay);
        } catch (ConcurrentReceiptException exception) {
            return contractIdempotencyReceiptStore.replayConcurrent(
                    scope, userId, keyHash, payloadHash, replay, exception);
        }
    }

    /** 복구 실행의 한 묶음 안에서 만료 영수증을 정리해 멱등 기록이 계속 누적되지 않게 한다. */
    public int deleteExpired(int batchSize) {
        return contractIdempotencyReceiptStore.deleteExpired(batchSize);
    }
}
