package com.landy.core.rental.tenant.infra.persistence;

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

import com.landy.core.rental.tenant.domain.entity.Tenant;

@Repository
public interface TenantRepository extends JpaRepository<Tenant, Long> {

    /** 계정 상태와 등록 수를 같은 조회에서 읽어 탈퇴 후의 일괄 삭제를 0건으로 동기화하지 않는다. */
    @Query("""
            select count(t.tenantId)
            from User u
            left join Tenant t on t.userId = u.userId and t.deletedAt is null
            where u.userId = :userId and u.deletedAt is null
            group by u.userId
            """)
    Optional<Long> findRegisteredTenantCountByActiveUserId(@Param("userId") Long userId);

    List<Tenant> findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(Long userId);

    /** 일괄 토글의 엔티티 저장이 동시에 바뀐 계약 금액이나 삭제 상태를 오래된 값으로 덮지 않게 한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Tenant t where t.userId = :userId and t.deletedAt is null order by t.tenantId")
    List<Tenant> findAllActiveByUserIdForUpdate(@Param("userId") Long userId);

    List<Tenant> findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(Long userId, Long propertyId);

    /** 수익 조회는 삭제된 계약의 보존 납부도 포함한다. 계약의 건물 귀속은 현재 저장된 propertyId를 따른다. */
    @Query("""
            select t from Tenant t
            where t.userId = :userId
              and (:propertyId is null or t.propertyId = :propertyId)
              and t.startDate <= :to
              and (t.deletedAt is null or exists (
                  select p.paymentId from Payment p
                  where p.userId = :userId and p.tenantId = t.tenantId and p.deletedAt is null
                    and p.billingMonth between :from and :to
              ))
            """)
    List<Tenant> findForRentalSummary(
            @Param("userId") Long userId,
            @Param("propertyId") Long propertyId,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to);

    boolean existsByPropertyIdAndDeletedAtIsNull(Long propertyId);

    boolean existsByRoomIdAndDeletedAtIsNull(Long roomId);

    List<Tenant> findAllByUserIdAndRoomIdAndDeletedAtIsNullOrderByStartDateDescTenantIdDesc(Long userId, Long roomId);

    List<Tenant> findAllByUserIdAndRoomIdInAndDeletedAtIsNull(Long userId, Collection<Long> roomIds);

    @Query("""
            select t.tenantId from Tenant t
            where t.roomId = :roomId
              and t.deletedAt is null
              and t.startDate <= :endDate
              and (t.endDate is null or t.endDate >= :startDate)
            """)
    List<Long> findOverlappingTenantIds(
            @Param("roomId") Long roomId, @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    /** 수정 대상 Tenant 자신은 제외하고 계약 기간이 겹치는 다른 Tenant ID를 조회한다. */
    @Query("""
            select t.tenantId from Tenant t
            where t.roomId = :roomId
              and t.tenantId <> :tenantId
              and t.deletedAt is null
              and t.startDate <= :endDate
              and (t.endDate is null or t.endDate >= :startDate)
            """)
    List<Long> findOverlappingTenantIdsExcluding(
            @Param("roomId") Long roomId,
            @Param("tenantId") Long tenantId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate);

    Optional<Tenant> findByTenantIdAndDeletedAtIsNull(Long tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Tenant t where t.tenantId = :tenantId and t.deletedAt is null")
    Optional<Tenant> findActiveByTenantIdForUpdate(@Param("tenantId") Long tenantId);

    /** 보존 납부 수정도 계약 조건 변경과 같은 행을 잠근다. 삭제된 계약도 원장 주체로 조회한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Tenant t where t.tenantId = :tenantId")
    Optional<Tenant> findByTenantIdForUpdate(@Param("tenantId") Long tenantId);

    /** 여러 계약의 납부 쓰기는 계약 ID 순서로 잠가 단건 수정과 직렬화한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Tenant t where t.tenantId in :tenantIds and t.deletedAt is null order by t.tenantId")
    List<Tenant> findAllActiveByTenantIdInForUpdate(@Param("tenantIds") Collection<Long> tenantIds);

    List<Tenant> findAllByTenantIdInAndDeletedAtIsNull(Collection<Long> tenantIds);
}
