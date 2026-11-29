package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminTenant;

/** 관리자 임차인 목록·상세·수정·삭제와 계약서 등록의 임차인 저장, 건물·호실 단위 존재 확인을 위한 저장소다. */
public interface AdminTenantRepository extends JpaRepository<AdminTenant, Long> {

    @Query("""
            select t.propertyId as propertyId, count(t.tenantId) as tenantCount
            from AdminTenant t
            where t.propertyId in :propertyIds and t.deletedAt is null
            group by t.propertyId
            """)
    List<PropertyTenantCount> countAllByPropertyIds(@Param("propertyIds") List<Long> propertyIds);

    Optional<AdminTenant> findByTenantIdAndDeletedAtIsNull(Long tenantId);

    /** 수정·삭제·알림톡 설정이 사용자 경로의 같은 행 변경과 직렬화되도록 같은 조건으로 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from AdminTenant t where t.tenantId = :tenantId and t.deletedAt is null")
    Optional<AdminTenant> findActiveByTenantIdForUpdate(@Param("tenantId") Long tenantId);

    @Query("""
            select t.tenantId from AdminTenant t
            where t.roomId = :roomId
              and t.deletedAt is null
              and t.startDate <= :endDate
              and (t.endDate is null or t.endDate >= :startDate)
            """)
    List<Long> findOverlappingTenantIds(
            @Param("roomId") Long roomId, @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    /** 수정 대상 임차인 자신은 제외하고 계약 기간이 겹치는 다른 임차인 ID를 조회한다. */
    @Query("""
            select t.tenantId from AdminTenant t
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

    boolean existsByRoomIdAndDeletedAtIsNull(Long roomId);

    boolean existsByPropertyIdAndDeletedAtIsNull(Long propertyId);

    /**
     * 활성 계정의 삭제되지 않은 등록 수다. 계정과 등록 수를 같은 조회에서 읽어 탈퇴했거나 없는 계정이면 값을 돌려주지 않는다.
     * 사용자 경로의 분석 동기화와 같은 집계 조건이다.
     */
    @Query(value = """
                    select count(t.tenant_id)
                    from users u
                    left join tenants t on t.user_id = u.user_id and t.deleted_at is null
                    where u.user_id = :userId and u.deleted_at is null
                    group by u.user_id
                    """, nativeQuery = true)
    Optional<Long> findRegisteredTenantCountByActiveUserId(@Param("userId") Long userId);

    interface PropertyTenantCount {

        Long getPropertyId();

        long getTenantCount();
    }
}
