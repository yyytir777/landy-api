package com.landy.batch.rental.alimtalk.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.alimtalk.application.send.AlimtalkAccountGate;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;

/** 준비와 저장 사이에도 발송 마감과 계정 설정을 동일한 규칙으로 다시 확인한다. */
@Component
@RequiredArgsConstructor
public class DueAlimtalkEligibility {

    private final AlimtalkAccountGate alimtalkAccountGate;
    private final AlimtalkGateway alimtalkGateway;
    private final Clock clock;

    @Value("${alimtalk.schedule.deadline:08:55}")
    private LocalTime deadline;

    /** 대상일이 오늘이고 발송 마감 시각을 넘기지 않았으며 공급자 설정과 계정 발송 허용 조건을 모두 만족하는지 확인한다. */
    public boolean canSendNow(Long userId, LocalDate targetDate) {
        return LocalDate.now(clock).equals(targetDate)
                && !LocalTime.now(clock).isAfter(deadline)
                && alimtalkGateway.isConfigured()
                && alimtalkAccountGate.isSendingAllowed(userId);
    }
}
