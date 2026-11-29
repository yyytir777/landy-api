package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.domain.entity.ContractOcrIdempotencyReceipt;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrIdempotencyReceiptRepository;

/**
 * 영수증 선점과 재생을 각각 하나의 트랜잭션으로 처리한다. 사용자 앱 요청과 같은 영수증 행을 쓰므로 만료(UTC 벽시계 24시간)·
 * 삭제 표시(KST 감사 시각)·재생 판정을 사용자 경로(core)와 같게 둔다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다. 특히
 * {@link #claimAndRun}이 유일 키 충돌로 실패하면 그 트랜잭션은 롤백돼야 하고 재생은 <b>새 트랜잭션</b>에서 읽어야 하므로
 * {@link ContractOcrIdempotencyExecutor}가 둘을 순서대로 부른다. 호출자가 넘긴 작업은 선점과 같은 트랜잭션에서 실행되어, 작업이
 * 실패하면 영수증도 함께 롤백돼 같은 키로 다시 시도할 수 있다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrIdempotencyReceiptStore {

    private static final Duration RECEIPT_TTL = Duration.ofHours(24);

    private final ContractOcrIdempotencyReceiptRepository contractOcrIdempotencyReceiptRepository;
    private final ContractOcrMetrics contractOcrMetrics;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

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
        Optional<ContractOcrIdempotencyReceipt> existing = currentReceipt(scope, userId, keyHash);
        if (existing.isPresent()) {
            UUID existingResourceId = replay(existing.get(), payloadHash);
            return replay.apply(existingResourceId);
        }
        try {
            ContractOcrIdempotencyReceipt receipt = ContractOcrIdempotencyReceipt.create(
                    scope,
                    userId,
                    resourceId,
                    keyHash,
                    payloadHash,
                    resourceId,
                    clock.instant().plus(RECEIPT_TTL));
            contractOcrIdempotencyReceiptRepository.saveAndFlush(receipt);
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
        ContractOcrIdempotencyReceipt receipt = contractOcrIdempotencyReceiptRepository
                .findCurrentForUpdate(scope, userId, keyHash)
                .orElseThrow(() -> cause);
        UUID resourceId = replay(receipt, payloadHash);
        return replay.apply(resourceId);
    }

    /** UTC 만료 시각으로 대상 수를 제한해 조회하고 contract-ocr 감사 시각(KST)으로 삭제 표시한다. scope와 무관하다. */
    @Transactional
    public int deleteExpired(int batchSize) {
        // expires_at은 UTC 벽시계 계약 컬럼이고, deleted_at은 애플리케이션 Clock(KST)의 감사 시각이다.
        LocalDateTime expiresAtCutoff = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        List<ContractOcrIdempotencyReceipt> expired =
                contractOcrIdempotencyReceiptRepository.findExpired(expiresAtCutoff, PageRequest.of(0, batchSize));
        expired.forEach(receipt -> receipt.markDeleted(deletedAt));
        return expired.size();
    }

    /** 현재 키의 영수증을 잠그고 만료 기록은 먼저 삭제 반영해 같은 키를 다시 선점할 수 있게 한다. */
    private Optional<ContractOcrIdempotencyReceipt> currentReceipt(String scope, Long userId, String keyHash) {
        Optional<ContractOcrIdempotencyReceipt> existing =
                contractOcrIdempotencyReceiptRepository.findCurrentForUpdate(scope, userId, keyHash);
        if (existing.isPresent() && existing.get().isExpired(clock.instant())) {
            existing.get().markDeleted(LocalDateTime.now(clock));
            contractOcrIdempotencyReceiptRepository.flush();
            return Optional.empty();
        }
        return existing;
    }

    /** 영수증의 payload 일치를 확인해 리소스 식별자를 얻고 재생 또는 충돌 지표를 남긴다. */
    private UUID replay(ContractOcrIdempotencyReceipt receipt, String payloadHash) {
        try {
            UUID resourceId = receipt.replay(payloadHash);
            contractOcrMetrics.recordIdempotencyReplay();
            return resourceId;
        } catch (ContractOcrException exception) {
            if (exception.getErrorCode() == ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT) {
                contractOcrMetrics.recordIdempotencyConflict();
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
