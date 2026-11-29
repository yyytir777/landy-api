package com.landy.core.rental.room.application;

import java.time.LocalDate;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.usecases.rental.room.application.RoomUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomCommand;
import com.landy.usecases.rental.room.application.dto.RoomListResponse;
import com.landy.usecases.rental.room.application.dto.RoomResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantListResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomCommand;

/** 호실 API를 공용 호실 조회·관리 단계에 연결한다. 공유 생성 단계는 구현 계층에서 재사용한다. */
@Service
@RequiredArgsConstructor
public class RoomService implements RoomUseCase {

    private final RoomManager roomManager;

    @Override
    public RoomListResponse getRooms(Long userId, Long propertyId) {
        return roomManager.getRooms(userId, propertyId);
    }

    @Override
    public RoomResponse getRoom(Long userId, Long roomId) {
        return roomManager.getRoom(userId, roomId);
    }

    @Override
    public RoomTenantListResponse getRoomTenants(Long userId, Long roomId, LocalDate asOfDate) {
        return roomManager.getRoomTenants(userId, roomId, asOfDate);
    }

    @Override
    public Long createRoom(Long userId, Long propertyId, CreateRoomCommand command) {
        return roomManager.createRoom(userId, propertyId, command);
    }

    @Override
    public RoomResponse updateRoom(Long userId, Long roomId, UpdateRoomCommand command) {
        return roomManager.updateRoom(userId, roomId, command);
    }

    @Override
    public void deleteRoom(Long userId, Long roomId) {
        roomManager.deleteRoom(userId, roomId);
    }
}
