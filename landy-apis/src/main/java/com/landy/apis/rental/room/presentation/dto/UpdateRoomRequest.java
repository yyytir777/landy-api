package com.landy.apis.rental.room.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.room.application.dto.UpdateRoomCommand;

public record UpdateRoomRequest(@NotBlank @Size(max = 255) String name) {

    public UpdateRoomCommand toCommand() {
        return new UpdateRoomCommand(name);
    }
}
