package com.landy.usecases.rental.room.application.dto;

public record CreateRoomResponse(Long roomId) {

    public static CreateRoomResponse of(Long roomId) {
        return new CreateRoomResponse(roomId);
    }
}
