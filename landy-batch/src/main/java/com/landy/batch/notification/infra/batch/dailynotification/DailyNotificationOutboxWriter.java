package com.landy.batch.notification.infra.batch.dailynotification;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;

import lombok.extern.slf4j.Slf4j;

import com.landy.batch.notification.application.DailyNotificationGenerator;
import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;

/**
 * 준비된 사용자마다 인앱 알림과 발송 outbox를 저장하고, 실패를 사용자 단위로 격리해 집계한다.
 *
 * <p>Batch의 skip·chunk 롤백에 기대지 않는다. 한 사용자의 저장 실패가 같은 chunk의 다른 사용자를 되돌리고
 * item 단위 재실행(scan mode)을 유발하기 때문이다. 저장 트랜잭션은 사용자마다 열리고, 실패는 여기서 잡아
 * Step 종료 결과로만 드러낸다. 읽기 실패는 다음 사용자로 넘어갈 수 없으므로 잡지 않고 Step을 중단시킨다.
 */
@Slf4j
public class DailyNotificationOutboxWriter implements ItemWriter<PreparedDailyNotificationUser>, StepExecutionListener {

    public static final String DAILY_NOTIFICATION_OUTBOX_WRITER_NAME = "dailyNotificationOutboxWriter";
    static final String COMPLETED_WITH_USER_FAILURES = "COMPLETED_WITH_USER_FAILURES";
    private static final int FAILURE_ID_SAMPLE_SIZE = 20;

    private final DailyNotificationGenerator notificationGenerator;
    private final LocalDate targetDate;
    private final Set<Long> preparationFailedUserIds = new HashSet<>();
    private final Set<Long> preparationFailedTenantIds = new HashSet<>();
    private final Set<Long> writeFailedUserIds = new HashSet<>();
    private long createdNotificationCount;

    public DailyNotificationOutboxWriter(DailyNotificationGenerator notificationGenerator, LocalDate targetDate) {
        this.notificationGenerator = Objects.requireNonNull(notificationGenerator, "notificationGenerator는 필수입니다.");
        this.targetDate = Objects.requireNonNull(targetDate, "targetDate는 필수입니다.");
    }

    @Override
    public void write(Chunk<? extends PreparedDailyNotificationUser> chunk) {
        for (PreparedDailyNotificationUser prepared : chunk) {
            if (prepared.preparationFailed()) {
                preparationFailedUserIds.add(prepared.userId());
                preparationFailedTenantIds.addAll(prepared.failedTenantIds());
            }
            try {
                createdNotificationCount += notificationGenerator.createPrepared(prepared);
            } catch (RuntimeException exception) {
                writeFailedUserIds.add(prepared.userId());
                log.error(
                        "사용자 예약 알림 저장 실패: date={}, userId={}, affectedTenantIds={}",
                        targetDate,
                        prepared.userId(),
                        prepared.decisionsByTenant().keySet(),
                        exception);
            }
        }
    }

    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        Set<Long> failedUserIds = new HashSet<>(preparationFailedUserIds);
        failedUserIds.addAll(writeFailedUserIds);
        log.info(
                "예약 알림 Batch 생성 종료: date={}, status={}, candidates={}, filtered={}, failed={}, created={}",
                targetDate,
                stepExecution.getStatus(),
                stepExecution.getReadCount(),
                stepExecution.getFilterCount(),
                failedUserIds.size(),
                createdNotificationCount);
        if (stepExecution.getStatus() == BatchStatus.COMPLETED && !failedUserIds.isEmpty()) {
            return new ExitStatus(
                    COMPLETED_WITH_USER_FAILURES,
                    "failedUsers=" + failedUserIds.size()
                            + ", preparationFailedUsers=" + preparationFailedUserIds.size()
                            + ", writeFailedUsers=" + writeFailedUserIds.size()
                            + ", failedUserIdSample=" + failureIdSample(failedUserIds)
                            + ", preparationFailedTenants=" + preparationFailedTenantIds.size()
                            + ", preparationFailedTenantIdSample=" + failureIdSample(preparationFailedTenantIds));
        }
        return null;
    }

    // Step exit description은 길이가 제한된다. 전체 식별자는 각 실패의 error 로그에 남긴다.
    private List<Long> failureIdSample(Set<Long> ids) {
        return ids.stream().sorted().limit(FAILURE_ID_SAMPLE_SIZE).toList();
    }
}
