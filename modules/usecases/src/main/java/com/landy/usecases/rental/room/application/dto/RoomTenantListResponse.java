package com.landy.usecases.rental.room.application.dto;

import java.time.LocalDate;
import java.util.List;

public record RoomTenantListResponse(LocalDate asOfDate, List<RoomTenantResponse> items) {}
