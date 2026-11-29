package com.landy.apis.rental.room.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.room.application.dto.CreateRoomCommand;

public record CreateRoomRequest(@NotBlank @Size(max = 255) String name) {

    public CreateRoomCommand toCommand() {
        return new CreateRoomCommand(name);
    }
}
