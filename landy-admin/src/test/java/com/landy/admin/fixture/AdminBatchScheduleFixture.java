package com.landy.admin.fixture;

import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.domain.entity.AdminBatchSchedule;
import com.landy.admin.domain.type.AdminBatchScheduleKey;

/** 관리자는 예약 행을 만들지 않으므로 생성 API가 없다. 마이그레이션이 만든 행과 같은 상태를 반사로 채운다. */
public final class AdminBatchScheduleFixture {

    private AdminBatchScheduleFixture() {}

    public static AdminBatchSchedule storedSchedule(AdminBatchScheduleKey key, String cronExpression, boolean enabled) {
        AdminBatchSchedule schedule = BeanUtils.instantiateClass(AdminBatchSchedule.class);
        ReflectionTestUtils.setField(schedule, "scheduleKey", key);
        ReflectionTestUtils.setField(schedule, "cronExpression", cronExpression);
        ReflectionTestUtils.setField(schedule, "enabled", enabled);
        return schedule;
    }
}
