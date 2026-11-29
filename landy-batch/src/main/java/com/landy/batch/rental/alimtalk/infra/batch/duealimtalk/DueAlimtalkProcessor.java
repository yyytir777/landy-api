package com.landy.batch.rental.alimtalk.infra.batch.duealimtalk;

import java.time.LocalDate;
import java.util.Objects;

import org.springframework.batch.infrastructure.item.ItemProcessor;

import lombok.extern.slf4j.Slf4j;

import com.landy.batch.rental.alimtalk.application.DueAlimtalkGenerator;
import com.landy.batch.rental.alimtalk.application.dto.PreparedDueAlimtalkUser;

/** DB 쓰기 전에 임차인별 자격을 검증하고, 사용자 공통 조회 실패도 writer가 집계할 결과로 전달한다. */
@Slf4j
public class DueAlimtalkProcessor implements ItemProcessor<Long, PreparedDueAlimtalkUser> {

    public static final String DUE_ALIMTALK_PROCESSOR_NAME = "dueAlimtalkProcessor";

    private final DueAlimtalkGenerator dueAlimtalkGenerator;
    private final LocalDate targetDate;

    public DueAlimtalkProcessor(DueAlimtalkGenerator dueAlimtalkGenerator, LocalDate targetDate) {
        this.dueAlimtalkGenerator = Objects.requireNonNull(dueAlimtalkGenerator, "dueAlimtalkGenerator는 필수입니다.");
        this.targetDate = Objects.requireNonNull(targetDate, "targetDate는 필수입니다.");
    }

    @Override
    public PreparedDueAlimtalkUser process(Long userId) {
        try {
            return dueAlimtalkGenerator.prepareForUser(userId, targetDate);
        } catch (RuntimeException exception) {
            // 개인정보가 포함될 수 있는 exception message나 준비된 payload는 로그·ExecutionContext에 싣지 않는다.
            log.error(
                    "사용자 납부일 알림톡 준비 실패: date={}, userId={}, exceptionType={}",
                    targetDate,
                    userId,
                    exception.getClass().getSimpleName());
            return PreparedDueAlimtalkUser.failed(userId, targetDate);
        }
    }
}
