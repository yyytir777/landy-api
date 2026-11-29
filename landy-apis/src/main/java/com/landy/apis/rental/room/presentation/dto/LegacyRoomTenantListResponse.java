package com.landy.apis.rental.room.presentation.dto;

import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.rental.room.application.dto.RoomTenantListResponse;

/**
 * @deprecated {@link RoomRentalContractListResponse}를 사용한다.
 */
@Deprecated(forRemoval = true)
@Schema(deprecated = true)
public record LegacyRoomTenantListResponse(LocalDate asOfDate, List<LegacyRoomTenantResponse> items) {

    /** 같은 호실의 계약 이력에 일관된 HTTP 주기 어휘를 적용한다. */
    public static LegacyRoomTenantListResponse from(RoomTenantListResponse source) {
        if (source == null) {
            return null;
        }
        return new LegacyRoomTenantListResponse(
                source.asOfDate(),
                source.items().stream().map(LegacyRoomTenantResponse::from).toList());
    }
}
