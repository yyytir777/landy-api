package com.landy.batch.notification.infra.batch.dailynotification;

import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_GENERATION_STEP_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_JOB_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;

import com.landy.batch.notification.application.DailyNotificationGenerator;
import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;

@ExtendWith(MockitoExtension.class)
class DailyNotificationOutboxWriterTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 8, 31);

    @Mock
    private DailyNotificationGenerator notificationGenerator;

    @ParameterizedTest
    @MethodSource("writeFailures")
    void keepsSavingTheRestOfTheChunkWhenOneUserFails(RuntimeException failure) {
        failFor(userId -> userId == 2L, failure);
        DailyNotificationOutboxWriter writer = writer();

        writer.write(Chunk.of(prepared(1L), prepared(2L), prepared(3L)));

        // 실패한 사용자 때문에 같은 chunk의 나머지가 취소되지 않는다. Batch skip이 아니라 여기서 잡는다.
        verify(notificationGenerator).createPrepared(prepared(1L));
        verify(notificationGenerator).createPrepared(prepared(3L));
        assertThat(writer.afterStep(newStepExecution()).getExitDescription())
                .contains("failedUsers=1", "writeFailedUsers=1", "failedUserIdSample=[2]");
    }

    @Test
    void reportsPreparationAndWriteFailuresWithoutCountingTheSameUserTwice() {
        failFor(userId -> userId == 1L || userId == 3L, new DataIntegrityViolationException("constraint violated"));
        DailyNotificationOutboxWriter writer = writer();

        writer.write(Chunk.of(
                new PreparedDailyNotificationUser(1L, TARGET_DATE, Map.of(), true, Set.of(10L)),
                prepared(3L),
                PreparedDailyNotificationUser.failed(4L, TARGET_DATE)));

        assertThat(writer.afterStep(newStepExecution()).getExitDescription())
                .contains(
                        "failedUsers=3",
                        "preparationFailedUsers=2",
                        "writeFailedUsers=2",
                        "failedUserIdSample=[1, 3, 4]",
                        "preparationFailedTenants=1",
                        "preparationFailedTenantIdSample=[10]");
        StepExecution failedStep = newStepExecution();
        failedStep.setStatus(BatchStatus.FAILED);
        assertThat(writer.afterStep(failedStep)).isNull();
    }

    private static Stream<RuntimeException> writeFailures() {
        return Stream.of(
                new DataIntegrityViolationException("constraint violated"),
                new DataAccessResourceFailureException("connection lost"),
                new IllegalStateException("unexpected notification write failure"));
    }

    /** 사용자 단위 실패를 흉내 낸다. 인자 일치로 스텁하면 strict stub이 미일치 호출 자체를 예외로 만든다. */
    private void failFor(Predicate<Long> failing, RuntimeException failure) {
        given(notificationGenerator.createPrepared(any())).willAnswer(invocation -> {
            PreparedDailyNotificationUser item = invocation.getArgument(0);
            if (failing.test(item.userId())) {
                throw failure;
            }
            return 1;
        });
    }

    private static PreparedDailyNotificationUser prepared(Long userId) {
        return new PreparedDailyNotificationUser(userId, TARGET_DATE, Map.of(), false);
    }

    private DailyNotificationOutboxWriter writer() {
        return new DailyNotificationOutboxWriter(notificationGenerator, TARGET_DATE);
    }

    private StepExecution newStepExecution() {
        JobInstance jobInstance = new JobInstance(1L, DAILY_NOTIFICATION_JOB_NAME);
        JobExecution jobExecution = new JobExecution(1L, jobInstance, new JobParameters());
        StepExecution stepExecution = new StepExecution(1L, DAILY_NOTIFICATION_GENERATION_STEP_NAME, jobExecution);
        stepExecution.setStatus(BatchStatus.COMPLETED);
        return stepExecution;
    }
}
