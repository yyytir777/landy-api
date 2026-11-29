package com.landy.apis.rental.room.presentation.dto;

import java.time.LocalDateTime;

import com.landy.usecases.rental.room.application.dto.RoomMemoResponse;

/** 메모 본문과 식별자를 보존하며 작성 당시 계약 스냅샷을 HTTP 값으로 변환한다. */
public record RoomMemoHttpResponse(
        Long roomMemoId,
        String content,
        LocalDateTime pinnedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        RoomMemoTenantSnapshotHttpResponse tenantSnapshot) {
    /** 스냅샷이 없는 공실 메모도 기존 생략 계약을 유지한다. */
    public static RoomMemoHttpResponse from(RoomMemoResponse source) {
        if (source == null) {
            return null;
        }
        return new RoomMemoHttpResponse(
                source.roomMemoId(),
                source.content(),
                source.pinnedAt(),
                source.createdAt(),
                source.updatedAt(),
                RoomMemoTenantSnapshotHttpResponse.from(source.tenantSnapshot()));
    }
}
