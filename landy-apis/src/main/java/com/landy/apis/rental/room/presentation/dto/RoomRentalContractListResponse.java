package com.landy.apis.rental.room.presentation.dto;

import java.time.LocalDate;
import java.util.List;

import com.landy.usecases.rental.room.application.dto.RoomTenantListResponse;

public record RoomRentalContractListResponse(LocalDate asOfDate, List<RoomRentalContractResponse> items) {

    /** 같은 호실의 계약 이력에 일관된 HTTP 주기 어휘를 적용한다. */
    public static RoomRentalContractListResponse from(RoomTenantListResponse source) {
        if (source == null) {
            return null;
        }
        return new RoomRentalContractListResponse(
                source.asOfDate(),
                source.items().stream().map(RoomRentalContractResponse::from).toList());
    }
}
