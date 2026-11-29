package com.landy.batch.notification.infra.batch.silentwakeup;

import java.time.LocalDate;

import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

import lombok.RequiredArgsConstructor;

import com.landy.batch.notification.implementation.device.SilentWakeupSender;

/** 날짜별 silent wakeup을 FCM 토픽에 한 번 요청하고 접수 message id를 실행 이력에 남긴다. */
@RequiredArgsConstructor
public class SilentWakeupTasklet implements Tasklet {

    public static final String SILENT_WAKEUP_TASKLET_NAME = "silentWakeupTasklet";
    public static final String MESSAGE_ID_CONTEXT_KEY = "silentWakeup.messageId";

    private final SilentWakeupSender silentWakeupSender;
    private final LocalDate targetDate;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        String messageId = silentWakeupSender.sendWakeup(targetDate);
        if (messageId == null || messageId.isBlank()) {
            throw new IllegalStateException("FCM이 silent wakeup message id를 반환하지 않았습니다: date=" + targetDate);
        }

        ExecutionContext stepExecutionContext = contribution.getStepExecution().getExecutionContext();
        stepExecutionContext.putString(MESSAGE_ID_CONTEXT_KEY, messageId);
        return RepeatStatus.FINISHED;
    }
}
