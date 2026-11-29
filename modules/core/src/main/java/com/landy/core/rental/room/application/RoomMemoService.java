package com.landy.core.rental.room.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.room.implementation.RoomMemoManager;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.rental.room.application.RoomMemoUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.RoomMemoListResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoPinResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoPinCommand;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class RoomMemoService implements RoomMemoUseCase {

    private final RoomMemoManager roomMemoManager;

    @Override
    public RoomMemoListResponse getMemos(Long userId, Long roomId, PageQuery pageQuery) {
        return roomMemoManager.getMemos(userId, roomId, pageQuery);
    }

    @Transactional
    @Override
    public Long createMemo(Long userId, Long roomId, CreateRoomMemoCommand command) {
        return roomMemoManager.createMemo(userId, roomId, command);
    }

    @Transactional
    @Override
    public RoomMemoResponse updateMemo(Long userId, Long roomId, Long roomMemoId, UpdateRoomMemoCommand command) {
        return roomMemoManager.updateMemo(userId, roomId, roomMemoId, command);
    }

    @Transactional
    @Override
    public RoomMemoPinResponse updateMemoPin(
            Long userId, Long roomId, Long roomMemoId, UpdateRoomMemoPinCommand command) {
        return roomMemoManager.updateMemoPin(userId, roomId, roomMemoId, command);
    }

    @Transactional
    @Override
    public void deleteMemo(Long userId, Long roomId, Long roomMemoId) {
        roomMemoManager.deleteMemo(userId, roomId, roomMemoId);
    }
}
