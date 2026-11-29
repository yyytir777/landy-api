package com.landy.usecases.rental.room.application.dto;

public record CreateRoomMemoResponse(Long roomMemoId) {

    public static CreateRoomMemoResponse of(Long roomMemoId) {
        return new CreateRoomMemoResponse(roomMemoId);
    }
}
