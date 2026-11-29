package com.landy.batch.rental.alimtalk.application.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 검증한 임대인별 발송 후보다.
 *
 * <p>준비 단계가 확정한 귀속월·금액을 그대로 싣는다. 저장 단계가 같은 계산을 반복하지 않게 하기 위해서다.
 * 발송 자격이 준비 이후에 사라졌는지는 제출 직전에 다시 확인하므로, 여기서 한 번 더 검증하지 않는다.
 */
public record PreparedDueAlimtalkUser(
        Long userId,
        LocalDate targetDate,
        List<DueAlimtalkCandidate> candidates,
        long preparationFailures,
        long skipped) {

    public PreparedDueAlimtalkUser {
        candidates = List.copyOf(candidates);
    }

    public static PreparedDueAlimtalkUser empty(Long userId, LocalDate targetDate) {
        return new PreparedDueAlimtalkUser(userId, targetDate, List.of(), 0, 0);
    }

    /** 사용자 공통 조회 실패도 정상적인 대상 제외와 구분해 writer가 최종 실패에 포함하게 한다. */
    public static PreparedDueAlimtalkUser failed(Long userId, LocalDate targetDate) {
        return new PreparedDueAlimtalkUser(userId, targetDate, List.of(), 1, 0);
    }
}
