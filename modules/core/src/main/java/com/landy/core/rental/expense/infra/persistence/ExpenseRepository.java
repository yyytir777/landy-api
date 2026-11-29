package com.landy.core.rental.expense.infra.persistence;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.expense.application.readmodel.DailyExpenseTotal;
import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;

@Repository
public interface ExpenseRepository extends JpaRepository<Expense, Long> {

    Optional<Expense> findByExpenseIdAndDeletedAtIsNull(Long expenseId);

    @Query("""
            select e from Expense e where e.userId = :userId and e.deletedAt is null and e.recurring = false
              and (:propertyId is null or e.propertyId = :propertyId)
              and (:category is null or e.category = :category)
              and e.spentAt between :from and :to
            """)
    List<Expense> findInRange(Long userId, Long propertyId, ExpenseCategory category, LocalDate from, LocalDate to);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Expense e where e.expenseId = :expenseId and e.deletedAt is null")
    Optional<Expense> findActiveForUpdate(@Param("expenseId") Long expenseId);

    /** 목록 페이지와 무관한 합계이며, 원본 지출을 전부 로딩하지 않고 최대 날짜·카테고리 수만 반환한다. */
    @Query("""
            select e.spentAt as spentAt, e.category as category, sum(e.amount) as amount, count(e) as count
            from Expense e
            where e.userId = :userId and e.deletedAt is null and e.recurring = false
              and (:propertyId is null or e.propertyId = :propertyId)
              and (:category is null or e.category = :category)
              and e.spentAt between :from and :to
            group by e.spentAt, e.category
            """)
    List<DailyExpenseTotal> findDailyTotals(
            @Param("userId") Long userId,
            @Param("propertyId") Long propertyId,
            @Param("category") ExpenseCategory category,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "select r from Expense r where r.expenseId = :id and r.recurrenceRootId is null and r.deletedAt is null and r.recurring = true")
    Optional<Expense> findRootForUpdate(Long id);

    // 부모 잠금 전에 엔티티를 영속성 컨텍스트에 올리지 않아, 잠금 대기 후 예전 규칙을 사용하는 것을 막는다.
    @Query("""
            select r.userId as userId, r.propertyId as propertyId, r.roomId as roomId
            from Expense r where r.expenseId = :id and r.recurrenceRootId is null and r.deletedAt is null and r.recurring = true
            """)
    Optional<Location> findRootLocation(Long id);

    @Query("""
            select r from Expense r where r.userId = :userId and r.deletedAt is null and r.recurring = true
              and (:propertyId is null or r.propertyId = :propertyId)
              and r.recurrenceEffectiveFrom <= :to and (r.recurrenceEffectiveTo is null or r.recurrenceEffectiveTo > :from)
            """)
    List<Expense> findOverlapping(Long userId, Long propertyId, LocalDate from, LocalDate to);

    @Query("""
            select r from Expense r where coalesce(r.recurrenceRootId, r.expenseId) = :seriesId
              and r.deletedAt is null and r.recurring = true order by r.recurrenceEffectiveFrom
            """)
    List<Expense> findActiveSeries(Long seriesId);

    @Query("""
            select coalesce(r.recurrenceRootId, r.expenseId) as seriesId,
                   max(r.recurrenceEffectiveTo) as lastEnd, count(r) as segmentCount, count(r.recurrenceEffectiveTo) as closedCount
            from Expense r where coalesce(r.recurrenceRootId, r.expenseId) in :ids and r.deletedAt is null and r.recurring = true
            group by coalesce(r.recurrenceRootId, r.expenseId)
            """)
    List<SeriesEnd> findSeriesEnds(Collection<Long> ids);

    @Query("""
            select distinct coalesce(r.recurrenceRootId, r.expenseId) from Expense r
            where r.deletedAt is null and r.recurring = true and (:propertyId is null or r.propertyId = :propertyId)
              and (:roomId is null or r.roomId = :roomId)
            order by coalesce(r.recurrenceRootId, r.expenseId)
            """)
    List<Long> findSeriesIdsByLocation(Long propertyId, Long roomId);

    interface Location {

        Long getUserId();

        Long getPropertyId();

        Long getRoomId();
    }

    interface SeriesEnd {

        Long getSeriesId();

        LocalDate getLastEnd();

        long getSegmentCount();

        long getClosedCount();

        default LocalDate endDate() {
            return getSegmentCount() == getClosedCount() ? getLastEnd().minusDays(1) : null;
        }
    }

    /** 유형 판별은 투영으로 읽어 부모 잠금 전에 규칙 엔티티를 캐시하지 않는다. */
    @Query(
            "select e.userId as userId, e.recurring as recurring, e.recurrenceRootId as recurrenceRootId from Expense e where e.expenseId = :id and e.deletedAt is null")
    Optional<Target> findTarget(Long id);

    interface Target {

        Long getUserId();

        boolean isRecurring();

        Long getRecurrenceRootId();
    }
}
