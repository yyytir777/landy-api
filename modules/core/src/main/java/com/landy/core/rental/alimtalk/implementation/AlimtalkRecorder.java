package com.landy.core.rental.alimtalk.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkOutboxEventRepository;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkRepository;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;

/**
 * 알림톡 이력과 제출 시도를 각자 짧은 트랜잭션으로 커밋한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * 호출자는 공급자 호출 <b>전후</b>로 이 메서드들을 부르고, 그 사이 구간에는 트랜잭션이 없다. 왕복 내내 DB
 * 커넥션을 붙들지 않기 위해서다.
 *
 * <p>전파는 기본값(REQUIRED)이다. 호출자가 이미 트랜잭션을 열고 있으면 합류해 커밋이 미뤄지므로, "제출 전에 반드시
 * 커밋"이 필요한 경로는 트랜잭션 밖에서 불러야 한다. 납부일 배치가 그렇게 부르고 그 순서는
 * {@code DueAlimtalkGenerationDispatchIntegrationTest}가 지킨다. 임대인 요청은 요청 트랜잭션에 합류하며, 제출은
 * 그 커밋 뒤의 이벤트 리스너가 맡는다.
 */
@Component
@RequiredArgsConstructor
public class AlimtalkRecorder {

    private final AlimtalkRepository alimtalkRepository;
    private final AlimtalkOutboxEventRepository alimtalkOutboxEventRepository;
    private final Clock clock;
    private final UsageAllowanceManager usageAllowanceManager;

    /**
     * 이력과 첫 시도(READY)를 함께 저장하고 저장된 시도를 돌려준다. 같은 날짜·수신자의 중복은 유니크 제약이 막는다.
     *
     * <p>제약 위반은 그대로 올린다. 임대인 요청은 이미 보낸 것으로 응답하고, 배치는 정상 제외로 센다.
     */
    @Transactional
    public AlimtalkOutboxEvent recordRequest(Alimtalk alimtalk) {
        usageAllowanceManager.lockAccount(alimtalk.getUserId());
        Alimtalk saved = alimtalkRepository.saveAndFlush(alimtalk);
        usageAllowanceManager.reserve(
                saved.getUserId(), UsageFeature.ALIMTALK, saved.getAlimtalkId().toString());
        AlimtalkOutboxEvent readyOutbox = AlimtalkOutboxEvent.ready(saved.getAlimtalkId());
        return alimtalkOutboxEventRepository.saveAndFlush(readyOutbox);
    }

    /**
     * READY를 획득하고 실제 제출할 회차·금액과 PENDING을 함께 커밋한다.
     *
     * <p>생성 뒤 납부액이 바뀌어도 이력에는 실제로 안내한 금액이 남아야 한다. 이미 제출한 시도는 상태를 덮거나
     * 재전송하지 않으며, 호출자가 이 반환값을 확인한 뒤에만 외부 공급자를 호출한다.
     */
    @Transactional
    public boolean markSubmitted(Long alimtalkOutboxEventId, YearMonth billingMonth, long amount) {
        Alimtalk lockedAlimtalk = lockOwner(alimtalkOutboxEventId);
        if (!usageAllowanceManager.canSubmit(
                lockedAlimtalk.getUserId(),
                UsageFeature.ALIMTALK,
                lockedAlimtalk.getAlimtalkId().toString())) {
            cancelReady(alimtalkOutboxEventId);
            return false;
        }
        if (alimtalkOutboxEventRepository.claimReady(alimtalkOutboxEventId, LocalDateTime.now(clock)) == 0) {
            return false;
        }
        AlimtalkOutboxEvent outbox =
                alimtalkOutboxEventRepository.findById(alimtalkOutboxEventId).orElseThrow();
        Alimtalk alimtalk = alimtalkRepository.findById(outbox.getAlimtalkId()).orElseThrow();
        if (alimtalk.getDeletedAt() != null) {
            throw new IllegalStateException("삭제된 알림톡은 제출할 수 없습니다.");
        }
        alimtalk.recordSubmission(billingMonth, amount);
        return true;
    }

    /** 확인 뒤 달라진 고지서는 공급자 제출 없이 READY에서 종결해 원래 확인 내용과 다른 발송을 막는다. */
    @Transactional
    public void cancelReady(Long alimtalkOutboxEventId) {
        Alimtalk alimtalk = lockOwner(alimtalkOutboxEventId);
        int changed = alimtalkOutboxEventRepository.cancelReady(alimtalkOutboxEventId, LocalDateTime.now(clock));
        if (changed > 0)
            usageAllowanceManager.settle(
                    alimtalk.getUserId(),
                    UsageFeature.ALIMTALK,
                    alimtalk.getAlimtalkId().toString(),
                    false);
    }

    /** 접수 시도의 종결 결과를 아직 PENDING인 발송에만 반영한다. 접수 여부 불명도 포함하며, 늦은 결과가 운영자의 종결이나 탈퇴 삭제를 되돌리지 않도록 조건부 갱신한다. */
    @Transactional
    public void finish(Long alimtalkOutboxEventId, AlimtalkSubmission submission) {
        // 공급자 응답이 늦게 돌아와도 운영자가 닫은 결과나 탈퇴 soft delete를 되돌리지 않는다.
        // 엔티티 조회 뒤 dirty checking으로 저장하면 그 사이의 종결·탈퇴를 오래된 값으로 덮어쓸 수 있다.
        if (!submission.status().isTerminal()) {
            throw new IllegalArgumentException("공급자 결과는 최종 상태여야 합니다.");
        }
        Alimtalk alimtalk = lockOwner(alimtalkOutboxEventId);
        int changed = alimtalkOutboxEventRepository.finishPending(
                alimtalkOutboxEventId,
                submission.status(),
                submission.messageId(),
                submission.providerCode(),
                LocalDateTime.now(clock));
        if (changed > 0 && submission.status() != AlimtalkStatus.UNKNOWN) {
            usageAllowanceManager.settle(
                    alimtalk.getUserId(),
                    UsageFeature.ALIMTALK,
                    alimtalk.getAlimtalkId().toString(),
                    submission.status() == AlimtalkStatus.SENT);
        }
    }

    /** 외부 결과 적용도 요청·관리자·탈퇴와 동일하게 사용자 행을 먼저 잠근다. */
    private Alimtalk lockOwner(Long outboxId) {
        AlimtalkOutboxEvent outbox =
                alimtalkOutboxEventRepository.findById(outboxId).orElseThrow();
        Alimtalk alimtalk = alimtalkRepository.findById(outbox.getAlimtalkId()).orElseThrow();
        usageAllowanceManager.lockForSettlement(alimtalk.getUserId());
        return alimtalk;
    }
}
