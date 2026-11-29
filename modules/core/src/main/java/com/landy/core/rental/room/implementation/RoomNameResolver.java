package com.landy.core.rental.room.implementation;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** roomId 논리 FK를 API 호실 이름으로 변환하는 공통 읽기 경계다. */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class RoomNameResolver {

    private final RoomRepository roomRepository;

    /** 활성 호실의 표시명을 조회한다. 활성 계약이 참조하는 호실의 누락은 입력 오류가 아닌 내부 정합성 오류로 다룬다. */
    public String resolve(Long roomId) {
        return roomRepository
                .findByRoomIdAndDeletedAtIsNull(roomId)
                .map(Room::getDisplayName)
                // 활성 임차인이 참조하는 활성 호실은 반드시 존재해야 하므로 클라이언트의 404가 아니라 내부 정합성 오류다.
                .orElseThrow(() -> BusinessException.of(ErrorCode.INTERNAL_ERROR));
    }

    /** 여러 호실의 표시명을 일괄 조회하고 하나라도 누락되면 실패시켜 불완전한 계약 표시 결과가 만들어지지 않게 한다. */
    public Map<Long, String> resolveAll(Collection<Long> roomIds) {
        Map<Long, String> names = resolveExisting(roomIds);
        boolean hasMissingRoom = roomIds.stream().anyMatch(roomId -> !names.containsKey(roomId));
        if (hasMissingRoom) {
            throw BusinessException.of(ErrorCode.INTERNAL_ERROR);
        }
        return names;
    }

    /** 존재하는 활성 호실만 반환한다. 누락 판정은 호출하는 공개 메서드가 정한다. */
    private Map<Long, String> resolveExisting(Collection<Long> roomIds) {
        if (roomIds.isEmpty()) {
            return Map.of();
        }
        List<Room> rooms = roomRepository.findAllByRoomIdInAndDeletedAtIsNull(roomIds);
        return rooms.stream().collect(Collectors.toUnmodifiableMap(Room::getRoomId, Room::getDisplayName));
    }
}
