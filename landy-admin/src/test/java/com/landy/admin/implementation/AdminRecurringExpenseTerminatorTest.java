package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

import com.landy.admin.infra.persistence.AdminExpenseExceptionRepository;
import com.landy.admin.infra.persistence.AdminExpenseRepository;

/**
 * 정기 지출 묶음 조회에는 사용자 조건이 없다. 건물과 호실이 모두 없는 종료 요청이 조회까지 가면 모든 사용자의 정기 지출이 종료되므로
 * 조회 전에 거부해야 한다.
 */
class AdminRecurringExpenseTerminatorTest {

    private final AdminExpenseRepository expenses = mock(AdminExpenseRepository.class);
    private final AdminExpenseExceptionRepository exceptions = mock(AdminExpenseExceptionRepository.class);
    private final AdminRecurringExpenseTerminator terminator = new AdminRecurringExpenseTerminator(
            expenses, exceptions, Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneId.of("Asia/Seoul")));

    @Test
    void refusesRoomTerminationWithoutALocationBeforeQuerying() {
        assertThatThrownBy(() -> terminator.endForRoom(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("정기 지출 종료 대상은 건물 또는 호실로 지정해야 합니다.");

        verifyNoInteractions(expenses, exceptions);
    }

    @Test
    void refusesPropertyTerminationWithoutALocationBeforeQuerying() {
        assertThatThrownBy(() -> terminator.endForProperty(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("정기 지출 종료 대상은 건물 또는 호실로 지정해야 합니다.");

        verifyNoInteractions(expenses, exceptions);
    }
}
