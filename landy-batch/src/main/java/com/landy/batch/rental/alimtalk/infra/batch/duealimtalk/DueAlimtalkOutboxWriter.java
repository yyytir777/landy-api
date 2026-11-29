package com.landy.batch.rental.alimtalk.infra.batch.duealimtalk;

import java.time.LocalDate;
import java.util.Objects;

import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;

import lombok.extern.slf4j.Slf4j;

import com.landy.batch.rental.alimtalk.application.DueAlimtalkGenerator;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkGenerationResult;
import com.landy.batch.rental.alimtalk.application.dto.PreparedDueAlimtalkUser;

/**
 * 검증을 통과한 임차인마다 알림톡 이력과 outbox를 저장하고, 부분 실패를 Step 종료 결과에 남긴다.
 *
 * <p>chunk 크기는 사용자 처리 단위이며, 실제 서비스가 임차인별 저장 트랜잭션과 실패를 격리한다.
 * 준비·저장 실패가 있어도 다음 발송 Step은 성공한 outbox를 처리하고, 최종 Job은 실패로 남긴다.
 */
@Slf4j
public class DueAlimtalkOutboxWriter implements ItemWriter<PreparedDueAlimtalkUser>, StepExecutionListener {

    public static final String DUE_ALIMTALK_OUTBOX_WRITER_NAME = "dueAlimtalkOutboxWriter";

    static final String COMPLETED_WITH_USER_FAILURES = "COMPLETED_WITH_USER_FAILURES";

    private final DueAlimtalkGenerator dueAlimtalkGenerator;
    private final LocalDate targetDate;

    private long succeededUserCount;
    private long failedUserCount;
    private long preparationFailureCount;
    private long preparedCount;
    private long skippedCount;
    private DueAlimtalkGenerationResult totals = DueAlimtalkGenerationResult.empty();

    public DueAlimtalkOutboxWriter(DueAlimtalkGenerator dueAlimtalkGenerator, LocalDate targetDate) {
        this.dueAlimtalkGenerator = Objects.requireNonNull(dueAlimtalkGenerator, "dueAlimtalkGenerator는 필수입니다.");
        this.targetDate = Objects.requireNonNull(targetDate, "targetDate는 필수입니다.");
    }

    @Override
    public void write(Chunk<? extends PreparedDueAlimtalkUser> chunk) {
        for (PreparedDueAlimtalkUser prepared : chunk) {
            preparationFailureCount += prepared.preparationFailures();
            preparedCount += prepared.candidates().size();
            skippedCount += prepared.skipped();
            try {
                DueAlimtalkGenerationResult result = dueAlimtalkGenerator.createPrepared(prepared);
                totals = totals.plus(result);
                if (prepared.preparationFailures() > 0 || result.hasFailures()) {
                    failedUserCount++;
                } else {
                    succeededUserCount++;
                }
            } catch (RuntimeException exception) {
                failedUserCount++;
                log.error(
                        "사용자 납부일 알림톡 outbox 생성 실패: date={}, userId={}, exceptionType={}",
                        targetDate,
                        prepared.userId(),
                        exception.getClass().getSimpleName());
            }
        }
    }

    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        // Batch writeCount는 사용자 수이므로 실제 처리 수는 종료 로그와 exit description에만 남긴다.
        String summary = "failedUsers=" + failedUserCount
                + ", preparationFailures=" + preparationFailureCount
                + ", recordFailures=" + totals.recordFailures()
                + ", created=" + totals.created()
                + ", skipped=" + (skippedCount + totals.skipped());
        log.info(
                "납부일 알림톡 생성 Step 종료: date={}, status={}, succeededUsers={}, prepared={}, {}",
                targetDate,
                stepExecution.getStatus(),
                succeededUserCount,
                preparedCount,
                summary);
        if (stepExecution.getStatus() == BatchStatus.COMPLETED && failedUserCount > 0) {
            return new ExitStatus(COMPLETED_WITH_USER_FAILURES, summary);
        }
        return null;
    }
}
