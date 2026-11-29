package com.landy.batch.notification.infra.batch.dailydispatchaudit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.StepExecution;

import com.landy.batch.notification.implementation.send.NotificationOutboxAudit;
import com.landy.batch.rental.alimtalk.implementation.AlimtalkOutboxAudit;

@ExtendWith(MockitoExtension.class)
@DisplayName("일일 발송 점검 tasklet")
class DailyDispatchAuditTaskletTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final Instant TEN_AM =
            LocalDateTime.of(2026, 9, 22, 10, 0).atZone(ZONE).toInstant();
    private static final Duration STALE_AFTER = Duration.ofMinutes(30);

    @Mock
    private NotificationOutboxAudit notificationOutboxAudit;

    @Mock
    private AlimtalkOutboxAudit alimtalkOutboxAudit;

    @Test
    @DisplayName("남은 발송이 없으면 성공으로 끝낸다")
    void completesWhenNothingIsLeft() {
        // 기준 시각은 실행 시각(10:00) - staleAfter(30분) = 09:30이다. 결제 감지 푸시나 임대인의 미납 알림톡은
        // 하루 중 아무 때나 생겨 09:50에 시작된 건은 아직 진행 중일 수 있으므로 조회에서 빠진다.
        // strict stub이 다른 인자를 거부하므로 이 정확한 시각 스텁이 기준 시각 검증을 겸한다. any()로 느슨하게 바꾸지 않는다.
        given(notificationOutboxAudit.countUnresolvedBefore(LocalDateTime.of(2026, 9, 22, 9, 30)))
                .willReturn(0L);
        given(alimtalkOutboxAudit.countUnresolvedBefore(LocalDateTime.of(2026, 9, 22, 9, 30)))
                .willReturn(0L);
        StepContribution contribution = new StepContribution(stepExecution());

        tasklet().execute(contribution, null);

        assertThat(contribution.getExitStatus()).isEqualTo(ExitStatus.EXECUTING);
    }

    @Test
    @DisplayName("한쪽에만 남아도 실패로 남겨 운영 알림까지 올린다")
    void failsWhenEitherSideHasUnresolvedDispatches() {
        given(notificationOutboxAudit.countUnresolvedBefore(LocalDateTime.of(2026, 9, 22, 9, 30)))
                .willReturn(0L);
        // 임대인이 직접 보낸 미납 알림톡의 좌초는 어느 발송 Job도 보지 않는다. 여기가 유일한 신호다.
        given(alimtalkOutboxAudit.countUnresolvedBefore(LocalDateTime.of(2026, 9, 22, 9, 30)))
                .willReturn(2L);
        StepContribution contribution = new StepContribution(stepExecution());

        tasklet().execute(contribution, null);

        assertThat(contribution.getExitStatus().getExitCode())
                .isEqualTo(DailyDispatchAuditTasklet.COMPLETED_WITH_UNRESOLVED_DISPATCHES);
        // BatchJobOutcomeListener가 이 설명을 Sentry 이벤트에 그대로 싣는다.
        assertThat(contribution.getExitStatus().getExitDescription())
                .contains("unresolvedNotifications=0", "unresolvedAlimtalks=2");
    }

    private DailyDispatchAuditTasklet tasklet() {
        return new DailyDispatchAuditTasklet(
                notificationOutboxAudit, alimtalkOutboxAudit, Clock.fixed(TEN_AM, ZONE), STALE_AFTER);
    }

    private StepExecution stepExecution() {
        JobExecution jobExecution = new JobExecution(
                1L,
                new JobInstance(1L, DailyDispatchAuditJobConfig.DAILY_DISPATCH_AUDIT_JOB_NAME),
                new JobParameters());
        return new StepExecution(1L, DailyDispatchAuditJobConfig.DAILY_DISPATCH_AUDIT_STEP_NAME, jobExecution);
    }
}
