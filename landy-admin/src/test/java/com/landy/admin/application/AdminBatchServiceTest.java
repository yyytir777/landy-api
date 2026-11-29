package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import com.landy.admin.application.dto.AdminBatchExecutionDetailResponse;
import com.landy.admin.application.dto.AdminBatchExecutionListResponse;
import com.landy.admin.application.dto.AdminBatchScheduleListResponse;
import com.landy.admin.application.dto.AdminBatchScheduleSummary;
import com.landy.admin.application.dto.AdminBatchStepExecutionSummary;
import com.landy.admin.application.dto.AdminUpdateBatchScheduleCommand;
import com.landy.admin.application.readmodel.AdminBatchExecutionRow;
import com.landy.admin.application.readmodel.AdminBatchStepExecutionRow;
import com.landy.admin.domain.entity.AdminBatchSchedule;
import com.landy.admin.domain.type.AdminBatchScheduleKey;
import com.landy.admin.domain.type.AdminBatchStepKind;
import com.landy.admin.fixture.AdminBatchScheduleFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminBatchExecutionReader;
import com.landy.admin.implementation.AdminBatchScheduleManager;
import com.landy.admin.infra.persistence.AdminBatchExecutionQueryRepository;
import com.landy.admin.infra.persistence.AdminBatchScheduleRepository;

