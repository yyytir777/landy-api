package com.landy.apis.rental.room.presentation.dto;

import java.util.List;

import com.landy.usecases.rental.room.application.dto.RoomMemoListResponse;

/** 페이지 규칙을 바꾸지 않고 모든 메모의 계약 스냅샷을 변환한다. */
public record RoomMemoListHttpResponse(List<RoomMemoHttpResponse> items, int page, int size, boolean hasNext) {
    /** 페이지를 자르거나 재정렬하지 않고 전달받은 업무 결과를 변환한다. */
    public static RoomMemoListHttpResponse from(RoomMemoListResponse source) {
        if (source == null) {
            return null;
        }
        return new RoomMemoListHttpResponse(
                source.items().stream().map(RoomMemoHttpResponse::from).toList(),
                source.page(),
                source.size(),
                source.hasNext());
    }
}
