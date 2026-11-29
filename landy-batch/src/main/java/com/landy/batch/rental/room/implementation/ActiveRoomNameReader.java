package com.landy.batch.rental.room.implementation;

import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;

/**
 * 배치가 여러 임차인의 호실 표시명을 한 번에 읽는다. 존재하는 활성 호실만 돌려준다.
 *
 * <p>사용자 경로의 {@code RoomNameResolver}는 호실 하나라도 없으면 전체를 실패시킨다. 배치는 한 임차인의 정합성 오류가
 * 같은 임대인의 다른 임차인까지 막으면 안 되므로 누락 판정을 호출자에게 맡긴다. 표시명 규칙(주차 호실 등)은 core
 * {@link Room}이 소유한다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ActiveRoomNameReader {

    private final RoomRepository roomRepository;

    /** 누락된 호실의 임차인만 실패 처리하도록, 존재하는 활성 호실의 표시명만 반환한다. */
    public Map<Long, String> readExisting(Collection<Long> roomIds) {
        if (roomIds.isEmpty()) {
            return Map.of();
        }
        return roomRepository.findAllByRoomIdInAndDeletedAtIsNull(roomIds).stream()
                .collect(Collectors.toUnmodifiableMap(Room::getRoomId, Room::getDisplayName));
    }
}
