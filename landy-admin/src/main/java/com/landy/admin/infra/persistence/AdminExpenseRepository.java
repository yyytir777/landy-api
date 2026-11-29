package com.landy.admin.infra.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminExpense;

/** 건물·호실 삭제가 정기 지출 묶음을 종료하기 위한 조회·잠금이다. 사용자 경로와 같은 조건과 잠금 순서를 쓴다. */
public interface AdminExpenseRepository extends Repository<AdminExpense, Long> {

    /** 정기 묶음의 최초 규칙을 잠가 사용자의 정기 지출 편집과 직렬화한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "select r from AdminExpense r where r.expenseId = :id and r.recurrenceRootId is null and r.deletedAt is null and r.recurring = true")
    Optional<AdminExpense> findRootForUpdate(@Param("id") Long id);

    @Query("""
            select r from AdminExpense r where coalesce(r.recurrenceRootId, r.expenseId) = :seriesId
              and r.deletedAt is null and r.recurring = true order by r.recurrenceEffectiveFrom
            """)
    List<AdminExpense> findActiveSeries(@Param("seriesId") Long seriesId);

    /**
     * 건물 또는 호실에 걸린 활성 정기 묶음 ID다. 사용자 조건이 없으므로 두 위치가 모두 null이면 모든 사용자의 묶음이 나온다. 호출자가
     * 반드시 위치를 하나 이상 지정해야 한다.
     */
    @Query("""
            select distinct coalesce(r.recurrenceRootId, r.expenseId) from AdminExpense r
            where r.deletedAt is null and r.recurring = true and (:propertyId is null or r.propertyId = :propertyId)
              and (:roomId is null or r.roomId = :roomId)
            order by coalesce(r.recurrenceRootId, r.expenseId)
            """)
    List<Long> findSeriesIdsByLocation(@Param("propertyId") Long propertyId, @Param("roomId") Long roomId);
}
