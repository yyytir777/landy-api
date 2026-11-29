package com.landy.core.rental.room.infra.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.room.domain.entity.Room;

@Repository
public interface RoomRepository extends JpaRepository<Room, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Room r where r.roomId = :roomId")
    Optional<Room> findByIdForUpdate(Long roomId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Room r where r.propertyId = :propertyId and r.deletedAt is null order by r.roomId")
    List<Room> findAllActiveByPropertyIdForUpdate(Long propertyId);

    List<Room> findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByNameAsc(Long userId, Long propertyId);

    Optional<Room> findByRoomIdAndDeletedAtIsNull(Long roomId);

    List<Room> findAllByRoomIdInAndDeletedAtIsNull(Collection<Long> roomIds);

    Optional<Room> findByPropertyIdAndNameAndDeletedAtIsNull(Long propertyId, String name);

    boolean existsByPropertyIdAndNameAndDeletedAtIsNull(Long propertyId, String name);
}
