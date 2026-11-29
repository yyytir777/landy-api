package com.landy.apis.rental.room.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoCommand;

public record UpdateRoomMemoRequest(
        @NotBlank @Size(max = 2000) String content) {

    public UpdateRoomMemoCommand toCommand() {
        return new UpdateRoomMemoCommand(content);
    }
}
