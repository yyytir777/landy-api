package com.landy.usecases.rental.room.application.dto;

import java.time.LocalDateTime;

public record RoomMemoPinResponse(Long roomMemoId, LocalDateTime pinnedAt) {}
