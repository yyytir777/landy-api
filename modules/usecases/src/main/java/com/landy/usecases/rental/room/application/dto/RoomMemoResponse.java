package com.landy.usecases.rental.room.application.dto;

import java.time.LocalDateTime;

public record RoomMemoResponse(
        Long roomMemoId,
        String content,
        LocalDateTime pinnedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        RoomMemoTenantSnapshotResponse tenantSnapshot) {

    public static RoomMemoResponse of(
            Long roomMemoId,
            String content,
            LocalDateTime pinnedAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            RoomMemoTenantSnapshotResponse tenantSnapshot) {
        return new RoomMemoResponse(roomMemoId, content, pinnedAt, createdAt, updatedAt, tenantSnapshot);
    }
}
