package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractIdempotencyReceipt;
import com.landy.core.rental.contract.infra.persistence.ContractIdempotencyReceiptRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * receipt 선점과 replay를 각각 하나의 트랜잭션으로 처리한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * 특히 {@link #claimAndRun}이 유니크 충돌로 실패하면 그 트랜잭션은 롤백돼야 하고, replay는 <b>새 트랜잭션</b>에서
 * 읽어야 한다. 한 메서드 안에서는 표현할 수 없는 경계라 {@link ContractIdempotencyExecutor}가 둘을 순서대로
 * 부른다.
 *
 * <p>호출자가 넘긴 작업은 선점과 같은 트랜잭션에서 실행된다. 작업이 실패하면 receipt도 함께 롤백돼야 같은 키로
 * 다시 시도할 수 있기 때문이다.
 */
@Component
@RequiredArgsConstructor
public class ContractIdempotencyReceiptStore {

    private static final Duration RECEIPT_TTL = Duration.ofHours(24);

    private final ContractIdempotencyReceiptRepository contractIdempotencyReceiptRepository;
    private final ContractMetrics contractMetrics;
    private final Clock clock;

    /** 유효한 영수증이 있으면 요청 내용 일치를 검증하고 저장된 리소스의 현재 결과를 반환한다. */
    @Transactional
    public <T> Optional<T> replayIfPresent(
            String scope, Long userId, String keyHash, String payloadHash, Function<UUID, T> replay) {
        Optional<ContractIdempotencyReceipt> existing = currentReceipt(scope, userId, keyHash);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        UUID resourceId = replay(existing.get(), payloadHash);
        T replayedResult = replay.apply(resourceId);
        return Optional.of(replayedResult);
    }

    /** 선점에 성공하면 작업을 같은 트랜잭션에서 실행한다. 다른 요청이 먼저 선점했으면 예외로 알린다. */
    @Transactional
    public <T> T claimAndRun(
            String scope,
            Long userId,
            String keyHash,
            String payloadHash,
            UUID resourceId,
            Supplier<T> action,
            Function<UUID, T> replay) {
        Optional<ContractIdempotencyReceipt> existing = currentReceipt(scope, userId, keyHash);
        if (existing.isPresent()) {
            UUID existingResourceId = replay(existing.get(), payloadHash);
            return replay.apply(existingResourceId);
        }
        try {
            ContractIdempotencyReceipt receipt = ContractIdempotencyReceipt.create(
                    scope,
                    userId,
                    resourceId,
                    keyHash,
                    payloadHash,
                    resourceId,
                    clock.instant().plus(RECEIPT_TTL));
            contractIdempotencyReceiptRepository.saveAndFlush(receipt);
        } catch (DataIntegrityViolationException exception) {
            throw new ConcurrentReceiptException(exception);
        }
        return action.get();
    }

    /** 앞선 트랜잭션이 롤백된 뒤, 먼저 선점한 요청의 결과를 새 트랜잭션에서 읽는다. */
    @Transactional
    public <T> T replayConcurrent(
            String scope,
            Long userId,
            String keyHash,
            String payloadHash,
            Function<UUID, T> replay,
            RuntimeException cause) {
        ContractIdempotencyReceipt receipt = contractIdempotencyReceiptRepository
                .findCurrentForUpdate(scope, userId, keyHash)
                .orElseThrow(() -> cause);
        UUID resourceId = replay(receipt, payloadHash);
        return replay.apply(resourceId);
    }

    /** UTC 만료 시각으로 대상 수를 제한해 조회하고 애플리케이션 감사 시각으로 삭제 표시한다. */
    @Transactional
    public int deleteExpired(int batchSize) {
        // expires_at은 UTC 벽시계 계약 컬럼이고, deleted_at은 애플리케이션 Clock(KST)의 감사 시각이다.
        LocalDateTime expiresAtCutoff = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        List<ContractIdempotencyReceipt> expired =
                contractIdempotencyReceiptRepository.findExpired(expiresAtCutoff, PageRequest.of(0, batchSize));
        expired.forEach(receipt -> receipt.markDeleted(deletedAt));
        return expired.size();
    }

    /** 현재 키의 영수증을 잠그고 만료 기록은 먼저 삭제 반영해 같은 키를 다시 선점할 수 있게 한다. */
    private Optional<ContractIdempotencyReceipt> currentReceipt(String scope, Long userId, String keyHash) {
        Optional<ContractIdempotencyReceipt> existing =
                contractIdempotencyReceiptRepository.findCurrentForUpdate(scope, userId, keyHash);
        if (existing.isPresent() && existing.get().isExpired(clock.instant())) {
            existing.get().markDeleted(LocalDateTime.now(clock));
            contractIdempotencyReceiptRepository.flush();
            return Optional.empty();
        }
        return existing;
    }

    /** 영수증의 payload 일치를 확인해 리소스 식별자를 얻고 재생 또는 충돌 지표를 남긴다. */
    private UUID replay(ContractIdempotencyReceipt receipt, String payloadHash) {
        try {
            UUID resourceId = receipt.replay(payloadHash);
            contractMetrics.recordIdempotencyReplay();
            return resourceId;
        } catch (BusinessException exception) {
            if (exception.getErrorCode() == ErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT) {
                contractMetrics.recordIdempotencyConflict();
            }
            throw exception;
        }
    }

    /** 같은 키를 다른 요청이 먼저 선점했다는 신호다. 선점 트랜잭션을 롤백시키려고 예외로 올린다. */
    static final class ConcurrentReceiptException extends RuntimeException {

        ConcurrentReceiptException(Throwable cause) {
            super(cause);
        }
    }
}
