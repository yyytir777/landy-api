package com.landy.batch.notification.infra.batch.dailydispatchaudit;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.notification.implementation.send.NotificationOutboxAudit;
import com.landy.batch.rental.alimtalk.implementation.AlimtalkOutboxAudit;

/**
 * 그날의 발송 창이 모두 닫힌 뒤, 끝나지 않은 채 남은 발송이 있는지 한 번만 판정한다.
 *
 * <p>각 발송 Job은 "이번 실행이 실패시킨 건"만 본다. 재시도하라고 남긴 건을 그 시점에 잔여로 세면 스스로 낫는
 * 일로 운영 알림이 나가기 때문이다. 알림톡 마감(08:55)과 알림 재시작(09:10)이 모두 지난 뒤인 여기서만
 * 최종 상태를 본다.
 *
 * <p>고치지 않는다. 읽고 세서 보고만 한다. 알림은 어드민 requeue + 재발송, 알림톡은 어드민 수동 종결이
 * 조치이며 둘 다 사람이 판단한다. 알림톡의 자동 재전송은 유료 메시지의 이중 과금이다.
 *
 * <p>두 도메인을 함께 보지만 각자의 판정은 각자가 소유한다. 이 tasklet은 개수만 받아 합친다. {@code infra}에
 * 있어 bounded context 슬라이스 규칙의 대상이 아니므로, 양쪽 application을 불러도 컨텍스트 간 간선이 생기지
 * 않는다.
 */
@Slf4j
@RequiredArgsConstructor
public class DailyDispatchAuditTasklet implements Tasklet {

    public static final String DAILY_DISPATCH_AUDIT_TASKLET_NAME = "dailyDispatchAuditTasklet";
    static final String COMPLETED_WITH_UNRESOLVED_DISPATCHES = "COMPLETED_WITH_UNRESOLVED_DISPATCHES";

    private final NotificationOutboxAudit notificationOutboxAudit;
    private final AlimtalkOutboxAudit alimtalkOutboxAudit;
    private final Clock clock;
    private final Duration staleAfter;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        // 방금 만들어져 아직 발송 중인 행을 잔여로 세지 않는다. 결제 감지 푸시나 임대인의 미납 알림톡은
        // 하루 중 아무 때나 생기므로, 이 실행 직전에 시작된 건은 아직 판정할 수 없다.
        LocalDateTime before = LocalDateTime.now(clock).minus(staleAfter);
        long notifications = notificationOutboxAudit.countUnresolvedBefore(before);
        long alimtalks = alimtalkOutboxAudit.countUnresolvedBefore(before);
        log.info(
                "일일 발송 점검: before={}, unresolvedNotifications={}, unresolvedAlimtalks={}",
                before,
                notifications,
                alimtalks);

        if (notifications > 0 || alimtalks > 0) {
            // error 로그는 여기서 남기지 않는다. Job이 실패로 끝나면 BatchJobOutcomeListener가 이 설명을
            // 그대로 Sentry 이벤트에 실어 보내므로, 직접 남기면 같은 사건이 두 번 올라간다.
            contribution.setExitStatus(new ExitStatus(
                    COMPLETED_WITH_UNRESOLVED_DISPATCHES,
                    "unresolvedNotifications=" + notifications + ", unresolvedAlimtalks=" + alimtalks));
        }
        return RepeatStatus.FINISHED;
    }
}
