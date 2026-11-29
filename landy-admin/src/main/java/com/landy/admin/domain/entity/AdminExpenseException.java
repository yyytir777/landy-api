package com.landy.admin.domain.entity;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 정기 지출 종료 시 함께 지우는 회차 예외(expense_exceptions 행)의 일부 컬럼이다. 예외 생성·수정은 사용자 경로가 소유하고 관리자는
 * soft delete만 쓴다. 매핑한 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminExpenseException")
@Table(name = "expense_exceptions")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminExpenseException extends AdminBaseEntity {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 core 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "expense_exception_id")
    private Long expenseExceptionId;

    @Column(name = "recurrence_root_id", nullable = false, insertable = false, updatable = false)
    private Long recurrenceRootId;

    @Column(name = "scheduled_date", nullable = false, insertable = false, updatable = false)
    private LocalDate scheduledDate;
}
