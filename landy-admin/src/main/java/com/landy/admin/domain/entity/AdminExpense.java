package com.landy.admin.domain.entity;

import java.time.LocalDate;
import java.time.LocalDateTime;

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
 * 건물·호실 삭제가 종료하는 정기 지출 규칙(expenses 행)의 일부 컬럼이다. 지출 생성·편집은 사용자 경로가 소유한다.
 *
 * <p>관리자는 부모 삭제로 확정한 종료 상한, 적용 구간의 끝, soft delete만 쓴다. 나머지 컬럼은 읽기 전용이며 매핑한 컬럼 정의는 core
 * 매핑과 같게 둔다. 잠금 순서(건물 → 호실 → 최초 규칙)도 사용자 경로와 같다.
 */
@Entity(name = "AdminExpense")
@Table(name = "expenses")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminExpense extends AdminBaseEntity {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 core 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "expense_id")
    private Long expenseId;

    @Column(name = "property_id", insertable = false, updatable = false)
    private Long propertyId;

    @Column(name = "room_id", insertable = false, updatable = false)
    private Long roomId;

    @Column(name = "is_recurring", nullable = false, insertable = false, updatable = false)
    private boolean recurring;

    @Column(name = "recurrence_root_id", insertable = false, updatable = false)
    private Long recurrenceRootId;

    @Column(name = "recurrence_effective_from", insertable = false, updatable = false)
    private LocalDate recurrenceEffectiveFrom;

    @Column(name = "recurrence_effective_to")
    private LocalDate recurrenceEffectiveTo;

    @Column(name = "recurrence_terminated_on")
    private LocalDate recurrenceTerminatedOn;

    /** 제외 종료일 이전 회차를 보존한다. 적용 시작 전 종료되는 규칙은 soft delete한다. */
    public void endAt(LocalDate endExclusive, LocalDateTime now) {
        if (!recurrenceEffectiveFrom.isBefore(endExclusive)) {
            markDeleted(now);
        } else if (recurrenceEffectiveTo == null || recurrenceEffectiveTo.isAfter(endExclusive)) {
            recurrenceEffectiveTo = endExclusive;
        }
    }

    /** 부모 삭제로 확정한 마지막 허용일은 최초 규칙에 보존하며 이미 더 이른 상한이 있으면 늘리지 않는다. */
    public void terminateRecurrence(LocalDate lastAllowedDate) {
        if (!recurring || recurrenceRootId != null) {
            throw new IllegalStateException("정기 지출 종료 상한은 최초 규칙에만 기록할 수 있습니다.");
        }
        if (recurrenceTerminatedOn == null || lastAllowedDate.isBefore(recurrenceTerminatedOn)) {
            recurrenceTerminatedOn = lastAllowedDate;
        }
    }
}
