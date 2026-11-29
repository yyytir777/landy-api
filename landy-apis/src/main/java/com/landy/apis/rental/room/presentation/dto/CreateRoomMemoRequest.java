package com.landy.apis.rental.room.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.room.application.dto.CreateRoomMemoCommand;

/** tenantId를 지정하면 그 임차인의 작성 시점 데이터가 스냅샷으로 함께 저장된다(선택). */
public record CreateRoomMemoRequest(
        @NotBlank @Size(max = 2000) String content, Long tenantId) {

    public CreateRoomMemoCommand toCommand() {
        return new CreateRoomMemoCommand(content, tenantId);
    }
}
