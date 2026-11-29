package com.landy.batch.rental.alimtalk.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.batch.rental.alimtalk.infra.batch.persistence.DueAlimtalkOutboxRepository;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkOutboxEventRepository;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkRepository;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;

/**
 * 납부일 발송 Step이 제출하지 않기로 한 시도를 짧은 트랜잭션으로 종료한다.
 *
 * <p>별도 빈인 이유는 호출자인 후보 발송 단계가 트랜잭션 밖에서 공급자를 부르기 때문이다. 같은 클래스 안에서 부르면
 * 프록시를 타지 않아 {@code @Transactional}이 무시된다.
 */
@Component
@RequiredArgsConstructor
public class DueAlimtalkOutboxRecorder {

    private final DueAlimtalkOutboxRepository dueAlimtalkOutboxRepository;
    private final AlimtalkOutboxEventRepository alimtalkOutboxEventRepository;
    private final AlimtalkRepository alimtalkRepository;
    private final UsageAllowanceManager usageAllowanceManager;
    private final Clock clock;

    /**
     * 시각 경과나 자격 소멸로 제출하지 않을 건을 종료한다. READY만 변경해 제출 중인 시도를 보호한다.
     *
     * <p>제출하지 않은 요청이므로 생성 단계가 예약한 무료 횟수를 같은 트랜잭션에서 한 번 반환한다. core의 미제출 취소와
     * 같이 사용자 행을 먼저 잠근 뒤 종료해, 동시에 도착한 관리자 종결이나 다른 정산과 잠금 순서가 엇갈리지 않게 한다.
     */
    @Transactional
    public boolean discardReady(Long alimtalkOutboxEventId, String providerCode) {
        Alimtalk owner = alimtalkOutboxEventRepository
                .findById(alimtalkOutboxEventId)
                .flatMap(outbox -> alimtalkRepository.findById(outbox.getAlimtalkId()))
                .orElse(null);
        if (owner != null) {
            usageAllowanceManager.lockForSettlement(owner.getUserId());
        }
        boolean discarded =
                dueAlimtalkOutboxRepository.discardReady(alimtalkOutboxEventId, providerCode, LocalDateTime.now(clock))
                        > 0;
        if (discarded && owner != null) {
            usageAllowanceManager.settle(
                    owner.getUserId(),
                    UsageFeature.ALIMTALK,
                    owner.getAlimtalkId().toString(),
                    false);
        }
        return discarded;
    }
}
