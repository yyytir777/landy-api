package com.landy.admin.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.landy.admin.application.readmodel.AdminPropertyGeocodingCandidate;
import com.landy.admin.domain.entity.AdminProperty;

/** 관리자 건물 검색·수정·삭제와 계약서 등록의 건물 잠금을 위한 조회다. 일반 수정은 엔티티 변경 감지, 좌표는 조건부 UPDATE로 반영한다. */
public interface AdminPropertyRepository extends Repository<AdminProperty, Long> {

    AdminProperty save(AdminProperty property);

    /** 한 요청에서 처리할 미삭제·주소 존재·양쪽 좌표 누락 건물을 ID 순서로 한 번에 읽는다. */
    @Transactional(readOnly = true)
    @Query("""
            select new com.landy.admin.application.readmodel.AdminPropertyGeocodingCandidate(p.propertyId, p.address)
            from AdminProperty p
            where p.deletedAt is null
              and p.address is not null and trim(p.address) <> ''
              and p.latitude is null and p.longitude is null
            order by p.propertyId asc
            """)
    List<AdminPropertyGeocodingCandidate> findGeocodingCandidates();

    /** 건물 ID와 이름·주소 문자 검색을 조합한다. LIKE 메타 문자는 입력 그대로 검색한다. */
    @Query("""
            select p from AdminProperty p
            where p.deletedAt is null
              and (:userId is null or p.userId = :userId)
              and (:propertyId is null or p.propertyId = :propertyId)
              and (cast(:pattern as string) is null
                   or lower(p.name) like :pattern escape '!'
                   or lower(p.address) like :pattern escape '!')
            """)
    Page<AdminProperty> findAllBySearchFilter(
            @Param("userId") Long userId,
            @Param("propertyId") Long propertyId,
            @Param("pattern") String pattern,
            Pageable pageable);

    List<AdminProperty> findAllByUserIdAndDeletedAtIsNullOrderByNameAsc(Long userId);

    Optional<AdminProperty> findByPropertyIdAndDeletedAtIsNull(Long propertyId);

    /** 건물 삭제·임차인 등록이 같은 건물 행 잠금으로 직렬화되도록 사용자 경로와 같은 조건으로 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from AdminProperty p where p.propertyId = :propertyId and p.deletedAt is null")
    Optional<AdminProperty> findActiveByPropertyIdForUpdate(@Param("propertyId") Long propertyId);

    Optional<AdminProperty> findFirstByUserIdAndDeletedAtIsNullOrderByPropertyIdAsc(Long userId);

    boolean existsByUserIdAndPropertyIdNotAndDeletedAtIsNull(Long userId, Long propertyId);

    /** 조회 이후 바뀐 주소·삭제 표시·먼저 저장된 좌표를 덮지 않는다. */
    @Modifying
    @Query("""
            update AdminProperty p set p.latitude = :latitude, p.longitude = :longitude, p.updatedAt = :now
            where p.propertyId = :propertyId and p.deletedAt is null and p.address = :address
              and p.latitude is null and p.longitude is null
            """)
    int updateCoordinatesIfAddressMatchesAndMissing(
            Long propertyId, String address, double latitude, double longitude, LocalDateTime now);
}
