package com.landy.contractocr.implementation;

import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.implementation.ContractOcrIdempotencyReceiptStore.ConcurrentReceiptException;

/**
 * 계약서 mutation의 영수증 선점과 동시 요청 재생을 공통 처리한다. 관리자 재시도는 사용자 앱 재시도와 같은 scope의 영수증을 쓴다.
 *
 * <p>트랜잭션은 {@link ContractOcrIdempotencyReceiptStore}가 소유한다. 여기서는 선점이 유일 키 충돌로 실패했을 때 <b>그
 * 트랜잭션이 롤백된 뒤</b> 새 트랜잭션으로 재생하는 순서만 맡는다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrIdempotencyExecutor {

    private final ContractOcrRequestHasher contractOcrRequestHasher;
    private final ContractOcrIdempotencyReceiptStore contractOcrIdempotencyReceiptStore;

    /** 요청 선점과 업무 실행을 묶고, 동시 선점 충돌은 실패 트랜잭션이 끝난 후 별도 조회로 재생한다. */
    public <T> T execute(
            String scope,
            Long userId,
            String idempotencyKey,
            String payloadHash,
            UUID resourceId,
            Supplier<T> action,
            Function<UUID, T> replay) {
        String keyHash = contractOcrRequestHasher.hashIdempotencyKey(idempotencyKey);
        try {
            return contractOcrIdempotencyReceiptStore.claimAndRun(
                    scope, userId, keyHash, payloadHash, resourceId, action, replay);
        } catch (ConcurrentReceiptException exception) {
            return contractOcrIdempotencyReceiptStore.replayConcurrent(
                    scope, userId, keyHash, payloadHash, replay, exception);
        }
    }

    /** 회수 실행의 한 묶음 안에서 만료 영수증을 정리해 멱등 기록이 계속 누적되지 않게 한다. */
    public int deleteExpired(int batchSize) {
        return contractOcrIdempotencyReceiptStore.deleteExpired(batchSize);
    }
}
