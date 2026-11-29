package com.landy.batch.global.infra.batch.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.batch.global.domain.batch.BatchScheduleKey;

/**
 * trigger 하나의 운영 스케줄을 배치 실행기가 읽는 매핑이다. 모든 인스턴스가 이 행을 읽어 같은 시각에 실행한다.
 *
 * <p>행은 마이그레이션이 만들고 변경은 landy-admin의 별도 매핑이 소유한다. 실행기는 예약에 필요한 컬럼만 읽기 전용으로
 * 매핑하고 쓰지 않는다. 공통 컬럼 정의는 관리자 매핑과 같게 두어 테스트 H2 스키마(create-drop)가 어느 매핑을 먼저
 * 읽어도 같아지게 한다.
 *
 * <p>시간대는 행마다 두지 않는다. Job의 {@code targetDate}가 애플리케이션 Clock으로 계산되므로 발화 시간대만 따로
 * 바꾸면 자정 근처에서 날짜가 어긋난다.
 */
@Entity(name = "BatchSchedule")
@Table(name = "batch_schedules")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BatchSchedule {

    // 실행기는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 관리자 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "batch_schedule_id")
    private Long batchScheduleId;

    @Enumerated(EnumType.STRING)
    @Column(name = "schedule_key", nullable = false, unique = true, insertable = false, updatable = false)
    private BatchScheduleKey scheduleKey;

    @Column(name = "cron_expression", nullable = false, insertable = false, updatable = false)
    private String cronExpression;

    @Column(name = "enabled", nullable = false, insertable = false, updatable = false)
    private boolean enabled;
}
