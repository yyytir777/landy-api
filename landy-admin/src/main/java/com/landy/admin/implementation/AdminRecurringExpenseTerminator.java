package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminExpense;
import com.landy.admin.domain.entity.AdminExpenseException;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.infra.persistence.AdminExpenseExceptionRepository;
import com.landy.admin.infra.persistence.AdminExpenseRepository;

/**
 * 관리자가 삭제한 건물·호실에 걸린 정기 지출을 다음 날부터 종료한다. 삭제일 당일과 과거 회차는 그대로 둔다.
 *
 * <p>사용자 지출 화면이 같은 규칙 행을 투영하므로 종료 상한·적용 구간·예외 정리를 사용자 경로와 같게 쓴다. 호출자는 건물 또는 호실
 * 잠금을 먼저 잡고, 여기서 정기 묶음의 최초 규칙을 잠가 잠금 순서(건물 → 호실 → 최초 규칙)를 사용자 경로와 맞춘다.
 */
@Component
@RequiredArgsConstructor
public class AdminRecurringExpenseTerminator {

    private final AdminExpenseRepository adminExpenseRepository;
    private final AdminExpenseExceptionRepository adminExpenseExceptionRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 호출자는 건물 삭제 잠금을 보유한다. */
    public void endForProperty(Long propertyId) {
        endForLocation(propertyId, null);
    }

    /** 호출자는 호실 삭제 잠금을 보유한다. */
    public void endForRoom(Long roomId) {
        endForLocation(null, roomId);
    }

    /**
     * 위치의 모든 정기 묶음을 최초 규칙부터 잠그고 다음 날부터 종료한다. 묶음 조회에는 사용자 조건이 없어 두 위치가 모두 비면 모든
     * 사용자의 정기 지출을 종료하게 되므로, 위치가 없는 요청은 조회 전에 거부한다.
     */
    private void endForLocation(Long propertyId, Long roomId) {
        if (propertyId == null && roomId == null) {
            throw new IllegalArgumentException("정기 지출 종료 대상은 건물 또는 호실로 지정해야 합니다.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<Long> seriesIds = adminExpenseRepository.findSeriesIdsByLocation(propertyId, roomId);
        for (Long seriesId : seriesIds) {
            adminExpenseRepository.findRootForUpdate(seriesId).ifPresent(root -> {
                root.terminateRecurrence(now.toLocalDate());
                List<AdminExpense> activeRules = adminExpenseRepository.findActiveSeries(seriesId);
                endSeries(
                        seriesId, activeRules, root.getRecurrenceTerminatedOn().plusDays(1), now);
            });
        }
    }

    /** 종료일부터 같은 묶음의 모든 규칙과 예외를 끝내 나중에 분할한 규칙이 다시 나타나지 않게 한다. */
    private void endSeries(Long seriesId, List<AdminExpense> rules, LocalDate end, LocalDateTime now) {
        rules.forEach(rule -> rule.endAt(end, now));
        List<AdminExpenseException> futureExceptions =
                adminExpenseExceptionRepository
                        .findAllByRecurrenceRootIdAndScheduledDateGreaterThanEqualAndDeletedAtIsNull(seriesId, end);
        futureExceptions.forEach(expenseException -> expenseException.markDeleted(now));
    }
}
