package com.landy.admin.infra.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminRoom;

/** 관리자 호실 표시명 해석, 임차인 등록·수정의 호실 해석과 건물·월주차 삭제의 호실 잠금을 위한 저장소다. */
public interface AdminRoomRepository extends JpaRepository<AdminRoom, Long> {

    /** 월주차 계약 삭제가 전용 호실을 지우기 전에 사용자 경로와 같은 행 잠금을 건다. 삭제 여부는 호출자가 거른다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AdminRoom r where r.roomId = :roomId")
    Optional<AdminRoom> findByIdForUpdate(@Param("roomId") Long roomId);

    /** 건물 삭제가 남은 호실을 같은 순서(room_id)로 잠가 사용자 경로의 호실 변경과 직렬화한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AdminRoom r where r.propertyId = :propertyId and r.deletedAt is null order by r.roomId")
    List<AdminRoom> findAllActiveByPropertyIdForUpdate(@Param("propertyId") Long propertyId);

    Optional<AdminRoom> findByRoomIdAndDeletedAtIsNull(Long roomId);

    Optional<AdminRoom> findByPropertyIdAndNameAndDeletedAtIsNull(Long propertyId, String name);
}
