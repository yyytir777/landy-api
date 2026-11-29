package com.landy.core.rental.alimtalk.infra;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.rental.alimtalk.application.TenantAlimtalkRequestedEvent;
import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;
import com.landy.core.rental.alimtalk.implementation.TenantAlimtalkManager;
import com.landy.core.rental.alimtalk.implementation.send.AlimtalkDispatcher;

/**
 * 임대인의 발송 요청이 커밋된 직후 제출을 시작한다.
 *
 * <p>요청 행은 이미 커밋돼 있으므로 여기서 실패해도 이력은 남는다. 다만 자동 회수는 하지 않는다. 회수는 곧
 * 재전송이고, 어느 시점에 죽었는지 모르는 상태에서의 재전송은 이중 발송이 된다. 임대인은 미리보기의 최근 발송과
 * 어드민 이력에서 결과를 확인한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantAlimtalkRequestedListener {

    private final AlimtalkDispatcher alimtalkDispatcher;
    private final TenantAlimtalkManager tenantAlimtalkManager;
    private final AlimtalkRecorder alimtalkRecorder;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handle(TenantAlimtalkRequestedEvent event) {
        try {
            if (!tenantAlimtalkManager.isConfirmedMessageStillSendable(event.message())) {
                alimtalkRecorder.cancelReady(event.alimtalkOutboxEventId());
                return;
            }
            AlimtalkSubmission submission = alimtalkDispatcher.dispatch(event.alimtalkOutboxEventId(), event.message());
            if (submission.status() != AlimtalkStatus.SENT) {
                // 자동 재전송을 하지 않는 유료 메시지라, 운영자가 알고 판단해야 한다.
                // 납부일 배치가 같은 상황을 error로 올리는 것과 같은 기준이다.
                log.error(
                        "미납 알림톡 제출 미완료: alimtalkOutboxEventId={}, tenantId={}, type={}, status={}, providerCode={}",
                        event.alimtalkOutboxEventId(),
                        event.message().tenantId(),
                        event.message().type(),
                        submission.status(),
                        submission.providerCode());
            }
        } catch (RuntimeException exception) {
            log.error("알림톡 발송 처리 실패: alimtalkOutboxEventId={}", event.alimtalkOutboxEventId(), exception);
        }
    }
}
