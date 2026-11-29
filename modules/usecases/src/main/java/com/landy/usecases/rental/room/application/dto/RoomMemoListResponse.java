package com.landy.usecases.rental.room.application.dto;

import java.util.List;

public record RoomMemoListResponse(List<RoomMemoResponse> items, int page, int size, boolean hasNext) {}
