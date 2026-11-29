package com.landy.admin.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.landy.admin.domain.type.AdminBatchScheduleKey;
import com.landy.admin.fixture.AdminBatchScheduleFixture;

@DisplayName("관리자 Batch 예약 엔티티")
class AdminBatchScheduleTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "매일 아홉시"})
    void rejectsInvalidCronExpression(String cronExpression) {
        AdminBatchSchedule schedule = schedule("0 0 9 * * *");

        assertThatThrownBy(() -> schedule.changeSchedule(cronExpression, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cron");
    }

    @Test
    void keepsPreviousScheduleWhenChangeIsRejected() {
        AdminBatchSchedule schedule = schedule("0 0 9 * * *");

        assertThatThrownBy(() -> schedule.changeSchedule("잘못된 표현식", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(schedule.getCronExpression()).isEqualTo("0 0 9 * * *");
        assertThat(schedule.isEnabled()).isTrue();
    }

    @Test
    void storesTrimmedCronAndEnabledFlag() {
        AdminBatchSchedule schedule = schedule("0 0 9 * * *");

        schedule.changeSchedule("  0 30 8 * * *  ", false);

        assertThat(schedule.getCronExpression()).isEqualTo("0 30 8 * * *");
        assertThat(schedule.isEnabled()).isFalse();
    }

    private AdminBatchSchedule schedule(String cronExpression) {
        return AdminBatchScheduleFixture.storedSchedule(AdminBatchScheduleKey.DAILY_NOTIFICATION, cronExpression, true);
    }
}
