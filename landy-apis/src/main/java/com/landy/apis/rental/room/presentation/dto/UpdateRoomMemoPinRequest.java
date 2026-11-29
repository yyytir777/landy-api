package com.landy.apis.rental.room.presentation.dto;

import jakarta.validation.constraints.NotNull;

import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoPinCommand;

public record UpdateRoomMemoPinRequest(@NotNull Boolean pinned) {

    public UpdateRoomMemoPinCommand toCommand() {
        return new UpdateRoomMemoPinCommand(pinned);
    }
}
