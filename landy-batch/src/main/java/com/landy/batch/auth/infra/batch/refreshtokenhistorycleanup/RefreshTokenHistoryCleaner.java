package com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup;

import java.time.LocalDateTime;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.batch.auth.infra.batch.persistence.RefreshTokenHistoryCleanupRepository;

/**
 * refresh token 이력 정리의 묶음별 독립 트랜잭션을 소유한다. Step은 resourceless transaction으로 돌기 때문에 Tasklet이 별도
 * 프록시 빈인 이 객체를 호출해야 repeat마다 삭제가 커밋되고, 실패한 실행도 다음 실행에서 멱등하게 이어받는다.
 */
@Component
@RequiredArgsConstructor
public class RefreshTokenHistoryCleaner {

    private final RefreshTokenHistoryCleanupRepository refreshTokenHistoryCleanupRepository;

    /** 고정된 만료 기준 이전 row를 active/deleted 상태와 무관하게 작은 독립 트랜잭션으로 물리 삭제한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int deleteExpiredTokens(LocalDateTime expiredBefore, int batchSize) {
        if (batchSize <= 0) {
            return 0;
        }
        return refreshTokenHistoryCleanupRepository.hardDeleteExpiredTokenBatch(expiredBefore, batchSize);
    }

    /**
     * 정리 기준 이하의 만료 토큰이 더 남아 있는지 확인해 배치 종료 여부를 결정하게 한다.
     */
    @Transactional(readOnly = true)
    public boolean hasExpiredTokens(LocalDateTime expiredBefore) {
        return refreshTokenHistoryCleanupRepository.existsByExpiresAtLessThanEqual(expiredBefore);
    }
}