@ExtendWith(MockitoExtension.class)
@DisplayName("어드민 Batch 운영")
class AdminBatchServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-03T02:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final String JOB_NAME = "dailyNotificationJob";

    @Mock
    private AdminBatchExecutionQueryRepository executionQueryRepository;

    @Mock
    private AdminBatchScheduleRepository scheduleRepository;

    @Test
    void rejectsUnknownScheduleKey() {
        assertThatThrownBy(() -> service().updateSchedule("NOT_A_KEY", request("0 0 9 * * *")))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.BATCH_SCHEDULE_NOT_FOUND);
        verifyNoInteractions(scheduleRepository);
    }

    @Test
    void rejectsInvalidCronExpression() {
        given(scheduleRepository.findByScheduleKey(AdminBatchScheduleKey.DAILY_NOTIFICATION))
                .willReturn(Optional.of(schedule()));

        assertThatThrownBy(() -> service().updateSchedule("DAILY_NOTIFICATION", request("아홉시")))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.BATCH_CRON_INVALID);
    }

    @ParameterizedTest
    @CsvSource({"true, 2026-09-04T08:30", "false, "})
    @DisplayName("변경한 스케줄을 DB에 저장하고 활성일 때만 서비스 시간대 기준 다음 예상 실행 시각을 계산한다")
    void savesScheduleChangeAndPredictsNextExecutionOnlyWhenEnabled(boolean enabled, LocalDateTime expectedNext) {
        AdminBatchSchedule schedule = schedule();
        given(scheduleRepository.findByScheduleKey(AdminBatchScheduleKey.DAILY_NOTIFICATION))
                .willReturn(Optional.of(schedule));

        AdminBatchScheduleSummary response = service()
                .updateSchedule("DAILY_NOTIFICATION", new AdminUpdateBatchScheduleCommand("0 30 8 * * *", enabled));

        verify(scheduleRepository).save(schedule);
        assertThat(schedule.getCronExpression()).isEqualTo("0 30 8 * * *");
        assertThat(schedule.isEnabled()).isEqualTo(enabled);
        assertThat(response.cronExpression()).isEqualTo("0 30 8 * * *");
        assertThat(response.enabled()).isEqualTo(enabled);
        assertThat(response.nextExecutionAt()).isEqualTo(expectedNext);
    }

    @Test
    void executionPageCapsSizeAndKeepsStaleWarning() {
        LocalDateTime staleAt = LocalDateTime.now(systemZoneClock()).minusMinutes(10);
        given(executionQueryRepository.findPage(
                        null, null, null, null, null, 100, 100, Sort.by(Sort.Direction.DESC, "executionId")))
                .willReturn(List.of(row(11L, "STARTED", staleAt)));
        given(executionQueryRepository.count(null, null, null, null, null)).willReturn(101L);

        AdminBatchExecutionListResponse result =
                service().getExecutions(null, null, null, null, null, PageRequest.of(1, 300));

        assertThat(result.size()).isEqualTo(100);
        assertThat(result.page()).isEqualTo(1);
        assertThat(result.executions()).singleElement().satisfies(execution -> {
            assertThat(execution.stale()).isTrue();
        });
    }

    @Test
    void missingExecutionKeepsNotFoundError() {
        given(executionQueryRepository.findById(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service().getExecution(99L))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.BATCH_EXECUTION_NOT_FOUND);
    }

    @Test
    @DisplayName("배치 실행기 없이 저장된 스케줄의 cron으로 예상 실행 시각을 제공한다")
    void readsStoredSchedulesWithoutBatchRuntime() {
        given(scheduleRepository.findAllByScheduleKeyInOrderByScheduleKeyAsc(List.of(AdminBatchScheduleKey.values())))
                .willReturn(List.of(schedule()));

        AdminBatchScheduleListResponse response = service().getSchedules();

        assertThat(response.schedules()).singleElement().satisfies(summary -> {
            assertThat(summary.key()).isEqualTo("DAILY_NOTIFICATION");
            assertThat(summary.cronExpression()).isEqualTo("0 0 9 * * *");
            assertThat(summary.enabled()).isTrue();
            assertThat(summary.nextExecutionAt()).isEqualTo(LocalDateTime.of(2026, 9, 4, 9, 0));
        });
    }

    @Test
    @DisplayName("배치 실행기 없이 실행과 Step 이력을 조회하고 관리자 Step 목록으로 CHUNK·TASKLET을, 알 수 없는 과거 Step은 UNKNOWN으로 구분한다")
    void readsExecutionWithStepHistoryAndClassifiesStepKindsWithoutBatchRuntime() {
        LocalDateTime startedAt = LocalDateTime.now(systemZoneClock());
        given(executionQueryRepository.findById(11L)).willReturn(Optional.of(row(11L, "COMPLETED", startedAt)));
        given(executionQueryRepository.findSteps(11L))
                .willReturn(List.of(
                        new AdminBatchStepExecutionRow(
                                21L,
                                "generateDailyNotificationByUserStep",
                                "COMPLETED",
                                "COMPLETED",
                                null,
                                7,
                                6,
                                2,
                                0,
                                startedAt,
                                startedAt.plusSeconds(10)),
                        new AdminBatchStepExecutionRow(
                                22L,
                                "dispatchDailyNotificationOutboxStep",
                                "COMPLETED",
                                "COMPLETED",
                                null,
                                0,
                                0,
                                1,
                                0,
                                startedAt.plusSeconds(10),
                                startedAt.plusSeconds(20)),
                        new AdminBatchStepExecutionRow(
                                23L,
                                "recordNotificationsStep",
                                "COMPLETED",
                                "COMPLETED",
                                null,
                                7,
                                6,
                                2,
                                1,
                                startedAt.plusSeconds(20),
                                startedAt.plusSeconds(30))));

        AdminBatchExecutionDetailResponse response = service().getExecution(11L);

        assertThat(response)
                .extracting(
                        AdminBatchExecutionDetailResponse::executionId,
                        AdminBatchExecutionDetailResponse::jobName,
                        AdminBatchExecutionDetailResponse::status)
                .containsExactly(11L, JOB_NAME, "COMPLETED");
        assertThat(response.steps())
                .extracting(AdminBatchStepExecutionSummary::kind)
                .containsExactly(AdminBatchStepKind.CHUNK, AdminBatchStepKind.TASKLET, AdminBatchStepKind.UNKNOWN);
        // 건수를 서로 다르게 둬 AdminBatchStepExecutionSummary.of의 위치 뒤바뀜을 잡는다(관리자 배치 이력 응답의 steps[] 계약).
        assertThat(response.steps().get(2))
                .extracting(
                        AdminBatchStepExecutionSummary::stepExecutionId,
                        AdminBatchStepExecutionSummary::stepName,
                        AdminBatchStepExecutionSummary::readCount,
                        AdminBatchStepExecutionSummary::writeCount,
                        AdminBatchStepExecutionSummary::commitCount,
                        AdminBatchStepExecutionSummary::rollbackCount,
                        AdminBatchStepExecutionSummary::startTime,
                        AdminBatchStepExecutionSummary::endTime)
                .containsExactly(
                        23L,
                        "recordNotificationsStep",
                        7L,
                        6L,
                        2L,
                        1L,
                        startedAt.plusSeconds(20),
                        startedAt.plusSeconds(30));
    }

    private AdminBatchService service() {
        AdminBatchExecutionReader executionReader =
                new AdminBatchExecutionReader(executionQueryRepository, CLOCK, Duration.ofMinutes(10));
        AdminBatchScheduleManager scheduleManager = new AdminBatchScheduleManager(scheduleRepository, CLOCK);
        return new AdminBatchService(executionReader, scheduleManager);
    }

    /** Batch가 JVM 기본 시간대로 시각을 기록하므로 테스트도 같은 시간대로 만든다. */
    private Clock systemZoneClock() {
        return CLOCK.withZone(ZoneId.systemDefault());
    }

    private AdminBatchExecutionRow row(long executionId, String status, LocalDateTime lastUpdated) {
        LocalDateTime createTime = lastUpdated != null ? lastUpdated : LocalDateTime.now(systemZoneClock());
        return new AdminBatchExecutionRow(
                executionId,
                JOB_NAME,
                3L,
                status,
                status,
                null,
                createTime,
                createTime,
                null,
                lastUpdated,
                "2026-09-03",
                "v1");
    }

    private AdminBatchSchedule schedule() {
        return AdminBatchScheduleFixture.storedSchedule(AdminBatchScheduleKey.DAILY_NOTIFICATION, "0 0 9 * * *", true);
    }

    private AdminUpdateBatchScheduleCommand request(String cronExpression) {
        return new AdminUpdateBatchScheduleCommand(cronExpression, true);
    }
}
