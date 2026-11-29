package com.landy.admin.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.springframework.scheduling.support.CronExpression;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminBatchScheduleKey;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 운영자가 수정하는 Batch 예약 행이다. 행은 마이그레이션이 만들고, 배치 실행기는 별도 읽기 전용 매핑으로 같은 행을
 * 읽어 다음 동기화에서 새 예약을 반영한다.
 *
 * <p>공통 컬럼 정의는 실행기 매핑과 같게 두어 테스트 H2 스키마(create-drop)가 어느 매핑을 먼저 읽어도 같아지게 한다.
 */
@Entity(name = "AdminBatchSchedule")
@Table(name = "batch_schedules")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminBatchSchedule extends AdminBaseEntity {

    // 관리자는 예약 행을 만들지 않는다. 생성 전략은 스키마 생성 시 실행기 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "batch_schedule_id")
    private Long batchScheduleId;

    @Enumerated(EnumType.STRING)
    @Column(name = "schedule_key", nullable = false, unique = true, insertable = false, updatable = false)
    private AdminBatchScheduleKey scheduleKey;

    @Column(name = "cron_expression", nullable = false)
    private String cronExpression;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    public void changeSchedule(String cronExpression, boolean enabled) {
        this.cronExpression = validateCron(cronExpression);
        this.enabled = enabled;
    }

    /** 잘못된 표현식을 저장하면 해당 trigger만 조용히 멈추므로 저장 전에 파싱한다. */
    private static String validateCron(String cronExpression) {
        if (cronExpression == null || cronExpression.isBlank() || !CronExpression.isValidExpression(cronExpression)) {
            throw new IllegalArgumentException("cron 표현식이 올바르지 않습니다: " + cronExpression);
        }
        return cronExpression.trim();
    }
}
