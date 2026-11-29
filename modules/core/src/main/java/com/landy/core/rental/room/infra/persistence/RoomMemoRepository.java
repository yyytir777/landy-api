package com.landy.core.rental.room.infra.persistence;

import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.room.domain.entity.RoomMemo;

@Repository
public interface RoomMemoRepository extends JpaRepository<RoomMemo, Long> {

    @Query("""
        select memo
        from RoomMemo memo
        where memo.roomId = :roomId
          and memo.deletedAt is null
        order by case when memo.pinnedAt is null then 1 else 0 end,
                 memo.pinnedAt desc,
                 case when memo.pinnedAt is null then memo.createdAt else null end desc,
                 memo.roomMemoId desc
        """)
    Slice<RoomMemo> findSliceByRoomIdAndDeletedAtIsNull(@Param("roomId") Long roomId, Pageable pageable);

    Optional<RoomMemo> findByUserIdAndRoomIdAndRoomMemoIdAndDeletedAtIsNull(Long userId, Long roomId, Long roomMemoId);
}
